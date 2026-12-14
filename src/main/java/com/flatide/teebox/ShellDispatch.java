package com.flatide.teebox;

import com.flatide.propertee2.task.TaskRequest;
import com.flatide.teebox.ShellProtocol.Job;
import com.flatide.teebox.ShellProtocol.Reply;
import com.flatide.teebox.ShellProtocol.Update;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * A claim consumes the only copy of a pending request. A lost HTTP response can lose work but
 * cannot trigger a second launch. Worker updates never take the engine task lock (kill waits
 * for a reply while holding it). Deadlines use only the coordinator's monotonic clock.
 */
final class ShellDispatch {
    private final Map<String, HostQueue> queues = new ConcurrentHashMap<>();
    private final Map<String, Assignment> active = new ConcurrentHashMap<>();
    private final LongSupplier clock;
    private final long hostTimeoutNanos;

    ShellDispatch(Set<String> hosts, long workerTimeoutMs, LongSupplier clock) {
        this.clock = clock;
        hostTimeoutNanos = TimeUnit.MILLISECONDS.toNanos(workerTimeoutMs);
        for (String host : hosts) queues.put(host, new HostQueue());
    }

    /** Any worker on this logical host can keep the queue alive, including a busy one.
     * Record the end of a full silence so a late claim cannot revive expired work between sweeps. */
    private final class HostQueue {
        final LinkedBlockingQueue<Assignment> waiting = new LinkedBlockingQueue<>();
        private long lastContact = clock.getAsLong();
        private long reconnectedAt = lastContact;

        synchronized long contact() {
            long now = clock.getAsLong();
            if (now - lastContact >= hostTimeoutNanos) reconnectedAt = now;
            lastContact = now;
            return now;
        }

        synchronized boolean timedOut(long queuedAt) {
            long now = clock.getAsLong();
            return reconnectedAt - queuedAt >= hostTimeoutNanos
                    || (now - queuedAt >= hostTimeoutNanos && now - lastContact >= hostTimeoutNanos);
        }
    }

    private final class Assignment {
        final RemoteShell task;
        final long timeoutNanos;
        long lastSeen = clock.getAsLong();
        Job pending;
        boolean cancelling;
        Integer outcome;
        boolean expired;

        Assignment(RemoteShell task) {
            this.task = task;
            timeoutNanos = TimeUnit.MILLISECONDS.toNanos(task.workerTimeoutMs);
            cancelling = task.cancelRequested;
        }

        boolean live() {
            if (expired || outcome != null) return false;
            // A claimed (or restored) task must renew its own lease. Other tasks cannot do so.
            expired = pending != null ? queues.get(task.shellHost).timedOut(lastSeen)
                    : clock.getAsLong() - lastSeen >= timeoutNanos;
            return !expired;
        }

        void finish(int result) throws IOException {
            AtomicFiles.write(task.exitCodeFile, result + "\n");
            outcome = result;
            notifyAll();
        }
    }

    void enqueue(RemoteShell task, TaskRequest request) {
        Assignment entry = new Assignment(task);
        entry.pending = new Job(task.taskId, task.shellHost, task.leaseId, task.workerTimeoutMs, request);
        active.put(task.taskId, entry);
        queues.get(task.shellHost).waiting.add(entry);
    }

    // Allow a running worker one timeout to reconnect. Never reconstruct a command from disk.
    void restore(RemoteShell task) {
        if (task.leaseId != null && queues.containsKey(task.shellHost) && !task.exitCodeFile.exists()) {
            active.putIfAbsent(task.taskId, new Assignment(task));
        }
    }

    Job claim(String host) throws InterruptedException {
        var queue = queues.get(host);
        if (queue == null) return null;
        queue.contact();
        Assignment entry = queue.waiting.poll(2, TimeUnit.SECONDS);
        while (entry != null) {
            synchronized (entry) {
                if (entry.live() && !entry.cancelling) {
                    Job job = entry.pending;
                    entry.pending = null;
                    entry.lastSeen = clock.getAsLong();
                    return job;
                }
            }
            entry = queue.waiting.poll();
        }
        return null;
    }

    /** Null means the assignment is gone and any local process must be stopped. */
    Reply update(String host, Update update) throws IOException {
        if (update == null || update.taskId() == null || update.leaseId() == null) {
            throw new IllegalArgumentException("Missing SHELL assignment");
        }
        Assignment entry = active.get(update.taskId());
        if (entry == null || !entry.task.shellHost.equals(host) || !entry.task.leaseId.equals(update.leaseId())) {
            return null;
        }
        synchronized (entry) {
            if (entry.pending != null) return null;
            if (entry.outcome != null) return new Reply("done");
            if (!entry.live()) return null;
            Integer outcome = update.outcome();
            if (outcome != null && outcome != RemoteShell.KILLED && outcome != RemoteShell.LOST
                    && (outcome < 0 || outcome > 255)) {
                throw new IllegalArgumentException("Invalid exit code");
            }
            append(entry.task.stdoutFile, update.stdoutOffset(), update.stdout());
            append(entry.task.stderrFile, update.stderrOffset(), update.stderr());
            entry.lastSeen = queues.get(host).contact();
            if (outcome != null) {
                entry.finish(outcome);
                return new Reply("done");
            }
            return new Reply(entry.cancelling ? "cancel" : "run");
        }
    }

    // A retry after a lost reply may overlap bytes already committed, including a partial
    // write to just one stream. Never introduce gaps or truncate previously accepted output.
    private static void append(File file, long offset, String encoded) throws IOException {
        if (offset < 0 || encoded == null || encoded.length() > ((ShellProtocol.CHUNK_BYTES + 2) / 3) * 4) {
            throw new IllegalArgumentException("Invalid output chunk");
        }
        if (encoded.isEmpty() && offset == file.length()) return;
        byte[] data = Base64.getDecoder().decode(encoded);
        if (data.length > ShellProtocol.CHUNK_BYTES) throw new IllegalArgumentException("Output chunk too large");
        try (RandomAccessFile log = new RandomAccessFile(file, "rw")) {
            long size = log.length();
            if (offset > size || size - offset > data.length) throw new IllegalArgumentException("Invalid output offset");
            int overlap = (int) (size - offset);
            if (overlap > 0) {
                byte[] prefix = new byte[overlap];
                log.seek(offset);
                log.readFully(prefix);
                if (!java.util.Arrays.equals(prefix, 0, overlap, data, 0, overlap)) {
                    throw new IllegalArgumentException("Conflicting output at offset " + offset);
                }
            }
            log.seek(size);
            log.write(data, overlap, data.length - overlap);
        }
    }

    boolean cancel(String taskId) {
        Assignment entry = active.get(taskId);
        if (entry == null) return false;
        synchronized (entry) {
            entry.cancelling = true;
            try {
                if (entry.pending != null) {
                    queues.get(entry.task.shellHost).waiting.remove(entry);
                    entry.pending = null;
                    entry.finish(RemoteShell.KILLED);
                }
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (entry.live()) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) return false;
                    TimeUnit.NANOSECONDS.timedWait(entry, remaining);
                }
                return Integer.valueOf(RemoteShell.KILLED).equals(entry.outcome);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                TeeBoxLog.warn("TaskEngine", "Failed to cancel " + taskId, e);
            }
            return false;
        }
    }

    boolean isActive(String taskId) {
        Assignment entry = active.get(taskId);
        if (entry == null) return false;
        synchronized (entry) {
            return entry.live();
        }
    }

    void forget(String taskId) {
        Assignment entry = active.remove(taskId);
        if (entry == null) return;
        synchronized (entry) {
            entry.expired = true;
            if (entry.pending != null) queues.get(entry.task.shellHost).waiting.remove(entry);
            entry.notifyAll();
        }
    }
}
