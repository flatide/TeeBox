package com.flatide.teebox;

import com.flatide.propertee2.task.Task;
import com.flatide.propertee2.task.TaskRequest;
import com.flatide.propertee2.task.TaskStatus;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class RemoteShellTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static final long WAIT_MS = 15000;
    private static final Set<String> HOSTS = Set.of("node1", "node2");
    private static final Map<String, String> TOKENS = Map.of("node1", "secret1", "node2", "secret2");
    private Path coordinatorData;
    private Path work;
    private ManagedTaskEngine engine;
    private final AtomicReference<HttpHandler> handler = new AtomicReference<>();
    private HttpServer http;
    private ExecutorService httpExecutor;
    private URI serverUri;

    @Before public void createWorkingDirectory() throws IOException {
        Assume.assumeFalse("requires a Unix shell", System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("win"));
        coordinatorData = temp.newFolder("coordinator").toPath();
        work = temp.newFolder("worker command directory").toPath();
    }

    @After public void stopCoordinator() {
        if (http != null) http.stop(0);
        if (httpExecutor != null) httpExecutor.shutdownNow();
        if (engine != null) engine.shutdown();
    }

    @Test public void configuredScriptCanUseLocalAndRemoteShellAndReadTheHost() throws Exception {
        TeeBoxConfig config = config("""
                propertee.teebox.bind=127.0.0.1
                propertee.teebox.port=0
                propertee.teebox.shellHosts=node1, node2
                propertee.teebox.shellWorkerToken.node1=secret1
                propertee.teebox.shellWorkerToken.node2=secret2
                propertee.teebox.shellWorkerTimeoutMs=15s
                """);
        assertEquals(HOSTS, config.shellHosts);
        assertEquals(WAIT_MS, config.shellWorkerTimeoutMs);
        TeeBoxServer server = new TeeBoxServer(config);
        server.start();
        serverUri = URI.create("http://127.0.0.1:" + server.getPort());
        RunManager manager = server.getRunManager();
        try (Worker worker = worker("node1")) {
            manager.registerScriptVersion("remote_demo", "1", """
                    options = SHELL_HOST("node1", {"cwd": workerDir, "env":{"LABEL":"remote"}})
                    first = SHELL(options, "test -f worker-input && echo $LABEL")
                    second = SHELL("echo local")
                    missing = SHELL("echo wrong", SHELL_HOST("unknown"))
                    return [first.value, second.value, missing.ok]
                    """, "", List.of(), true);
            RunRequest request = new RunRequest();
            request.scriptId = "remote_demo";
            Files.createFile(work.resolve("worker-input"));
            request.props.put("workerDir", work.toString());
            String run = manager.submit(request).runId;
            await("script completion", () -> manager.getRun(run).endedAt != null);
            RunInfo result = manager.getRun(run);
            assertEquals(result.errorMessage, RunStatus.COMPLETED, result.status);
            assertEquals(List.of("remote", "local", false), result.resultData);
            var tasks = manager.listTasksForRun(run);
            assertEquals(2, tasks.size());
            var remote = tasks.stream().filter(t -> t.pid == 0).findFirst().orElseThrow();
            assertEquals("node1", ((TeeBoxTaskInfo) remote).shellHost);
        } finally {
            server.stop();
        }
    }

    @Test public void configurationDefaultsOffAndRejectsInvalidNamesOrDurations() throws Exception {
        assertTrue(config("").shellHosts.isEmpty());
        for (String invalid : List.of("..", "../node", "node/1", "node1,,node2", "node 1")) {
            assertThrows(IllegalArgumentException.class, () -> config("propertee.teebox.shellHosts=" + invalid));
        }
        assertThrows(IllegalArgumentException.class, () -> config("propertee.teebox.shellWorkerTimeoutMs=0"));
        assertThrows(IllegalArgumentException.class, () -> config("""
                propertee.teebox.shellHosts=node1,node2
                propertee.teebox.shellWorkerToken.node1=secret1
                """));
        assertThrows(IllegalArgumentException.class, () -> config("""
                propertee.teebox.shellHosts=node1,node2
                propertee.teebox.shellWorkerToken.node1=secret1
                propertee.teebox.shellWorkerToken.node2=secret1
                """));
    }

    private TeeBoxConfig config(String settings) throws IOException {
        Path file = coordinatorData.resolve("teebox.properties");
        Files.writeString(file, "propertee.teebox.dataDir=" + coordinatorData + "\n" + settings);
        return TeeBoxConfig.fromArgs(new String[]{"--config", file.toString()});
    }

    @Test public void onlyAssignedWorkerCanReportAndRetriedOutputSurvivesRestartOnce() throws Exception {
        startCoordinator("first", HOSTS, WAIT_MS);
        Task task = engine.execute(request("node1", "echo example"));
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertEquals(401, post(client, "node1/claim", null, null).statusCode());
            assertEquals(401, post(client, "node1/claim", "secret2", null).statusCode());
            var reply = post(client, "node1/claim", "secret1", null);
            assertEquals(200, reply.statusCode());
            var job = ShellProtocol.JSON.fromJson(reply.body(), ShellProtocol.Job.class);
            assertEquals(task.taskId, job.taskId());
            byte[] bytes = "한글\n".getBytes(StandardCharsets.UTF_8);
            String data = Base64.getEncoder().encodeToString(bytes);
            var update = new ShellProtocol.Update(task.taskId, job.leaseId(), 0, data, 0, "", null);
            assertEquals(410, post(client, "node2/update", "secret2", update).statusCode());
            assertEquals(410, post(client, "node1/update", "secret1",
                    new ShellProtocol.Update(task.taskId, "other", 0, data, 0, "", null)).statusCode());
            assertEquals(400, post(client, "node1/update", "secret1",
                    new ShellProtocol.Update(task.taskId, job.leaseId(), 1, data, 0, "", null)).statusCode());
            assertEquals("", engine.getStdout(task.taskId));
            assertEquals(200, post(client, "node1/update", "secret1", update).statusCode());
            startCoordinator("restarted", HOSTS, WAIT_MS);
            assertEquals(200, post(client, "node1/update", "secret1", update).statusCode());
            var done = new ShellProtocol.Update(task.taskId, job.leaseId(), bytes.length, "", 0, "", 0);
            assertEquals(200, post(client, "node1/update", "secret1", done).statusCode());
            assertEquals(TaskStatus.COMPLETED, engine.getTask(task.taskId).status);
            assertEquals("한글\n", engine.getStdout(task.taskId));
            assertEquals(410, post(client, "node1/update", "secret1", update).statusCode());
        }
    }

    private HttpResponse<String> post(HttpClient client, String path, String token, ShellProtocol.Update update)
            throws Exception {
        var request = HttpRequest.newBuilder(serverUri.resolve("/api/worker/" + path));
        if (token != null) request.header("Authorization", "Bearer " + token);
        request.POST(HttpRequest.BodyPublishers.ofString(update == null ? "" : ShellProtocol.JSON.toJson(update)));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test public void cancellationBeforeClaimIsFinalAndFailedLaunchIsReportedByWorker() throws Exception {
        startCoordinator("first", HOSTS, WAIT_MS);
        Task cancelled = engine.execute(request("node1", "echo ran > unexpected"));
        assertTrue(engine.killTask(cancelled.taskId));
        try (Worker worker = worker("node1")) {
            Task failure = engine.execute(request("node1", "./missing-command"));
            await("worker launch error", () -> engine.getExitCode(failure.taskId) != null);
            assertEquals(Integer.valueOf(126), engine.getExitCode(failure.taskId));
            assertTrue(engine.getStderr(failure.taskId).contains("file-not-found"));
            assertEquals(TaskStatus.KILLED, engine.getTask(cancelled.taskId).status);
            assertFalse(Files.exists(work.resolve("unexpected")));
        }
    }

    @Test public void remoteOutputIsVisibleDuringExecutionAndExitCodeAndEnvironmentArePreserved() throws Exception {
        startCoordinator("first", HOSTS, WAIT_MS);
        Files.writeString(work.resolve("input"), "from cwd\n");
        TaskRequest request = request("node1", "cat input; printf '%s\\n' \"$JOB_TEXT\"; "
            + "printf 'routing=<%s>\\n' \"${" + RemoteShell.HOST_ENV + "+set}\"; "
            + "echo warning >&2; while test ! -f finish; do sleep 0.1; done; exit 7");
        request.env.put("JOB_TEXT", "two words '$HOME'");
        try (Worker worker = worker("node1")) {
            try {
                Task task = engine.execute(request);
                assertEquals(0, task.pid);
                await("remote output while command waits", () -> engine.getStdout(task.taskId).contains("routing=<>")
                    && engine.getStderr(task.taskId).contains("warning"));
                assertTrue(engine.observe(task.taskId).alive);
                assertEquals("from cwd\ntwo words '$HOME'\nrouting=<>\n", engine.getStdout(task.taskId));
                Files.createFile(work.resolve("finish"));
                Task ended = engine.waitForCompletion(task.taskId, WAIT_MS);
                assertEquals(TaskStatus.FAILED, ended.status);
                assertEquals(Integer.valueOf(7), engine.getExitCode(task.taskId));
                assertEquals("warning\n", engine.getStderr(task.taskId));
            } finally {
                Files.writeString(work.resolve("finish"), "");
            }

            TaskRequest merged = request("node1", "echo first; echo second >&2; echo third");
            merged.mergeErrorToStdout = true;
            Task task = engine.execute(merged);
            assertEquals(TaskStatus.COMPLETED, engine.waitForCompletion(task.taskId, WAIT_MS).status);
            assertEquals("first\nsecond\nthird\n", engine.getCombinedOutput(task.taskId));
            assertEquals("", engine.getStderr(task.taskId));
        }
    }

    @Test public void aRestartedCoordinatorCanCancelTheRemoteProcessAndRecoverItsTerminalStatus() throws Exception {
        startCoordinator("first", HOSTS, WAIT_MS);
        try (Worker worker = worker("node1")) {
            Path pidFile = work.resolve("remote.pid");
            try {
                Task task = engine.execute(request("node1",
                    "echo $$ > remote.pid; while test ! -f finish; do sleep 0.1; done"));
                await("worker to start command", () -> Files.exists(pidFile) && Files.size(pidFile) > 0);
                long pid = Long.parseLong(Files.readString(pidFile).trim());
                ProcessHandle process = ProcessHandle.of(pid).orElseThrow();
                startCoordinator("restarted", HOSTS, WAIT_MS);
                assertTrue("restored remote task is active", engine.observe(task.taskId).alive);
                assertEquals("coordinator keeps the remote PID out of its local PID namespace", 0,
                    engine.getTask(task.taskId).pid);
                assertTrue(engine.killTask(task.taskId));
                assertEquals(TaskStatus.KILLED, engine.waitForCompletion(task.taskId, WAIT_MS).status);
                await("remote command to stop", () -> !process.isAlive());
                startCoordinator("third", HOSTS, WAIT_MS);
                assertEquals(TaskStatus.KILLED, engine.getTask(task.taskId).status);
                assertTrue("repeated kill", engine.killTask(task.taskId));
            } finally {
                Files.writeString(work.resolve("finish"), "");
            }
        }
    }

    @Test public void aFinishedTaskContainsEveryByteOfMultiChunkStdoutAndStderr() throws Exception {
        startCoordinator("first", HOSTS, WAIT_MS);
        String stdout = "stdout 가나다라 🌍\n".repeat(65537);
        String stderr = "stderr Ω 漢字 🎵\n".repeat(65539);
        Files.writeString(work.resolve("out.data"), stdout);
        Files.writeString(work.resolve("err.data"), stderr);
        try (Worker worker = worker("node1")) {
            Task task = engine.execute(request("node1", "cat out.data; cat err.data >&2"));
            assertEquals(TaskStatus.COMPLETED, engine.waitForCompletion(task.taskId, TimeUnit.MINUTES.toMillis(1)).status);
            assertEquals(stdout, engine.getStdout(task.taskId));
            assertEquals(stderr, engine.getStderr(task.taskId));
        }
    }

    @Test public void anExpiredRequestCannotRunWhenTheWorkerArrives() throws Exception {
        startCoordinator("first", HOSTS, 1000);
        Task expired = engine.execute(request("node1", "echo started > expired"));
        assertEquals(TaskStatus.LOST, engine.waitForCompletion(expired.taskId, WAIT_MS).status);
        startCoordinator("restarted", HOSTS, WAIT_MS);
        try (Worker worker = worker("node1")) {
            Task fresh = engine.execute(request("node1", "echo arrived"));
            assertEquals(TaskStatus.COMPLETED, engine.waitForCompletion(fresh.taskId, WAIT_MS).status);
            assertEquals("arrived\n", engine.getStdout(fresh.taskId));
        }
        assertEquals(TaskStatus.LOST, engine.getTask(expired.taskId).status);
        assertFalse(Files.exists(work.resolve("expired")));
    }

    @Test public void aRunningTaskLosesItsLeaseWhenTheWorkerCannotReachTheCoordinator() throws Exception {
        startCoordinator("first", HOSTS, 2000);
        Path finish = work.resolve("finish");
        try (Worker worker = worker("node1")) {
            Task task = engine.execute(request("node1",
                "echo started; while test ! -f finish; do sleep 0.1; done; echo finished"));
            await("command to report output over HTTP", () -> engine.getStdout(task.taskId).contains("started"));
            HttpHandler online = handler.getAndSet(exchange -> {
                try (exchange) {
                    exchange.sendResponseHeaders(503, -1);
                }
            });
            try {
                assertEquals(TaskStatus.LOST, engine.waitForCompletion(task.taskId, WAIT_MS).status);
            } finally {
                Files.writeString(finish, "");
                handler.set(online);
            }
            Task fresh = engine.execute(request("node1", "echo online"));
            assertEquals(TaskStatus.COMPLETED, engine.waitForCompletion(fresh.taskId, WAIT_MS).status);
            assertEquals(TaskStatus.LOST, engine.getTask(task.taskId).status);
        } finally {
            Files.writeString(finish, "");
        }
    }

    @Test public void disabledAndUnknownTargetsAreRejectedAndCommandsStillPassTheGuard() throws Exception {
        startCoordinator("disabled", Set.of(), WAIT_MS);
        assertThrows(RuntimeException.class, () -> engine.execute(request("node1", "echo ran > unexpected")));
        startCoordinator("enabled", HOSTS, WAIT_MS);
        assertThrows(RuntimeException.class, () -> engine.execute(request("missing", "echo ran > unexpected")));
        assertThrows(CommandGuardException.class, () -> engine.execute(request("node1", "sudo -V")));
        TaskRequest deniedEnv = request("node1", "echo ran > unexpected");
        deniedEnv.env.put("LD_PRELOAD", "test");
        assertThrows(CommandGuardException.class, () -> engine.execute(deniedEnv));
        assertTrue(engine.listTasks().isEmpty());
        assertFalse(Files.exists(work.resolve("unexpected")));
    }

    @Test public void workersClaimOnlyTheirHostsRequestsAndEachCommandRunsOnce() throws Exception {
        startCoordinator("first", HOSTS, WAIT_MS);
        List<Task> submitted = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        try (Worker otherHost = worker("node2")) {
            for (int i = 0; i < 8; i++) {
                String label = "job-" + i;
                expected.add(label);
                submitted.add(engine.execute(request("node1", "echo " + label + " >> executions; sleep 0.1")));
            }
            Task own = engine.execute(request("node2", "echo ready"));
            assertEquals(TaskStatus.COMPLETED, engine.waitForCompletion(own.taskId, WAIT_MS).status);
            assertFalse("other host must leave node1's queue alone", Files.exists(work.resolve("executions")));
            try (Worker first = worker("node1"); Worker second = worker("node1")) {
                for (Task task : submitted) {
                    assertEquals(task.taskId, TaskStatus.COMPLETED, engine.waitForCompletion(task.taskId, WAIT_MS).status);
                }
            }
        }
        List<String> executed = Files.readAllLines(work.resolve("executions"));
        Collections.sort(executed);
        assertEquals(expected, executed);
    }

    @Test public void aQueuedTaskSurvivesTheWorkerTimeoutWhileItsOnlySlotIsBusy() throws Exception {
        long workerTimeoutMs = 2000;
        startCoordinator("first", HOSTS, workerTimeoutMs);
        Path release = work.resolve("release");
        try (Worker worker = worker("node1", 1)) {
            Task first = engine.execute(request("node1",
                "echo started; while test ! -f release; do sleep 0.1; done; echo released"));
            Task queued;
            try {
                await("first command to occupy the slot", () -> engine.getStdout(first.taskId).equals("started\n"));
                queued = engine.execute(request("node1", "echo second >> executions"));
                Task waiting = engine.waitForCompletion(queued.taskId, workerTimeoutMs * 2);
                assertTrue("queued task expired while its worker was busy: " + waiting.status, waiting.alive);
                assertTrue("quiet running task lost its lease", engine.observe(first.taskId).alive);
                assertFalse("second command ran before the slot was available", Files.exists(work.resolve("executions")));
            } finally {
                Files.createFile(release);
            }
            assertEquals(TaskStatus.COMPLETED, engine.waitForCompletion(first.taskId, WAIT_MS).status);
            assertEquals("started\nreleased\n", engine.getStdout(first.taskId));
            assertEquals(TaskStatus.COMPLETED, engine.waitForCompletion(queued.taskId, WAIT_MS).status);
            assertEquals(List.of("second"), Files.readAllLines(work.resolve("executions")));
        }
    }

    private void startCoordinator(String instance, Set<String> hosts, long workerTimeoutMs) throws IOException {
        if (engine != null) engine.shutdown();
        engine = new ManagedTaskEngine(coordinatorData.toString(), instance, -1, -1, null, hosts, workerTimeoutMs);
        engine.init();
        handler.set(new ShellWorkerApi(engine.shellDispatch(), TOKENS));
        if (http == null) {
            http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            http.createContext("/api/worker/", exchange -> handler.get().handle(exchange));
            httpExecutor = Executors.newVirtualThreadPerTaskExecutor();
            http.setExecutor(httpExecutor);
            http.start();
            serverUri = URI.create("http://127.0.0.1:" + http.getAddress().getPort());
        }
    }

    private TaskRequest request(String host, String command) {
        TaskRequest req = new TaskRequest();
        req.runId = "run-remote";
        req.cwd = work.toString();
        req.command = command;
        req.env.put(RemoteShell.HOST_ENV, host);
        return req;
    }

    private static void await(String description, Callable<Boolean> ready) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        while (!ready.call()) {
            assertTrue("Timed out waiting for " + description, System.nanoTime() < deadline);
            Thread.sleep(25);
        }
    }

    private Worker worker(String host) throws IOException {
        return worker(host, 2);
    }

    private Worker worker(String host, int slots) throws IOException {
        Path workerRoot = temp.newFolder().toPath();
        return new Worker(new ShellWorker(serverUri, host, TOKENS.get(host), slots, workerRoot));
    }

    private static class Worker implements AutoCloseable {
        private final FutureTask<Void> result;
        private final Thread thread;

        Worker(ShellWorker worker) {
            result = new FutureTask<>(() -> {
                try {
                    worker.run();
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                }
                return null;
            });
            thread = new Thread(result, "remote-shell-test-worker");
            thread.setDaemon(true);
            thread.start();
        }

        @Override public void close() throws Exception {
            thread.interrupt();
            thread.join(WAIT_MS);
            assertFalse("worker still running", thread.isAlive());
            result.get();
        }
    }
}
