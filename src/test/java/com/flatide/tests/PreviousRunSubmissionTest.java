package com.flatide.tests;

import com.flatide.teebox.DuplicateRunPolicy;
import com.flatide.teebox.RunInfo;
import com.flatide.teebox.RunManager;
import com.flatide.teebox.RunRequest;
import com.flatide.teebox.RunStatus;
import com.flatide.teebox.TeeBoxConfig;
import com.flatide.teebox.TeeBoxServer;
import com.flatide.teebox.client.TeeBoxClient;
import com.flatide.teebox.client.TeeBoxClient.PreviousRunConflictException;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class PreviousRunSubmissionTest {
    private static final String SLOW = "SLEEP(60000)\nreturn 1\n";
    private static final String QUICK = "return 2\n";

    @Test
    public void bothPoliciesCoverRunningQueuedAndPendingRunsIndependently() throws Exception {
        TeeBoxServer server = startServer(Files.createTempDirectory("previous-run").toFile());
        RunManager manager = server.getRunManager();
        TeeBoxClient client = new TeeBoxClient(baseUrl(server));
        try {
            for (String script : List.of("work", "serial")) {
                assertEquals("reject", client.registerScript(script, SLOW, true).get("duplicateRunPolicy"));
                client.addScriptVersion(script, QUICK, false);
            }
            client.updateScriptSettings("serial", 1, true, "");
            String running = submit(client, "work", "1", null);
            awaitStatus(manager, running, RunStatus.RUNNING);
            String queued = submit(client, "work", "1", null);
            String independent = submit(client, "serial", "1", null);
            awaitStatus(manager, independent, RunStatus.RUNNING);
            String pending = submit(client, "serial", "1", null);

            assertRejected(client, "work", running, "RUNNING");
            assertRejected(client, "work", queued, "QUEUED");
            assertRejected(client, "serial", pending, "PENDING");
            assertEquals(4, manager.countRuns(null));

            var moduleClient = new com.flatide.teebox.TeeBoxClient(baseUrl(server), null);
            moduleClient.updateScriptSettings("work", 0, false, "", "cancel");
            client.updateScriptSettings("serial", 1, true, "", "cancel");
            IOException wrongScript = assertThrows(IOException.class,
                () -> submit(client, "work", "2", independent));
            assertTrue(wrongScript.getMessage(), wrongScript.getMessage().contains("HTTP 400"));
            RunInfo debug = manager.prepareScriptDebug("work", "2", null, Map.of(), 1000, false, "tester").run;
            try {
                IOException debugId = assertThrows(IOException.class, () -> submit(client, "work", "2", debug.runId));
                assertTrue(debugId.getMessage(), debugId.getMessage().contains("HTTP 400"));
            } finally {
                manager.discardTransientDebugRun(debug.runId);
            }
            assertThrows(IOException.class, () -> submit(client, "work", "999", running));
            assertEquals(RunStatus.RUNNING, manager.getRun(running).status);
            assertEquals(4, manager.countRuns(null));

            String nextQueued = (String) moduleClient.submitRun("work", "2", null, queued).get("runId");
            String nextPending = submit(client, "serial", "2", pending);
            assertEquals(RunStatus.CANCELLED, manager.getRun(queued).status);
            assertEquals(RunStatus.CANCELLED, manager.getRun(pending).status);
            assertNull(manager.getRun(queued).startedAt);
            assertNull(manager.getRun(pending).startedAt);
            assertEquals(RunStatus.QUEUED, manager.getRun(nextQueued).status);
            assertEquals(RunStatus.PENDING, manager.getRun(nextPending).status);
            String nextRunning = submit(client, "work", "2", running);
            awaitStatus(manager, nextRunning, RunStatus.COMPLETED);
            awaitStatus(manager, nextQueued, RunStatus.COMPLETED);
            assertEquals(RunStatus.CANCELLED, manager.getRun(running).status);
            assertTrue(manager.getRun(nextRunning).startedAt >= manager.getRun(running).endedAt);
            assertEquals(RunStatus.RUNNING, manager.getRun(independent).status);
            client.cancelRun(independent);
            awaitStatus(manager, nextPending, RunStatus.COMPLETED);
        } finally {
            stopServer(server);
        }
    }

    @Test
    public void repeatedUnknownPreviousRunIdStartsIndependentRunsUnderEitherPolicy() throws Exception {
        Path dataDir = Files.createTempDirectory("unknown-previous-run");
        TeeBoxServer server = startServer(dataDir.toFile());
        try {
            TeeBoxClient client = new TeeBoxClient(baseUrl(server));
            client.registerScript("work", SLOW, true);
            for (String policy : List.of("reject", "cancel")) {
                client.updateScriptSettings("work", 0, true, "", policy);
                String first = submit(client, "work", null, "unknown");
                String second = submit(client, "work", null, "unknown");
                assertNotEquals(first, second);
                for (String id : List.of(first, second)) {
                    awaitStatus(server.getRunManager(), id, RunStatus.RUNNING);
                    assertNull(client.getRun(id).get("previousRunId"));
                    Path file = dataDir.resolve("runs").resolve(id + ".json");
                    JsonObject saved = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                    assertFalse(saved.has("previousRunId"));
                }
            }
        } finally {
            stopServer(server);
        }
    }

    @Test
    public void concurrentRetriesOfAFinishedRunGetOneSuccessorAcrossRestart() throws Exception {
        File dataDir = Files.createTempDirectory("previous-run-restart").toFile();
        TeeBoxServer server = startServer(dataDir);
        String previous;
        String successor;
        try (var pool = Executors.newFixedThreadPool(2)) {
            TeeBoxClient client = new TeeBoxClient(baseUrl(server));
            client.registerScript("quick", QUICK, true);
            previous = submit(client, "quick", null, null);
            awaitStatus(server.getRunManager(), previous, RunStatus.COMPLETED);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger conflicts = new AtomicInteger();
            List<Future<String>> attempts = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                attempts.add(pool.submit(() -> {
                    start.await();
                    try {
                        return submit(client, "quick", null, previous);
                    } catch (PreviousRunConflictException conflict) {
                        conflicts.incrementAndGet();
                        assertEquals("COMPLETED", conflict.getPreviousRunStatus());
                        assertNotNull(conflict.getSuccessorRunId());
                        return conflict.getSuccessorRunId();
                    }
                }));
            }
            start.countDown();
            successor = attempts.get(0).get(10, TimeUnit.SECONDS);
            assertEquals(successor, attempts.get(1).get(10, TimeUnit.SECONDS));
            assertEquals(1, conflicts.get());
            assertEquals(2, server.getRunManager().countRuns(null));
            assertEquals(previous, client.getRun(successor).get("previousRunId"));
            awaitStatus(server.getRunManager(), successor, RunStatus.COMPLETED);
        } finally {
            stopServer(server);
        }
        // Model a crash after accepting the successor but before flushing the predecessor.
        Path previousFile = dataDir.toPath().resolve("runs").resolve(previous + ".json");
        JsonObject record = JsonParser.parseString(Files.readString(previousFile)).getAsJsonObject();
        assertEquals(successor, record.remove("successorRunId").getAsString());
        Files.writeString(previousFile, record.toString());
        server = startServer(dataDir);
        try {
            TeeBoxClient client = new TeeBoxClient(baseUrl(server));
            PreviousRunConflictException replay = assertThrows(PreviousRunConflictException.class,
                () -> submit(client, "quick", null, previous));
            assertEquals(successor, replay.getSuccessorRunId());
            assertEquals("COMPLETED",
                client.runAndWait("quick", null, null, 10000, null, successor).get("status"));
        } finally {
            stopServer(server);
        }
    }

    @Test
    public void cancellingAWaitingReplacementKeepsItsSuccessorBehindTheOriginal() throws Exception {
        CountDownLatch cancelling = new CountDownLatch(1);
        CountDownLatch allowCancel = new CountDownLatch(1);
        AtomicReference<String> original = new AtomicReference<>();
        RunManager manager = new RunManager(Files.createTempDirectory("previous-run-handoff").toFile(), 2) {
            @Override public boolean cancelRun(String runId, String reason) {
                if (runId.equals(original.get())) {
                    cancelling.countDown();
                    try {
                        assertTrue(allowCancel.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                }
                return super.cancelRun(runId, reason);
            }
        };
        try (var submitter = Executors.newSingleThreadExecutor()) {
            manager.registerScriptVersion("s", "1", SLOW, null, List.of(), true);
            manager.registerScriptVersion("s", "2", QUICK, null, List.of(), false);
            manager.updateScriptSettings("s", 0, true, null, DuplicateRunPolicy.CANCEL);
            original.set(manager.submit(request("1", null)).runId);
            awaitStatus(manager, original.get(), RunStatus.RUNNING);
            Future<RunInfo> replacement = submitter.submit(() -> manager.submit(request("2", original.get())));
            try {
                assertTrue(cancelling.await(10, TimeUnit.SECONDS));
                RunInfo waiting = manager.listRuns("PENDING", "s", 0, 10).get(0);
                String next = manager.submit(request("2", waiting.runId)).runId;
                assertEquals(RunStatus.CANCELLED, manager.getRun(waiting.runId).status);
                assertEquals(RunStatus.PENDING, manager.getRun(next).status);
                assertEquals(1, manager.getPendingScriptRunsCount());
                assertTrue(manager.cancelRun(next, "cancelled by caller"));
                String latest = manager.submit(request("2", next)).runId;
                awaitStatus(manager, manager.submit(request("2", null)).runId, RunStatus.COMPLETED);
                assertEquals(RunStatus.RUNNING, manager.getRun(original.get()).status);
                assertEquals(RunStatus.PENDING, manager.getRun(latest).status);
                CountDownLatch drained = new CountDownLatch(1);
                manager.setExitHandler(status -> drained.countDown());
                manager.startDraining(20000);
                allowCancel.countDown();
                assertEquals(waiting.runId, replacement.get(10, TimeUnit.SECONDS).runId);
                assertTrue(drained.await(10, TimeUnit.SECONDS));
                assertEquals(RunStatus.COMPLETED, manager.getRun(latest).status);
                assertTrue(manager.getRun(latest).startedAt >= manager.getRun(original.get()).endedAt);
                assertNull(manager.getRun(waiting.runId).startedAt);
                assertNull(manager.getRun(next).startedAt);
                assertEquals(0, manager.getPendingScriptRunsCount());
            } finally {
                allowCancel.countDown();
            }
        } finally {
            if (original.get() != null) manager.cancelRun(original.get(), "test cleanup");
            manager.shutdown();
        }
    }

    @Test
    public void settingsAndHeadersAreValidatedBeforeAnyRunIsChanged() throws Exception {
        Path dataDir = Files.createTempDirectory("previous-run-settings");
        TeeBoxServer server = startServer(dataDir.toFile());
        try {
            String base = baseUrl(server);
            TeeBoxClient client = new TeeBoxClient(base);
            client.registerScript("settings", QUICK, true);
            Path metadata = dataDir.resolve("script-registry/settings/script.json");
            JsonObject legacy = JsonParser.parseString(Files.readString(metadata)).getAsJsonObject();
            legacy.remove("duplicateRunPolicy");
            Files.writeString(metadata, legacy.toString());
            assertEquals("reject", client.getScript("settings").get("duplicateRunPolicy"));
            var http = HttpClient.newHttpClient();
            var save = HttpRequest.newBuilder(URI.create(base + "/admin/scripts/settings/settings"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("duplicateRunPolicy=cancel&maxConcurrentRuns=2")).build();
            assertEquals(302, http.send(save, HttpResponse.BodyHandlers.discarding()).statusCode());
            assertEquals("cancel", client.updateScriptSettings("settings", 2, true, "").get("duplicateRunPolicy"));
            var page = HttpRequest.newBuilder(URI.create(base + "/admin/scripts/settings")).build();
            assertTrue(http.send(page, HttpResponse.BodyHandlers.ofString()).body().contains("value='cancel' selected"));
            for (String invalid : List.of("\"replace\"", "true", "null")) {
                var put = HttpRequest.newBuilder(URI.create(base + "/api/publisher/scripts/settings/settings"))
                    .PUT(HttpRequest.BodyPublishers.ofString("{\"duplicateRunPolicy\":" + invalid + "}")).build();
                assertEquals(400, http.send(put, HttpResponse.BodyHandlers.discarding()).statusCode());
            }
            Map<String, Object> settings = client.getScript("settings");
            assertEquals("cancel", settings.get("duplicateRunPolicy"));
            assertEquals(Boolean.TRUE, settings.get("immediate"));
            var changePolicy = HttpRequest.newBuilder(URI.create(base + "/api/publisher/scripts/settings/settings"))
                .PUT(HttpRequest.BodyPublishers.ofString("{\"duplicateRunPolicy\":\"reject\"}")).build();
            assertEquals(200, http.send(changePolicy, HttpResponse.BodyHandlers.discarding()).statusCode());
            settings = client.getScript("settings");
            assertEquals("reject", settings.get("duplicateRunPolicy"));
            assertEquals(2, ((Number) settings.get("maxConcurrentRuns")).intValue());
            assertEquals(Boolean.TRUE, settings.get("immediate"));

            var submit = HttpRequest.newBuilder(URI.create(base + "/api/client/scripts/settings/runs"))
                .POST(HttpRequest.BodyPublishers.ofString("{}"));
            for (var bad : List.of(submit.copy().header("X-TeeBox-Previous-Run-Id", ""),
                    submit.copy().headers("X-TeeBox-Previous-Run-Id", "a", "X-TeeBox-Previous-Run-Id", "b"))) {
                assertEquals(400, http.send(bad.build(), HttpResponse.BodyHandlers.discarding()).statusCode());
            }
            assertEquals(0, server.getRunManager().countRuns(null));
        } finally {
            stopServer(server);
        }
    }

    @Test
    public void failedSuccessorRegistrationLeavesTheOriginalRunningAndRetryable() throws Exception {
        Path data = Files.createTempDirectory("previous-run-save");
        RunManager manager = new RunManager(data.toFile(), 2);
        try {
            manager.registerScriptVersion("s", "1", SLOW, null, List.of(), true);
            manager.registerScriptVersion("s", "2", QUICK, null, List.of(), false);
            manager.updateScriptSettings("s", 0, false, null, DuplicateRunPolicy.CANCEL);
            String original = manager.submit(request("1", null)).runId;
            awaitStatus(manager, original, RunStatus.RUNNING);
            Path runs = data.resolve("runs");
            Path saved = Files.move(runs, data.resolve("saved-runs"));
            try {
                assertThrows(RuntimeException.class, () -> manager.submit(request("2", original)));
                assertEquals(1, manager.countRuns(null));
                assertEquals(RunStatus.RUNNING, manager.getRun(original).status);
            } finally {
                Files.move(saved, runs);
            }
            awaitStatus(manager, manager.submit(request("2", original)).runId, RunStatus.COMPLETED);
            assertEquals(RunStatus.CANCELLED, manager.getRun(original).status);
        } finally {
            for (RunInfo run : manager.listRuns()) manager.cancelRun(run.runId, "test cleanup");
            manager.shutdown();
        }
    }

    /**
     * Submissions with no predecessor or a missing predecessor register before taking the
     * admission lock. A submission referencing a retained predecessor registers under the lock.
     */
    @Test
    public void onlyAGuardedSubmitRegistersUnderTheAdmissionLock() throws Exception {
        RunManager manager = new RunManager(Files.createTempDirectory("previous-run-lock").toFile(), 2);
        try (var submitter = Executors.newFixedThreadPool(3)) {
            manager.registerScriptVersion("s", "1", QUICK, null, List.of(), true);
            String first = manager.submit(request("1", null)).runId;
            awaitStatus(manager, first, RunStatus.COMPLETED);
            java.lang.reflect.Field field = RunManager.class.getDeclaredField("lifecycleLock");
            field.setAccessible(true);
            Object lock = field.get(manager);
            Future<RunInfo> independent;
            Future<RunInfo> missingPrevious;
            Future<RunInfo> guarded;
            synchronized (lock) {
                independent = submitter.submit(() -> manager.submit(request("1", null)));
                missingPrevious = submitter.submit(() -> manager.submit(request("1", "unknown")));
                guarded = submitter.submit(() -> manager.submit(request("1", first)));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (manager.countRuns(null) < 3 && System.nanoTime() < deadline) Thread.sleep(10);
                Thread.sleep(200);
                assertEquals(3, manager.countRuns(null));
                assertTrue(manager.listRuns().stream().allMatch(run -> run.previousRunId == null));
                assertFalse(independent.isDone());
                assertFalse(missingPrevious.isDone());
                assertFalse(guarded.isDone());
            }
            awaitStatus(manager, independent.get(10, TimeUnit.SECONDS).runId, RunStatus.COMPLETED);
            RunInfo unlinked = missingPrevious.get(10, TimeUnit.SECONDS);
            assertNull(unlinked.previousRunId);
            awaitStatus(manager, unlinked.runId, RunStatus.COMPLETED);
            RunInfo successor = guarded.get(10, TimeUnit.SECONDS);
            assertEquals(first, successor.previousRunId);
            awaitStatus(manager, successor.runId, RunStatus.COMPLETED);
        } finally {
            manager.shutdown();
        }
    }

    private static String submit(TeeBoxClient client, String script, String version, String previous) throws IOException {
        return (String) client.submitRun(script, version, null, null, null, previous).get("runId");
    }

    private static void assertRejected(TeeBoxClient client, String script, String previous, String status) {
        var conflict = assertThrows(PreviousRunConflictException.class, () -> submit(client, script, "2", previous));
        assertEquals(status, conflict.getPreviousRunStatus());
        assertNull(conflict.getSuccessorRunId());
    }

    private static RunRequest request(String version, String previous) {
        RunRequest request = new RunRequest();
        request.scriptId = "s";
        request.version = version;
        request.previousRunId = previous;
        return request;
    }

    private static void awaitStatus(RunManager manager, String id, RunStatus expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (manager.getRun(id).status != expected && System.nanoTime() < deadline) Thread.sleep(10);
        assertEquals(id, expected, manager.getRun(id).status);
    }

    private static TeeBoxServer startServer(File dataDir) throws IOException {
        TeeBoxConfig config = new TeeBoxConfig();
        config.dataDir = dataDir;
        config.bindAddress = "127.0.0.1";
        config.port = 0;
        config.maxConcurrentRuns = 1;
        TeeBoxServer server = new TeeBoxServer(config);
        server.start();
        return server;
    }

    private static String baseUrl(TeeBoxServer server) {
        return "http://127.0.0.1:" + server.getPort();
    }

    private static void stopServer(TeeBoxServer server) {
        RunManager manager = server.getRunManager();
        for (RunInfo run : manager.listRuns()) manager.cancelRun(run.runId, "test cleanup");
        server.stop();
    }
}
