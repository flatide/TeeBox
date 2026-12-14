package com.flatide.teebox;

import com.flatide.propertee2.task.Task;
import com.flatide.propertee2.task.TaskRequest;
import com.flatide.propertee2.task.TaskStatus;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Coordinator-local metadata. No worker PID, environment overrides or credentials are stored. */
final class RemoteShell extends Task {
    static final String HOST_ENV = "TEEBOX_SHELL_HOST";
    static final String CWD_ENV = "TEEBOX_SHELL_CWD";
    static final int KILLED = -9;
    static final int LOST = -1;

    String shellHost;
    String leaseId;
    long workerTimeoutMs;
    boolean cancelRequested;

    static String requireHost(String host) {
        if (host == null || !host.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}")) {
            throw new IllegalArgumentException("Invalid SHELL_HOST name");
        }
        return host;
    }

    static Set<String> parseHosts(String value) {
        if (value == null || value.isBlank()) return Set.of();
        Set<String> hosts = new HashSet<>();
        for (String name : value.split(",", -1)) hosts.add(requireHost(name.trim()));
        return Set.copyOf(hosts);
    }

    static RemoteShell prepare(File tasksDir, String host, long workerTimeoutMs, TaskRequest request) {
        RemoteShell task = new RemoteShell();
        task.taskId = "r-" + UUID.randomUUID();
        task.shellHost = host;
        task.leaseId = UUID.randomUUID().toString();
        task.workerTimeoutMs = workerTimeoutMs;
        task.runId = request.runId;
        task.threadId = request.threadId;
        task.threadName = request.threadName;
        task.command = request.command;
        task.cwd = request.cwd;
        task.timeoutMs = request.timeoutMs;
        task.status = TaskStatus.RUNNING;
        task.alive = true;
        task.startTime = System.currentTimeMillis();
        task.bindFiles(new File(tasksDir, "task-" + task.taskId));
        try {
            Files.createDirectory(task.taskDir.toPath());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to prepare SHELL on " + host, e);
        }
        return task;
    }
}
