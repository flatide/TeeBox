package com.flatide.teebox;

import com.flatide.propertee2.task.TaskRequest;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** Advance only the coordinator's clock so expiry boundaries need no wall-clock sleeps. */
public class ShellDispatchTest {
    @Rule public TemporaryFolder data = new TemporaryFolder();
    private static final long TIMEOUT = 3000;
    private long nowMs;
    private final ShellDispatch dispatch = new ShellDispatch(Set.of("one", "two"), TIMEOUT,
            () -> TimeUnit.MILLISECONDS.toNanos(nowMs));

    private RemoteShell enqueue(String host) {
        TaskRequest request = new TaskRequest();
        request.command = "echo hello";
        RemoteShell task = RemoteShell.prepare(data.getRoot(), host, TIMEOUT, request);
        dispatch.enqueue(task, request);
        return task;
    }

    private ShellProtocol.Update heartbeat(RemoteShell task) {
        return new ShellProtocol.Update(task.taskId, task.leaseId, 0, "", 0, "", null);
    }

    @Test public void progressOnlyKeepsTheSameQueueAndReportingAssignmentAlive() throws Exception {
        RemoteShell silent = enqueue("one");
        RemoteShell busy = enqueue("one");
        RemoteShell queued = enqueue("one");
        RemoteShell elsewhere = enqueue("two");
        assertEquals(silent.taskId, dispatch.claim("one").taskId());
        assertEquals(busy.taskId, dispatch.claim("one").taskId());

        nowMs = TIMEOUT - 1;
        assertEquals("run", dispatch.update("one", heartbeat(busy)).action());
        assertNull(dispatch.update("two", heartbeat(busy)));
        nowMs = TIMEOUT;
        assertTrue(dispatch.isActive(busy.taskId));
        assertTrue(dispatch.isActive(queued.taskId));
        assertFalse(dispatch.isActive(silent.taskId));
        assertFalse(dispatch.isActive(elsewhere.taskId));

        nowMs = 2 * TIMEOUT - 2;
        assertNull(dispatch.update("one", heartbeat(silent)));
        assertTrue(dispatch.isActive(queued.taskId));
        nowMs++;
        assertFalse(dispatch.isActive(queued.taskId));
        assertFalse(dispatch.isActive(busy.taskId));
    }

    @Test public void claimKeepsOtherPendingWorkAliveButStartsAnIndependentLease() throws Exception {
        RemoteShell first = enqueue("one");
        RemoteShell second = enqueue("one");
        nowMs = TIMEOUT - 1;
        assertEquals(first.taskId, dispatch.claim("one").taskId());
        nowMs = TIMEOUT + 1;
        assertTrue(dispatch.isActive(second.taskId));
        assertEquals(second.taskId, dispatch.claim("one").taskId());
        nowMs = 2 * TIMEOUT - 1;
        assertFalse(dispatch.isActive(first.taskId));
        assertTrue(dispatch.isActive(second.taskId));
    }

    @Test public void lateClaimSkipsExpiredWorkEvenBeforeTheNextStatusCheck() throws Exception {
        RemoteShell expired = enqueue("one");
        nowMs = TIMEOUT - 1;
        RemoteShell fresh = enqueue("one");
        nowMs = TIMEOUT;
        assertEquals(fresh.taskId, dispatch.claim("one").taskId());
        assertFalse(dispatch.isActive(expired.taskId));
        assertTrue(dispatch.isActive(fresh.taskId));
    }
}
