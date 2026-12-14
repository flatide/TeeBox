package com.flatide.teebox;

import com.flatide.propertee2.task.Task;
import com.flatide.propertee2.task.TaskRequest;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Foreground Unix worker that claims SHELL jobs over an outbound HTTP connection. */
public final class ShellWorker {
    private static final int REQUEST_TIMEOUT_MS = 5_000;
    private static final int OUTPUT_POLL_MS = 150;
    private static final int HEARTBEAT_MS = 1000;
    private static final byte[] EMPTY = new byte[0];
    private final URI claimUri;
    private final URI updateUri;
    private final String host;
    private final String token;
    private final Semaphore slots;
    private final Path workRoot;

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3) {
            throw new IllegalArgumentException("Usage: run-shell-worker.sh <TeeBox-URL> <host> [parallelism]");
        }
        RuntimePolicy.requireNonRoot();
        ShellWorker worker = new ShellWorker(URI.create(args[0]), args[1], System.getenv("TEEBOX_SHELL_WORKER_TOKEN"),
                args.length == 3 ? Integer.parseInt(args[2]) : 4, Path.of(System.getProperty("java.io.tmpdir")));
        Thread main = Thread.currentThread();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            main.interrupt();
            try {
                main.join(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        System.out.println("TeeBox SHELL worker " + worker.host + " connecting to " + worker.claimUri);
        try {
            worker.run();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    ShellWorker(URI server, String host, String token, int parallelism, Path workRoot) {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("win")) {
            throw new IllegalArgumentException("SHELL workers require a Unix host");
        }
        if (server == null || !("http".equalsIgnoreCase(server.getScheme()) || "https".equalsIgnoreCase(server.getScheme()))
                || server.getHost() == null || server.getRawUserInfo() != null || server.getRawQuery() != null
                || server.getRawFragment() != null) {
            throw new IllegalArgumentException("A TeeBox HTTP or HTTPS URL is required");
        }
        if (token == null || token.isBlank()) throw new IllegalArgumentException("TEEBOX_SHELL_WORKER_TOKEN is required");
        if (parallelism < 1) throw new IllegalArgumentException("Worker parallelism must be positive");
        this.host = RemoteShell.requireHost(host);
        String base = server.toString().replaceFirst("/+$", "") + "/api/worker/" + this.host;
        claimUri = URI.create(base + "/claim");
        updateUri = URI.create(base + "/update");
        this.token = token;
        this.slots = new Semaphore(parallelism);
        this.workRoot = workRoot;
    }

    void run() throws IOException, InterruptedException {
        Files.createDirectories(workRoot);
        Path workerDir = Files.createTempDirectory(workRoot, "teebox-worker-");
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(REQUEST_TIMEOUT_MS))
                .followRedirects(HttpClient.Redirect.NEVER).build();
             var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                while (true) {
                    slots.acquire();
                    boolean assigned = false;
                    try {
                        HttpResponse<String> response;
                        try {
                            response = post(client, claimUri, null, REQUEST_TIMEOUT_MS);
                        } catch (IOException e) {
                            Thread.sleep(500);
                            continue;
                        }
                        int status = response.statusCode();
                        if (status == 204) continue;
                        if (status == 410) return;
                        if (retryable(status)) {
                            Thread.sleep(500);
                            continue;
                        }
                        if (status != 200) throw new IOException("SHELL claim returned HTTP " + status);
                        ShellProtocol.Job job = ShellProtocol.JSON.fromJson(response.body(), ShellProtocol.Job.class);
                        if (job == null || !host.equals(job.host()) || job.taskId() == null || job.leaseId() == null
                                || job.workerTimeoutMs() <= 0 || job.request() == null) {
                            throw new IOException("Invalid SHELL claim for " + host);
                        }
                        workers.execute(() -> {
                            try {
                                handle(client, workerDir, job);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            } catch (Exception e) {
                                System.err.println("SHELL worker failed for " + job.taskId() + ": " + e.getMessage());
                            } finally {
                                slots.release();
                            }
                        });
                        assigned = true;
                    } finally {
                        if (!assigned) slots.release();
                    }
                }
            } finally {
                workers.shutdownNow();
            }
        } finally {
            FileTrees.delete(workerDir.toFile());
        }
    }

    private HttpResponse<String> post(HttpClient client, URI uri, String json, long timeoutMs)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static boolean retryable(int status) {
        return status == 408 || status == 429 || status >= 500;
    }

    private void handle(HttpClient client, Path workerDir, ShellProtocol.Job job)
            throws IOException, InterruptedException, ExecutionException {
        Lease lease = new Lease(client, job);
        String action = lease.update(0, EMPTY, 0, EMPTY, null);
        if ("done".equals(action)) return;
        Path jobDir = Files.createTempDirectory(workerDir, "job-");
        Execution execution = new Execution(job.request(), jobDir);
        // Launch, process inspection, and signaling can block. Keep renewing the lease while they run.
        try (var process = Executors.newVirtualThreadPerTaskExecutor()) {
            execution.cancelled = "cancel".equals(action);
            Future<Integer> finished = process.submit(execution::execute);
            long stdoutOffset = 0;
            long stderrOffset = 0;
            try {
                while (true) {
                    Integer outcome = finished.isDone() ? finished.get() : null;
                    byte[] stdout = execution.read(true, stdoutOffset);
                    byte[] stderr = execution.read(false, stderrOffset);
                    boolean hasOutput = stdout.length != 0 || stderr.length != 0;
                    if (hasOutput) outcome = null;
                    if (!hasOutput && outcome == null) {
                        long untilHeartbeat = lease.untilHeartbeatMs();
                        if (untilHeartbeat > 0) {
                            // Continue to notice new output and completion promptly without
                            // sending an empty HTTP update on every local poll.
                            Thread.sleep(Math.min(OUTPUT_POLL_MS, untilHeartbeat));
                            continue;
                        }
                    }

                    action = lease.update(stdoutOffset, stdout, stderrOffset, stderr, outcome);
                    if ("done".equals(action)) return;
                    stdoutOffset += stdout.length;
                    stderrOffset += stderr.length;
                    if ("cancel".equals(action)) execution.cancelled = true;
                }
            } finally {
                execution.cancelled = true;
            }
        } finally {
            FileTrees.delete(jobDir.toFile());
        }
    }

    private final class Lease {
        private final HttpClient client;
        private final ShellProtocol.Job job;
        private long lastContact = System.nanoTime();

        Lease(HttpClient client, ShellProtocol.Job job) {
            this.client = client;
            this.job = job;
        }

        String update(long stdoutOffset, byte[] stdout, long stderrOffset, byte[] stderr, Integer outcome)
                throws IOException, InterruptedException {
            // Replay the exact bytes and offsets until acknowledged, including the final outcome.
            String json = ShellProtocol.JSON.toJson(new ShellProtocol.Update(job.taskId(), job.leaseId(),
                    stdoutOffset, Base64.getEncoder().encodeToString(stdout),
                    stderrOffset, Base64.getEncoder().encodeToString(stderr), outcome));
            while (true) {
                long remaining = remainingMs();
                if (remaining <= 0) throw new IOException("SHELL worker lease expired");
                HttpResponse<String> response = null;
                try {
                    response = post(client, updateUri, json, Math.min(remaining, REQUEST_TIMEOUT_MS));
                } catch (IOException e) {
                    // The coordinator may already have accepted this update.
                }
                if (response != null) {
                    int status = response.statusCode();
                    if (status == 410) return "done";
                    if (status == 200) {
                        ShellProtocol.Reply reply = ShellProtocol.JSON.fromJson(response.body(), ShellProtocol.Reply.class);
                        if (reply == null || !("run".equals(reply.action()) || "cancel".equals(reply.action())
                                || "done".equals(reply.action()))) throw new IOException("Invalid SHELL worker reply");
                        lastContact = System.nanoTime();
                        return reply.action();
                    }
                    if (!retryable(status)) throw new IOException("SHELL update returned HTTP " + status);
                }
                Thread.sleep(Math.clamp(remainingMs(), 0, 100));
            }
        }

        private long remainingMs() {
            return job.workerTimeoutMs() - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastContact);
        }

        private long untilHeartbeatMs() {
            long interval = Math.min(HEARTBEAT_MS, Math.max(1L, job.workerTimeoutMs() / 4));
            return interval - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastContact);
        }
    }

    private final class Execution {
        private final TaskRequest request;
        private final Path dir;
        private volatile boolean cancelled;
        private volatile Task task;
        private volatile Path launchError;

        Execution(TaskRequest request, Path dir) {
            this.request = request;
            this.dir = dir;
        }

        int execute() throws IOException, InterruptedException {
            if (cancelled) return RemoteShell.KILLED;
            UnixTaskRunner runner = new UnixTaskRunner(dir.toFile());
            try {
                if (request.env != null) request.env.remove(RemoteShell.HOST_ENV);
                ManagedTaskEngine.validateEnv(request.env, request.command);
                new CommandGuard().validate(request.command, request.cwd);
                if (cancelled) return RemoteShell.KILLED;
                task = runner.execute(request);
                ProcessHandle process = ProcessHandle.of(task.pid).orElse(null);
                while (task.alive && process != null && process.isAlive() && !cancelled) Thread.sleep(50);
                if (cancelled && runner.killTask(task.taskId)) return RemoteShell.KILLED;
                Task result = runner.getTask(task.taskId);
                return result.exitCode == null ? RemoteShell.LOST : result.exitCode;
            } catch (RuntimeException e) {
                Path error = dir.resolve("launch-error.log");
                Files.writeString(error, "SHELL on " + host + ": " + e.getMessage() + "\n");
                launchError = error;
                return 126;
            } finally {
                if (task != null && task.alive) runner.killTask(task.taskId);
                runner.shutdown();
            }
        }

        byte[] read(boolean stdout, long offset) throws IOException {
            Task current = task;
            Path file = current == null ? null : (stdout ? current.stdoutFile : current.stderrFile).toPath();
            if (file == null && stdout == request.mergeErrorToStdout) file = launchError;
            if (file == null) return EMPTY;
            try (var channel = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
                int length = (int) Math.min(ShellProtocol.CHUNK_BYTES, channel.size() - offset);
                if (length < 0) throw new IOException("SHELL output file was truncated");
                if (length == 0) return EMPTY;
                return Channels.newInputStream(channel.position(offset)).readNBytes(length);
            }
        }
    }
}
