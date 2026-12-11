package com.flatide.teebox;

public enum RunStatus {
    QUEUED,      // in global thread pool queue
    PENDING,     // waiting for a per-script slot or for the previous run to finish
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED,   // stopped by operator/client cancel or run timeout (terminal; reason in errorMessage)
    SERVER_RESTARTED
}
