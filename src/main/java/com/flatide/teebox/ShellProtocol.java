package com.flatide.teebox;

import com.flatide.propertee2.task.TaskRequest;
import com.google.gson.Gson;

/** Wire types shared by the coordinator and the worker. No filesystem paths for task storage. */
final class ShellProtocol {
    static final Gson JSON = new Gson();
    static final int CHUNK_BYTES = 64 * 1024;

    record Job(String taskId, String host, String leaseId, long workerTimeoutMs, TaskRequest request) {}

    /** Offsets count unencoded bytes. Only the final update has an outcome. */
    record Update(String taskId, String leaseId, long stdoutOffset, String stdout,
                  long stderrOffset, String stderr, Integer outcome) {}

    record Reply(String action) {}

    private ShellProtocol() {}
}
