package com.flatide.teebox;

/** A guarded submit lost to the previous run or to another accepted successor. */
final class PreviousRunConflict extends IllegalStateException {
    private static final long serialVersionUID = 1L;
    final String previousRunId;
    final RunStatus previousRunStatus;
    final String successorRunId;

    PreviousRunConflict(String previousRunId, RunStatus status, String successorRunId) {
        super(successorRunId == null
            ? "Previous run " + previousRunId + " is still " + status
            : "Previous run " + previousRunId + " already has successor " + successorRunId);
        this.previousRunId = previousRunId;
        this.previousRunStatus = status;
        this.successorRunId = successorRunId;
    }
}
