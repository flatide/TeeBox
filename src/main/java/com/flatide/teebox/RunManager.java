package com.flatide.teebox;

import com.flatide.propertee2.runtime.TypeChecker;
import com.flatide.propertee2.scheduler.ThreadContext;
import com.flatide.propertee2.task.Task;
import com.flatide.propertee2.task.TaskInfo;
import com.flatide.propertee2.task.TaskObservation;
import com.flatide.propertee2.value.TeeFormat;
import com.flatide.teebox.lifecycle.TaskLifecycle;
import com.flatide.teebox.webhook.WebhookDispatcher;
import com.flatide.teebox.webhook.WebhookHttpClient;
import com.flatide.teebox.webhook.WebhookStore;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public class RunManager {
    private static final int MAX_LOG_LINES = 200;
    private static final int ARCHIVED_STDOUT_LINES = 50;
    private static final int ARCHIVED_STDERR_LINES = 20;
    private static final long WEBHOOK_TOMBSTONE_MARGIN_MS = 24L * 60L * 60L * 1000L;
    private static final long FLUSH_INTERVAL_MS = 2000L;

    private final File dataDir;
    private final RunRegistry runRegistry;
    private final ScriptRegistry scriptRegistry;
    private final ManagedTaskEngine managedTaskEngine;
    private final ThreadPoolExecutor runExecutor;
    private final ScriptExecutor scriptExecutor;
    private final StreamResultSupport streamSupport;
    private final SystemInfoCollector systemInfoCollector;
    private final ScheduledExecutorService maintenanceScheduler;
    private final long maintenanceIntervalMs;
    private final long scriptRetentionMs;
    private final WebhookDispatcher webhookDispatcher;   // null when webhooks are disabled
    private final java.util.concurrent.ConcurrentHashMap<String, Future<?>> activeRuns = new java.util.concurrent.ConcurrentHashMap<String, Future<?>>();
    // --- run cancel/timeout state (entries live only while the run is active) ---
    //
    // The abort handle and the cancel latch belong to one execution of a run and are kept under
    // that execution's key (attemptKey), not under the run id: a debug run is executed again under
    // the id it has, and what was asked of one attempt must not be found by the next.
    /** Engine abort handles, registered by executeRun's onCancelHandle once the engine exists. */
    private final java.util.concurrent.ConcurrentHashMap<String, Runnable> abortHandles = new java.util.concurrent.ConcurrentHashMap<String, Runnable>();
    /** Thread controls of running executions, registered with the abort handles (spec v0.39.0). */
    private final java.util.concurrent.ConcurrentHashMap<String, ScriptExecutor.ThreadControl> threadControls =
        new java.util.concurrent.ConcurrentHashMap<String, ScriptExecutor.ThreadControl>();
    /** Cancel-latch, by attempt. Set by cancelRun BEFORE acting, re-checked at handle
     *  registration and at run completion — closes every register/complete race. */
    private final java.util.concurrent.ConcurrentHashMap<String, CancelLatch> cancelLatches = new java.util.concurrent.ConcurrentHashMap<String, CancelLatch>();
    private final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ScheduledFuture<?>> timeoutTasks = new java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ScheduledFuture<?>>();
    private final ScheduledExecutorService timeoutScheduler;
    private final long defaultRunTimeoutMs;
    private final java.util.List<Runnable> extraMaintenanceTasks = new java.util.concurrent.CopyOnWriteArrayList<Runnable>();
    private final java.util.concurrent.ConcurrentHashMap<String, TaskOutputWatcher> outputWatchers = new java.util.concurrent.ConcurrentHashMap<String, TaskOutputWatcher>();
    private final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger> scriptActiveCount = new java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>();
    private final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentLinkedQueue<PendingRun>> scriptPendingQueue = new java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentLinkedQueue<PendingRun>>();
    private final ThreadPoolExecutor immediateExecutor;
    private final long startTimeMs = System.currentTimeMillis();
    private volatile boolean shutdownRequested = false;
    /** Serializes the shutdown flag flip + executor close against submit()'s final enqueue/park
     *  decision: without it, a submit that passed the entry check could park a PENDING run or hit
     *  a closed executor after shutdown began (TOCTOU). Lock order: lifecycleLock -> per-script
     *  count monitor -> run monitor; nothing takes them in reverse. */
    private final Object lifecycleLock = new Object();
    /** Runs waiting for their named predecessor to finish. Guarded by lifecycleLock. */
    private final Map<String, PendingRun> waitingForPrevious = new LinkedHashMap<>();
    private volatile boolean draining = false;
    private volatile long drainStartedAt = 0;

    /** A cancel asked of one execution of a run: its reason, and whether that execution ended on it. */
    private static final class CancelLatch {
        final String reason;
        volatile boolean carriedOut;
        CancelLatch(String reason) {
            this.reason = reason;
        }
    }

    /** The key of one execution of a run, for the state that is kept per execution. */
    private static String attemptKey(String runId, long attempt) {
        return runId + "#" + attempt;
    }

    private static long attemptOf(RunInfo run) {
        synchronized (run) {
            return run.attempt;
        }
    }

    private record PendingRun(RunInfo run, File scriptFile, int maxPerScript) {}

    ShellDispatch shellDispatch() {
        return managedTaskEngine.shellDispatch();
    }

    public RunManager(File dataDir, int maxConcurrentRuns) {
        this(dataDir, maxConcurrentRuns, null);
    }

    public RunManager(File dataDir, int maxConcurrentRuns, TeeBoxConfig teeBoxConfig) {
        // Resolve every retention setting before loading/archiving anything. In particular, an
        // invalid maintenance interval must not fail only after startup archival has run.
        TeeBoxConfig settings = teeBoxConfig != null ? teeBoxConfig : new TeeBoxConfig();
        long runRetentionMs = TeeBoxConfig.durationProperty("propertee.teebox.runRetentionMs", settings.runRetentionMs);
        long runArchiveRetentionMs = TeeBoxConfig.durationProperty("propertee.teebox.runArchiveRetentionMs", settings.runArchiveRetentionMs);
        this.maintenanceIntervalMs = TeeBoxConfig.positiveDurationProperty("propertee.teebox.maintenanceIntervalMs", settings.maintenanceIntervalMs);
        this.scriptRetentionMs = TeeBoxConfig.durationProperty("propertee.teebox.scriptRetentionMs", settings.scriptRetentionMs);
        long taskRetentionMs = TeeBoxConfig.durationProperty("propertee.task.retentionMs", settings.taskRetentionMs);
        long taskArchiveRetentionMs = TeeBoxConfig.durationProperty("propertee.task.archiveRetentionMs", settings.taskArchiveRetentionMs);
        TeeBoxLog.info("RunManager", "Retention settings (ms): runRetentionMs=" + runRetentionMs
                + ", runArchiveRetentionMs=" + runArchiveRetentionMs + ", taskRetentionMs=" + taskRetentionMs
                + ", taskArchiveRetentionMs=" + taskArchiveRetentionMs + ", scriptRetentionMs=" + scriptRetentionMs
                + ", maintenanceIntervalMs=" + maintenanceIntervalMs);
        this.dataDir = dataDir;
        if (!this.dataDir.exists() && !this.dataDir.mkdirs()) {
            throw new IllegalStateException("Failed to create data directory: " + this.dataDir.getAbsolutePath());
        }
        int maxLogLines = (teeBoxConfig != null && teeBoxConfig.runOutputMaxLines > 0)
            ? teeBoxConfig.runOutputMaxLines : MAX_LOG_LINES;
        this.defaultRunTimeoutMs = (teeBoxConfig != null && teeBoxConfig.runTimeoutMs > 0)
            ? teeBoxConfig.runTimeoutMs : 0L;
        // Every store is made before any of them loads, recovers or sweeps. Each asks its
        // directory when it is made (see DataDirectory), so a start that is refused over one of
        // them has not acted on the others. The run registry comes last: it saves the runs the
        // server had stopped on as soon as it has loaded them.
        this.scriptRegistry = new ScriptRegistry(this.dataDir);
        this.managedTaskEngine = new ManagedTaskEngine(this.dataDir.getAbsolutePath(), createHostInstanceId(),
                taskRetentionMs, taskArchiveRetentionMs, null, settings.shellHosts, settings.shellWorkerTimeoutMs);
        boolean webhooks = teeBoxConfig != null && teeBoxConfig.webhookEnabled;
        WebhookStore webhookStore = webhooks ? new WebhookStore(this.dataDir) : null;
        this.runRegistry = new RunRegistry(this.dataDir, maxLogLines, ARCHIVED_STDOUT_LINES, ARCHIVED_STDERR_LINES, runRetentionMs, runArchiveRetentionMs);
        this.managedTaskEngine.init();
        this.managedTaskEngine.archiveExpiredTasks();
        String streamRootsSetting = teeBoxConfig != null ? teeBoxConfig.streamRoots : null;
        this.streamSupport = new StreamResultSupport(resolveStreamRoots(this.dataDir, streamRootsSetting));
        this.scriptExecutor = new ScriptExecutor(new TeeBoxPlatformProvider(this.dataDir),
            this.streamSupport, this.scriptRegistry);
        this.systemInfoCollector = teeBoxConfig != null ? new SystemInfoCollector(teeBoxConfig) : null;
        this.runExecutor = (ThreadPoolExecutor) Executors.newFixedThreadPool(Math.max(1, maxConcurrentRuns));
        this.immediateExecutor = (ThreadPoolExecutor) Executors.newCachedThreadPool();
        this.maintenanceScheduler = Executors.newSingleThreadScheduledExecutor();
        this.timeoutScheduler = Executors.newSingleThreadScheduledExecutor(new java.util.concurrent.ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "teebox-run-timeout");
                t.setDaemon(true);
                return t;
            }
        });
        if (webhooks) {
            // Purge only handles archived runs, so either disabled stage makes the retention
            // horizon unbounded; otherwise use the longer age (archive may be later than purge).
            // Archive and purge need separate sweeps: allow up to two normal scheduling delays,
            // with a minimum 24h margin. Saturate multiplication and addition so large intervals
            // cannot wrap and let startup reconcile re-enqueue delivered/dead callbacks.
            long runPurgeHorizonMs = runRetentionMs < 0 || runArchiveRetentionMs < 0
                    ? Long.MAX_VALUE : Math.max(runRetentionMs, runArchiveRetentionMs);
            long sweepDelayMs = maintenanceIntervalMs > Long.MAX_VALUE / 2
                    ? Long.MAX_VALUE : maintenanceIntervalMs * 2;
            long tombstoneMarginMs = Math.max(WEBHOOK_TOMBSTONE_MARGIN_MS, sweepDelayMs);
            long tombstoneRetentionMs = runPurgeHorizonMs > Long.MAX_VALUE - tombstoneMarginMs
                    ? Long.MAX_VALUE : runPurgeHorizonMs + tombstoneMarginMs;
            this.webhookDispatcher = new WebhookDispatcher(
                webhookStore, new WebhookHttpClient(),
                teeBoxConfig.webhookUrlAllowlist, teeBoxConfig.webhookTimeoutMs, 4, tombstoneRetentionMs);
        } else {
            this.webhookDispatcher = null;
        }
        // From here on background work is started, and what follows can still fail. A run manager
        // that is not made stops what it started: its caller has nothing to stop, and the threads
        // would go on scanning the outbox and sweeping the data directory of a server that never
        // came up.
        try {
            if (this.webhookDispatcher != null) {
                this.webhookDispatcher.start();
                // Startup reconcile: consider ALL non-purged terminal runs (incl. SERVER_RESTARTED) so a
                // crash in the enqueue gap is recovered no matter how long TeeBox was down (within run
                // retention). Periodic reconcile only needs a recent slice (runtime gaps end "just now").
                this.webhookDispatcher.reconcile(runRegistry.listCachedTerminalRuns());
                addMaintenanceTask(new Runnable() {
                    @Override
                    public void run() {
                        reconcileWebhooksRecent();
                    }
                });
                TeeBoxLog.info("RunManager", "Webhook delivery enabled");
            }
            startMaintenanceScheduler();
            maintainRuns();
        } catch (RuntimeException | Error failure) {
            try {
                shutdown();
            } catch (RuntimeException | Error stopFailed) {
                failure.addSuppressed(stopFailed);   // the failure of the start stays the one that is reported
            }
            throw failure;
        }
    }

    /** The webhook dispatcher, or null when webhooks are disabled (used for submit-time validation). */
    public WebhookDispatcher getWebhookDispatcher() {
        return webhookDispatcher;
    }

    // Periodic reconcile only needs to catch runtime enqueue failures, which happen at run
    // completion — i.e. "just now". A 1h slice is a generous margin over the maintenance interval.
    private static final long WEBHOOK_RECENT_RECONCILE_MS = 60L * 60L * 1000L;

    private void reconcileWebhooksRecent() {
        if (webhookDispatcher == null) {
            return;
        }
        long since = System.currentTimeMillis() - WEBHOOK_RECENT_RECONCILE_MS;
        webhookDispatcher.reconcile(runRegistry.listCachedRunsEndedSince(since));
    }

    public RunInfo submit(final RunRequest request) {
        if (draining || shutdownRequested) {
            throw new IllegalStateException("Server is shutting down; new runs are rejected");
        }
        final ScriptRegistry.ResolvedScript target = resolveRunTarget(request);
        requireNotTooDeep(request.props);
        // An input number past the double range, such as 1e999, reads as Infinity, which JSON has
        // no form for: the run could not be saved, so the request is refused before it exists.
        TeeFormat.NonFinite outOfRange = TeeFormat.firstNonFinite(request.props, "props");
        if (outOfRange != null) {
            throw new IllegalArgumentException(outOfRange.path() + " is " + outOfRange.number()
                + " (a number out of range), which JSON cannot represent");
        }
        final RunInfo run = new RunInfo();
        run.scriptPath = target.displayPath;
        run.scriptId = target.scriptId;
        run.version = target.version;
        run.scriptAbsolutePath = target.file.getAbsolutePath();
        run.status = RunStatus.QUEUED;
        run.createdAt = System.currentTimeMillis();
        run.maxIterations = request.maxIterations > 0 ? request.maxIterations : 1000;
        run.iterationLimitBehavior = request.warnLoops ? "warn" : "error";
        run.timeoutMs = request.timeoutMs > 0 ? request.timeoutMs : 0;
        run.properties = sanitizeProperties(request.props);
        run.callback = request.callback;
        run.submittedBy = request.userId;
        run.origin = request.origin;
        run.submittedFrom = request.clientAddress;

        run.immediate = target.script.immediate;
        run.previousRunId = request.previousRunId;
        PendingRun submission = new PendingRun(run, target.file, target.script.maxConcurrentRuns);
        if (acceptSubmission(submission, target.script.duplicateRunPolicy)) {
            cancelRun(run.previousRunId, "Cancelled by replacement run " + run.runId);
        }
        synchronized (run) {
            return run.copy();
        }
    }

    /** Commit one submission. Returns true when the caller needs to request cancellation after
     *  releasing the admission lock. */
    private boolean acceptSubmission(PendingRun submission, DuplicateRunPolicy policy) {
        RunInfo run = submission.run;
        if (run.previousRunId != null && runRegistry.getRawRun(run.previousRunId) != null) {
            synchronized (lifecycleLock) {
                // A purge can remove the record while this submit waits for the lock.
                RunInfo previous = runRegistry.getRawRun(run.previousRunId);
                if (previous != null) {
                    return acceptSuccessor(submission, previous, policy);
                }
            }
        }

        // An independent run claims nothing, so its first write happens outside the lock and
        // submits do not wait on one another's disk write.
        run.previousRunId = null;
        registerUnderNewId(run, false);
        synchronized (lifecycleLock) {
            if (shutdownRequested || draining) {
                runRegistry.markFailed(run, "Server is shutting down; run rejected before start");
                throw new IllegalStateException("Server is shutting down; new runs are rejected");
            }
            enqueueRun(submission);
        }
        return false;
    }

    /** Caller holds lifecycleLock from lookup through claiming the predecessor. */
    private boolean acceptSuccessor(PendingRun submission, RunInfo previous, DuplicateRunPolicy policy) {
        RunInfo run = submission.run;
        if (shutdownRequested || draining) {
            throw new IllegalStateException("Server is shutting down; new runs are rejected");
        }
        if (previous.debug || !run.scriptId.equals(previous.scriptId)) {
            throw new IllegalArgumentException("previousRunId must identify a non-debug run of script " + run.scriptId);
        }
        boolean cancelPrevious;
        synchronized (previous) {
            cancelPrevious = !RunRegistry.isTerminal(previous.status);
            if (previous.successorRunId != null || (cancelPrevious && policy != DuplicateRunPolicy.CANCEL)) {
                throw new PreviousRunConflict(previous.runId, previous.status, previous.successorRunId);
            }
        }
        if (cancelPrevious || isWaitingForPrevious(previous)) {
            run.status = RunStatus.PENDING;
        }

        // Claim the predecessor only after the successor's first record is on disk. A failed
        // submission leaves the previous run available and running. One id admits one successor.
        registerUnderNewId(run, false);
        synchronized (previous) {
            previous.successorRunId = run.runId;
            runRegistry.markDirty(previous);
        }
        if (run.status == RunStatus.PENDING) {
            waitingForPrevious.put(run.previousRunId, submission);
        } else {
            enqueueRun(submission);
        }
        return cancelPrevious;
    }

    /** Admit a run whose predecessor has finished to the existing script limit and executor. */
    private void enqueueRun(PendingRun submission) {
        RunInfo run = submission.run;
        if (submission.maxPerScript > 0) {
            java.util.concurrent.atomic.AtomicInteger count = getScriptActiveCount(run.scriptId);
            synchronized (count) {
                if (count.get() >= submission.maxPerScript) {
                    runRegistry.markPending(run);
                    getPendingQueue(run.scriptId).add(submission);
                    TeeBoxLog.info("RunManager", "Pending run " + run.runId + " for " + run.scriptId
                        + " (active=" + count.get() + " max=" + submission.maxPerScript + ")");
                    return;
                }
                count.incrementAndGet();
            }
        }
        if (run.status == RunStatus.PENDING) runRegistry.markQueued(run);
        submitToExecutor(run, submission.scriptFile, run.immediate ? immediateExecutor : runExecutor);
    }

    /** Caller holds lifecycleLock. A cancelled replacement stays linked until its predecessor
     *  finishes so that another replacement cannot start ahead of that predecessor. */
    private boolean isWaitingForPrevious(RunInfo run) {
        return run.previousRunId != null && waitingForPrevious.containsKey(run.previousRunId);
    }

    private void releaseSuccessor(RunInfo finished) {
        synchronized (lifecycleLock) {
            if (shutdownRequested || isWaitingForPrevious(finished)) return;
            PendingRun next = waitingForPrevious.remove(finished.runId);
            while (next != null) {
                if (next.run.status == RunStatus.PENDING) {
                    enqueueRun(next);
                    return;
                }
                next = waitingForPrevious.remove(next.run.runId);
            }
        }
    }

    private void submitToExecutor(final RunInfo run, final File scriptFile, ThreadPoolExecutor executor) {
        // The worker's cleanup removes this entry when the run finishes. A very fast run could
        // finish (and remove) BEFORE the put, re-inserting a completed Future that lingers until
        // purge. The shared run monitor orders the two: the worker's remove blocks until the put
        // has completed (executeRun's cleanup takes the same lock).
        synchronized (run) {
            Future<?> future = executor.submit(new Runnable() {
                @Override
                public void run() {
                    executeRun(run, scriptFile);
                }
            });
            activeRuns.put(run.runId, future);
        }
    }

    private java.util.concurrent.atomic.AtomicInteger getScriptActiveCount(String scriptId) {
        java.util.concurrent.atomic.AtomicInteger count = scriptActiveCount.get(scriptId);
        if (count == null) {
            scriptActiveCount.putIfAbsent(scriptId, new java.util.concurrent.atomic.AtomicInteger(0));
            count = scriptActiveCount.get(scriptId);
        }
        return count;
    }

    private java.util.concurrent.ConcurrentLinkedQueue<PendingRun> getPendingQueue(String scriptId) {
        java.util.concurrent.ConcurrentLinkedQueue<PendingRun> queue = scriptPendingQueue.get(scriptId);
        if (queue == null) {
            scriptPendingQueue.putIfAbsent(scriptId, new java.util.concurrent.ConcurrentLinkedQueue<PendingRun>());
            queue = scriptPendingQueue.get(scriptId);
        }
        return queue;
    }

    public List<ScriptInfo> listScripts() {
        return listScripts(false);
    }

    public List<ScriptInfo> listScripts(boolean includeDeleted) {
        List<ScriptInfo> scripts = scriptRegistry.listScripts(includeDeleted);
        List<ScriptInfo> result = new ArrayList<ScriptInfo>();
        for (ScriptInfo info : scripts) {
            result.add(info.copy());
        }
        return result;
    }

    public ScriptInfo getScript(String scriptId) {
        ScriptInfo info = scriptRegistry.loadScript(scriptId);
        return info != null ? info.copy() : null;
    }

    public List<Map<String, Object>> listClientScripts() {
        List<Map<String, Object>> catalog = new ArrayList<>();
        for (ScriptInfo script : scriptRegistry.listScripts()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("scriptId", script.scriptId);
            entry.put("alias", script.alias);
            entry.put("activeVersion", script.activeVersion);
            boolean defined = false;
            for (ScriptVersionInfo version : script.versions) {
                if (version.version.equals(script.activeVersion)) defined = version.inputSchema != null;
            }
            entry.put("hasInputSchema", defined);
            catalog.add(entry);
        }
        return catalog;
    }

    public ScriptInputs getScriptInputs(String scriptId, String version) {
        return scriptRegistry.getVersionInputs(scriptId, version);
    }

    public ScriptInputs updateScriptInputs(String scriptId, String version, ScriptInputSchema schema) {
        return scriptRegistry.updateVersionInputs(scriptId, version, schema);
    }

    public ScriptInfo registerScriptVersion(String scriptId,
                                            String version,
                                            String content,
                                            String description,
                                            List<String> labels,
                                            boolean activate) {
        return scriptRegistry.registerVersion(scriptId, version, content, description, labels, activate, null);
    }

    public ScriptInfo registerScriptVersion(String scriptId,
                                            String version,
                                            String content,
                                            String description,
                                            List<String> labels,
                                            boolean activate,
                                            List<OutputPublishRule> outputRules) {
        return scriptRegistry.registerVersion(scriptId, version, content, description, labels, activate, outputRules);
    }

    /** Registration variant that records {@code owner} when the call creates the script (see ScriptRegistry). */
    public ScriptInfo registerScriptVersion(String scriptId,
                                            String version,
                                            String content,
                                            String description,
                                            List<String> labels,
                                            boolean activate,
                                            List<OutputPublishRule> outputRules,
                                            String owner) {
        return scriptRegistry.registerVersion(scriptId, version, content, description, labels, activate, outputRules, owner);
    }

    /** Register a version and optionally update the script-level alias (null keeps the current alias). */
    public ScriptInfo registerScriptVersionWithAlias(String scriptId,
                                            String version,
                                            String content,
                                            String description,
                                            String alias,
                                            boolean activate,
                                            List<OutputPublishRule> outputRules,
                                            String owner) {
        return scriptRegistry.registerVersionDetailedWithAlias(scriptId, version, content,
            description, alias, activate, outputRules, owner).script;
    }

    /** Registration variant reporting the version identifier actually assigned (explicit or
     *  auto-incremented) — for callers that must point at the new version afterwards. */
    public ScriptRegistry.RegisteredVersion registerScriptVersionDetailed(String scriptId,
                                            String version,
                                            String content,
                                            String description,
                                            List<String> labels,
                                            boolean activate,
                                            List<OutputPublishRule> outputRules,
                                            String owner) {
        return scriptRegistry.registerVersionDetailed(scriptId, version, content, description, labels, activate, outputRules, owner);
    }

    public ScriptRegistry.RegisteredVersion registerScriptVersionDetailedWithAlias(String scriptId,
                                            String version,
                                            String content,
                                            String description,
                                            String alias,
                                            boolean activate,
                                            List<OutputPublishRule> outputRules,
                                            String owner) {
        return scriptRegistry.registerVersionDetailedWithAlias(scriptId, version, content,
            description, alias, activate, outputRules, owner);
    }

    public ScriptRegistry.RegisteredVersion registerScriptVersionWithInputs(String scriptId,
            String version, String content, String description, String alias, boolean activate,
            List<OutputPublishRule> outputRules, String owner, ScriptInputSchema inputSchema) {
        return scriptRegistry.registerVersionDetailedWithAlias(scriptId, version, content,
                description, alias, activate, outputRules, owner, inputSchema);
    }

    /** Create an empty script shell (no versions, not active); code is added later. See ScriptRegistry. */
    public ScriptInfo createScript(String scriptId, String owner) {
        return scriptRegistry.createScript(scriptId, owner);
    }

    public ScriptInfo createScript(String scriptId, String owner, String alias) {
        return scriptRegistry.createScript(scriptId, owner, alias);
    }

    public ScriptInfo updateScriptVersionContent(String scriptId, String version, String content) {
        return scriptRegistry.updateVersionContent(scriptId, version, content, null);
    }

    public ScriptInfo updateScriptVersionContent(String scriptId, String version, String content, List<OutputPublishRule> outputRules) {
        return scriptRegistry.updateVersionContent(scriptId, version, content, outputRules);
    }

    /** @param description tri-state: null = keep, "" = clear, text = replace. */
    public ScriptInfo updateScriptVersionContent(String scriptId, String version, String content,
                                                 List<OutputPublishRule> outputRules, String description) {
        return scriptRegistry.updateVersionContent(scriptId, version, content, outputRules, description);
    }

    public ScriptInfo updateScriptVersionContent(String scriptId, String version, String content,
            List<OutputPublishRule> outputRules, String description,
            boolean inputSchemaPresent, ScriptInputSchema inputSchema) {
        return scriptRegistry.updateVersionContent(scriptId, version, content, outputRules,
                description, inputSchemaPresent, inputSchema);
    }

    public ScriptInfo updateScriptSettings(String scriptId, int maxConcurrentRuns, boolean immediate) {
        return scriptRegistry.updateScriptSettings(scriptId, maxConcurrentRuns, immediate);
    }

    public ScriptInfo updateScriptSettings(String scriptId, int maxConcurrentRuns, boolean immediate,
                                           String alias) {
        return scriptRegistry.updateScriptSettings(scriptId, maxConcurrentRuns, immediate, alias);
    }

    public ScriptInfo updateScriptSettings(String scriptId, Integer maxConcurrentRuns, Boolean immediate,
                                           String alias, DuplicateRunPolicy duplicateRunPolicy) {
        return scriptRegistry.updateScriptSettings(scriptId, maxConcurrentRuns, immediate, alias, duplicateRunPolicy);
    }

    public ScriptInfo updateScriptOwner(String scriptId, String owner) {
        return scriptRegistry.updateScriptOwner(scriptId, owner);
    }

    public boolean deleteScript(String scriptId) {
        return scriptRegistry.deleteScript(scriptId);
    }

    public boolean restoreScript(String scriptId) {
        return scriptRegistry.restoreScript(scriptId);
    }

    public ScriptInfo deleteScriptVersion(String scriptId, String version) {
        return scriptRegistry.deleteVersion(scriptId, version);
    }

    public ScriptInfo duplicateScript(String sourceId, String newId, String owner) {
        return scriptRegistry.duplicateScript(sourceId, newId, owner);
    }

    /**
     * Editor pre-check: parse errors plus the unknown-builtin lint (ALL-CAPS calls that no builtin,
     * host function, or interpreter-dispatched name matches — guaranteed call-time failures). The
     * save paths validate syntax and the language's load-time rules only (a script every runtime
     * refuses before its first statement), so a lint hit blocks the UI save but never makes the API
     * reject a script a host function could make valid.
     */
    public List<String> validateScriptContent(String content) {
        return ScriptLint.check(content, scriptExecutor.knownFunctionNames());
    }

    /** The callable ALL-CAPS name set enumerated from the executing runtime (engine catalog +
     *  TeeBox host builtins) — the same set the server-side lint checks against. */
    public java.util.Set<String> getKnownFunctionNames() {
        return scriptExecutor.knownFunctionNames();
    }

    /** Register an additional maintenance task to run on every maintenance cycle. */
    public void addMaintenanceTask(Runnable task) {
        if (task != null) {
            extraMaintenanceTasks.add(task);
        }
    }

    public ScriptInfo activateScriptVersion(String scriptId, String version) {
        return scriptRegistry.activateVersion(scriptId, version);
    }

    public String getScriptVersionContent(String scriptId, String version) {
        return scriptRegistry.readVersionContent(scriptId, version);
    }

    public int countRuns(String status) {
        return runRegistry.countRuns(status);
    }

    /** Filtered count; {@code immediate}: null=all, TRUE=instant only, FALSE=exclude instant.
     *  {@code search}: case-insensitive substring on runId or scriptId. */
    public int countRuns(String status, Boolean immediate, String search) {
        return runRegistry.countRuns(status, immediate, search);
    }

    /** Filtered count with optional comma-separated run origins ({@code api,ui,debug}). */
    public int countRuns(String status, Boolean immediate, String search, String origin) {
        return runRegistry.countRuns(status, immediate, search, origin);
    }

    public List<RunInfo> listRuns() {
        return listRuns(null, 0, -1);
    }

    public List<RunInfo> listRuns(String status, int offset, int limit) {
        return runRegistry.listRuns(status, offset, limit);
    }

    public List<RunInfo> listRuns(String status, String scriptId, int offset, int limit) {
        return runRegistry.listRuns(status, scriptId, offset, limit);
    }

    /** Filtered listing; see {@link #countRuns(String, Boolean, String)} for filter semantics. */
    public List<RunInfo> listRuns(String status, Boolean immediate, String search, int offset, int limit) {
        return runRegistry.listRuns(status, null, immediate, search, offset, limit);
    }

    /** Filtered listing with optional comma-separated run origins ({@code api,ui,debug}). */
    public List<RunInfo> listRuns(String status, Boolean immediate, String search, String origin,
                                  int offset, int limit) {
        return runRegistry.listRuns(status, null, immediate, search, origin, offset, limit);
    }

    public RunInfo getRun(String runId) {
        return runRegistry.getRun(runId);
    }

    /**
     * The run for a detail view: as {@link #getRun}, plus the input properties of an archived run,
     * read from its file (archiving keeps them on disk only). Not for polling or listings.
     *
     * @throws RunStore.RunFileUnreadableException when that file cannot be read; {@link #getRun}
     *         still answers, without the input
     */
    public RunInfo getRunDetail(String runId) {
        return runRegistry.getRunWithInput(runId);
    }

    public List<RunThreadInfo> listThreads(String runId) {
        return runRegistry.listThreads(runId);
    }

    public List<TaskInfo> listTasksForRun(String runId) {
        return listTasks(runId, null, 0, -1);
    }

    public List<TaskInfo> listAllTasks() {
        return listTasks(null, null, 0, -1);
    }

    public List<TaskInfo> listTasks(String runId, String status, int offset, int limit) {
        return toInfoList(managedTaskEngine.queryTasks(runId, status, offset, limit));
    }

    /** Task status strings per run, straight from the in-memory task index (no disk, no task
     *  materialization) — for list rows that only need counts/killed/lost tallies. */
    public java.util.Map<String, List<String>> getTaskStatusesByRun(java.util.Collection<String> runIds) {
        return managedTaskEngine.taskStatusesByRun(runIds);
    }

    public TaskInfo getTask(String taskId) {
        Task task = managedTaskEngine.getTask(taskId);
        if (task == null) return null;
        return toInfo(task);
    }

    public TaskObservation observeTask(String taskId) {
        return managedTaskEngine.observe(taskId);
    }

    public String getTaskStdout(String taskId) {
        return managedTaskEngine.getStdout(taskId);
    }

    public String getTaskStderr(String taskId) {
        return managedTaskEngine.getStderr(taskId);
    }

    /** Bounded tail read; preferred for admin UI / API to avoid OOM on huge outputs. */
    public String getTaskStdoutTail(String taskId, int maxBytes) {
        return managedTaskEngine.getStdoutTail(taskId, maxBytes);
    }

    public String getTaskStderrTail(String taskId, int maxBytes) {
        return managedTaskEngine.getStderrTail(taskId, maxBytes);
    }

    public boolean killTask(String taskId) {
        return managedTaskEngine.killTask(taskId);
    }

    public int killRunTasks(String runId) {
        return managedTaskEngine.killRun(runId);
    }

    /**
     * Cancel a run in any non-terminal state. PENDING/QUEUED runs are cancelled immediately;
     * a RUNNING run is aborted cooperatively (this returns as soon as the abort is requested —
     * the terminal CANCELLED transition happens when the engine unwinds, so callers poll).
     * The run's SHELL tasks are killed on a background thread (a kill blocks seconds per task).
     *
     * <p>Implemented as a state-re-judging loop: every arm can lose a race with the run moving
     * to its next state (pending→queued promotion, executor pickup, engine-handle registration),
     * so a failed arm re-reads the status and retries instead of giving up.
     *
     * <p>A status that cannot be saved does not undo a cancel: the run is cancelled in memory,
     * everything that ends it (its place under the script's limit, the webhook) happens here all
     * the same, and the registry saves the status once the disk takes it.
     *
     * @return true if a cancel was applied or requested; false if the run is unknown or already terminal.
     */
    public boolean cancelRun(String runId, String reason) {
        return cancel(runId, ANY_ATTEMPT, reason);
    }

    /**
     * As {@link #cancelRun}, asked of one execution of the run: {@code attempt} is the
     * {@link RunInfo#attempt} the caller means. A debug session's Stop is for the attempt that
     * session runs. Once the run has been reset for another one — a Restart does that, under the
     * same run id — the attempt it was asked of is over, and nothing of the new one is touched.
     *
     * @return as {@link #cancelRun}. For an attempt that was over before the request: false. For
     *         one that ended while the request was on its way: whether it ended on the request.
     */
    public boolean cancelRunAttempt(String runId, long attempt, String reason) {
        return cancel(runId, attempt, reason);
    }

    /** What a request to stop one thread of a run found (spec v0.39.0). */
    public enum ThreadStopOutcome { REQUESTED, RUN_NOT_FOUND, RUN_NOT_RUNNING, THREAD_NOT_FOUND, MAIN_THREAD, THREAD_ENDED }

    /**
     * Stop ({@code kill} false) or kill one {@code multi} worker of a running run, as the script's
     * STOP_THREAD/KILL_THREAD would (spec v0.39.0): a worker waiting for its turn never starts, and
     * a running one ends at its next stop point — after its {@code onstop} block unless killed.
     * The run goes on. The main thread is no worker; the run is cancelled instead.
     */
    public ThreadStopOutcome stopThread(String runId, int threadId, boolean kill) {
        RunInfo run = runRegistry.getRawRun(runId);
        if (run == null) {
            return ThreadStopOutcome.RUN_NOT_FOUND;
        }
        long attempt;
        synchronized (run) {
            if (run.status != RunStatus.RUNNING) {
                return ThreadStopOutcome.RUN_NOT_RUNNING;
            }
            attempt = run.attempt;
        }
        boolean known = false;
        for (RunThreadInfo thread : runRegistry.listThreads(runId)) {
            if (thread.threadId == threadId) {
                known = true;
                break;
            }
        }
        if (!known) {
            return ThreadStopOutcome.THREAD_NOT_FOUND;
        }
        if (threadId == 0) {
            return ThreadStopOutcome.MAIN_THREAD;
        }
        ScriptExecutor.ThreadControl control = threadControls.get(attemptKey(runId, attempt));
        if (control == null) {
            return ThreadStopOutcome.RUN_NOT_RUNNING;
        }
        if (!control.stopThread(threadId, kill)) {
            return ThreadStopOutcome.THREAD_ENDED;
        }
        TeeBoxLog.info("RunManager", (kill ? "Kill" : "Stop") + " requested for thread " + threadId + " of run " + runId);
        return ThreadStopOutcome.REQUESTED;
    }

    /** For {@link #cancel}: whichever attempt the run is at when the request first looks at it. */
    private static final long ANY_ATTEMPT = -1L;

    private boolean cancel(String runId, long asked, String reason) {
        final RunInfo run = runRegistry.getRawRun(runId);
        if (run == null) {
            return false;
        }
        String cancelReason = reason != null ? reason : "Cancelled";
        // Latch FIRST: executeRun re-checks this map when it registers the abort handle and again
        // when the engine returns, so a cancel that races either point still lands.
        //
        // The latch and the first look at the run are one step under the run's monitor, where
        // every status change happens. A run that is terminal here had finished before this
        // request, and no latch is left behind for it. A run that is not can only end after the
        // reason is in place — so when it is then found CANCELLED, the request was carried out,
        // whoever did the carrying. (The latch used to be set before the first look: a worker
        // that picked the run up in between ended it on this very reason, and the request was
        // answered "already finished".)
        //
        // The same step settles which execution of the run the request is for, and all that
        // follows goes by it: the latch and the abort handle are that attempt's, and every later
        // look makes sure the run is still at it. (Everything used to go by the run id alone. A
        // debug run keeps its id across a Restart, so a Stop that came back to the run after one
        // found the next attempt there and aborted it.)
        final long attempt;
        final CancelLatch latch;
        synchronized (run) {
            if (asked != ANY_ATTEMPT && run.attempt != asked) {
                return false;   // the attempt this was asked of is over
            }
            if (run.status != RunStatus.PENDING && run.status != RunStatus.QUEUED
                    && run.status != RunStatus.RUNNING) {
                return false;
            }
            attempt = run.attempt;
            CancelLatch mine = new CancelLatch(cancelReason);
            CancelLatch earlier = cancelLatches.putIfAbsent(attemptKey(runId, attempt), mine);
            latch = earlier != null ? earlier : mine;
        }
        final String key = attemptKey(runId, attempt);
        afterCancelLatched(runId);
        long deadline = System.currentTimeMillis() + 5000L;
        while (true) {
            RunStatus status;
            boolean replaced;
            synchronized (run) {
                status = run.status;
                replaced = run.attempt != attempt;
            }
            if (replaced) {
                // The run has been reset for its next attempt, so the one this request was
                // latched for has ended, and what the run shows now is not about it. Nothing of
                // the new attempt is this request's to touch. Whether the request was carried out
                // is what the worker left on the latch when it ended the attempt.
                cancelLatches.remove(key, latch);
                return latch.carriedOut;
            }
            if (status == RunStatus.PENDING) {
                if (cancelPendingRun(run, cancelReason)) {
                    cancelLatches.remove(key);
                    releaseSuccessor(run);
                    if (webhookDispatcher != null) {
                        webhookDispatcher.onRunTerminal(run);
                    }
                    TeeBoxLog.info("RunManager", "Cancelled pending run " + runId);
                    return true;
                }
                // promoted to QUEUED concurrently — re-judge
            } else if (status == RunStatus.QUEUED) {
                Future<?> future = activeRuns.get(runId);
                // Whether the run is still queued is decided under its monitor, against the
                // worker's own claim (markStarted): exactly one of the two wins. Future.cancel
                // cannot decide it — it also answers true for a task a worker has already
                // started, and that run then executed to its end with the cancel latch gone.
                // (Only a run of the run pool has a future here. A debug run, the one kind that
                // is executed again under its id, never does: this arm cannot meet a later attempt.)
                if (future != null && runRegistry.markCancelledIfQueued(run, cancelReason)) {
                    // Not started: the executor drops it. Started in this instant: executeRun
                    // finds the run CANCELLED and returns without running or cleaning up.
                    future.cancel(false);
                    cancelLatches.remove(key);
                    activeRuns.remove(runId);
                    // The run took a per-script slot at submit and executeRun will not release it.
                    dequeueNextRun(run.scriptId);
                    releaseSuccessor(run);
                    if (webhookDispatcher != null) {
                        webhookDispatcher.onRunTerminal(run);
                    }
                    TeeBoxLog.info("RunManager", "Cancelled queued run " + runId);
                    return true;
                }
                // future not yet published, or a worker has just started the run — re-judge
            } else if (status == RunStatus.RUNNING) {
                Runnable handle = abortHandles.get(key);
                if (handle != null) {
                    handle.run();
                }
                // handle == null ⇒ executeRun hasn't registered it yet; the cancel latch makes
                // onCancelHandle self-abort the moment it does. Either way the run unwinds.
                killRunTasksInBackground(run, attempt);   // unblocks SHELL waits + kills children
                TeeBoxLog.info("RunManager", "Cancel requested for running run " + runId);
                return true;
            } else {
                // The run ended after the reason was latched. CANCELLED: a worker took it between
                // two looks and executeRun applied the latch, so the request was carried out.
                // Anything else: the run finished first (a completion wins over a late cancel),
                // and there was nothing left to cancel. Either way the latch must not outlive
                // this run.
                cancelLatches.remove(key);
                return status == RunStatus.CANCELLED;
            }
            if (System.currentTimeMillis() >= deadline) {
                // States normally settle in milliseconds; if we are still losing races after 5s,
                // fall back on the latch (the run WILL be cancelled at handle registration or at
                // completion) and report the request as accepted.
                TeeBoxLog.warn("RunManager", "cancelRun(" + runId + ") still racing after 5s — relying on the cancel latch");
                return true;
            }
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return true;   // latch is set; the run will still be cancelled
            }
        }
    }

    /**
     * Called by {@link #cancelRun} once the reason is latched, before it looks at the run again.
     * From here on a worker can carry the cancel out by itself. Nothing happens here; a test
     * overrides it to hold the caller in this window.
     */
    void afterCancelLatched(String runId) {
    }

    /** Cancel a run parked behind its predecessor or the script limit. */
    private boolean cancelPendingRun(RunInfo run, String reason) {
        synchronized (lifecycleLock) {
            if (isWaitingForPrevious(run)) {
                synchronized (run) {
                    if (run.status != RunStatus.PENDING) return false;
                    runRegistry.markCancelled(run, reason);
                    return true;
                }
            }
        }
        if (run.scriptId == null) return false;
        java.util.concurrent.atomic.AtomicInteger count = getScriptActiveCount(run.scriptId);
        synchronized (count) {   // same lock discipline as submit/dequeueNextRun
            java.util.concurrent.ConcurrentLinkedQueue<PendingRun> queue = scriptPendingQueue.get(run.scriptId);
            if (queue == null) {
                return false;
            }
            java.util.Iterator<PendingRun> it = queue.iterator();
            while (it.hasNext()) {
                if (run.runId.equals(it.next().run.runId)) {
                    it.remove();
                    runRegistry.markCancelled(run, reason);
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Kill the SHELL tasks of one execution of a run off the caller's thread — a kill holds
     * per-task locks through bounded waits (seconds per task, serial), which must not stall cancel
     * endpoints.
     *
     * <p>Tasks go by the run id, which a debug run's attempts share, and this thread runs when it
     * gets to. So the tasks are listed under the run's monitor, while the run is still at
     * {@code attempt}: the reset for the next attempt takes the same monitor, and only after it
     * can that attempt start a task. Whatever is in the list is this attempt's. For a run that has
     * moved on nothing is killed: this attempt's tasks were cleared before the run was reset
     * ({@link #prepareDebugRun}).
     */
    private void killRunTasksInBackground(final RunInfo run, final long attempt) {
        final String runId = run.runId;
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    int killed = killTasksOfAttempt(run, attempt);
                    if (killed > 0) {
                        TeeBoxLog.info("RunManager", "Cancel killed " + killed + " task(s) for run " + runId);
                    }
                } catch (Exception e) {
                    TeeBoxLog.warn("RunManager", "Cancel task-kill failed for run " + runId, e);
                }
            }
        }, "run-cancel-kill");
        thread.setDaemon(true);
        thread.start();
    }

    /** What {@link #killRunTasksInBackground} does on its thread; the number of tasks killed. */
    private int killTasksOfAttempt(RunInfo run, long attempt) {
        List<String> taskIds;
        synchronized (run) {
            if (run.attempt != attempt) {
                return 0;
            }
            taskIds = managedTaskEngine.taskIdsOfRun(run.runId);
        }
        int killed = 0;
        for (String taskId : taskIds) {
            if (managedTaskEngine.killTask(taskId)) {
                killed++;
            }
        }
        return killed;
    }

    /**
     * {@link #killTasksOfAttempt} by run id, for a test: the kill of an attempt's tasks as it
     * runs when its thread gets to it only after the run has gone on to another attempt.
     */
    int killTasksOfAttempt(String runId, long attempt) {
        RunInfo run = runRegistry.getRawRun(runId);
        return run != null ? killTasksOfAttempt(run, attempt) : 0;
    }

    /** Schedule the wall-clock execution timeout (per-run value, else the server default; 0 = off).
     *  Called at RUNNING transition — queue wait deliberately does not count. */
    private void scheduleRunTimeout(final RunInfo run) {
        final long timeoutMs = run.timeoutMs > 0 ? run.timeoutMs : defaultRunTimeoutMs;
        if (timeoutMs <= 0) {
            return;
        }
        java.util.concurrent.ScheduledFuture<?> future = timeoutScheduler.schedule(new Runnable() {
            @Override
            public void run() {
                try {
                    if (cancelRun(run.runId, "Cancelled: run exceeded timeout (" + timeoutMs + " ms)")) {
                        TeeBoxLog.warn("RunManager", "Run " + run.runId + " exceeded timeout (" + timeoutMs + " ms) — cancelling");
                    }
                } catch (Exception e) {
                    TeeBoxLog.warn("RunManager", "Run timeout cancel failed for " + run.runId, e);
                }
            }
        }, timeoutMs, TimeUnit.MILLISECONDS);
        timeoutTasks.put(run.runId, future);
    }

    public int getQueuedCount() {
        return runExecutor.getQueue().size() + immediateExecutor.getQueue().size() + getPendingScriptRunsCount();
    }

    public int getActiveCount() {
        return runExecutor.getActiveCount() + immediateExecutor.getActiveCount();
    }

    public SystemInfo getSystemInfo() {
        if (systemInfoCollector == null) {
            return null;
        }
        return systemInfoCollector.collect();
    }

    public boolean isDraining() {
        return draining;
    }

    public long getDrainStartedAt() {
        return drainStartedAt;
    }

    public int getPendingScriptRunsCount() {
        int total = 0;
        synchronized (lifecycleLock) {
            for (PendingRun pending : waitingForPrevious.values()) {
                if (pending.run.status == RunStatus.PENDING) total++;
            }
        }
        for (java.util.concurrent.ConcurrentLinkedQueue<PendingRun> q : scriptPendingQueue.values()) {
            total += q.size();
        }
        return total;
    }

    /** JVM exit hook used by the drain path. Injectable so a test can drain without killing its own JVM. */
    public interface ExitHandler {
        void exit(int status);
    }

    private volatile ExitHandler exitHandler = new ExitHandler() {
        @Override
        public void exit(int status) {
            System.exit(status);
        }
    };

    /**
     * Replace the JVM exit call the drain thread makes (production: {@code System.exit}). A test that
     * exercises {@link #startDraining} MUST inject a no-op here — a real {@code System.exit(0)} kills
     * the test fork mid-suite, and Gradle treats the clean exit as success, silently skipping every
     * test scheduled after it (this truncated the suite for a long time before it was caught).
     */
    public void setExitHandler(ExitHandler handler) {
        if (handler != null) {
            this.exitHandler = handler;
        }
    }

    /**
     * Initiate graceful shutdown: reject new runs, wait for all in-flight to complete,
     * then exit the JVM. Returns immediately; drain happens on a background thread.
     *
     * @param maxWaitMs timeout after which shutdown is forced even if runs are still pending
     */
    public void startDraining(final long maxWaitMs) {
        // Flag check-and-set under the SAME lifecycle lock submit() re-checks under (this method
        // used to synchronize on `this` — a different monitor, so a submit holding lifecycleLock
        // could see draining=false while the drain thread, seeing nothing enqueued yet, declared
        // the drain complete and exited). Linearized: a submit that got the lock first finishes
        // its enqueue before the flag flips (the drain poll then counts it); a drain that got
        // the lock first is seen by submit's authoritative re-check, which rejects.
        synchronized (lifecycleLock) {
            if (draining) return;
            draining = true;
            drainStartedAt = System.currentTimeMillis();
        }
        TeeBoxLog.info("RunManager", "Draining started — new runs will be rejected");

        Thread drainThread = new Thread(new Runnable() {
            @Override
            public void run() {
                long deadline = System.currentTimeMillis() + maxWaitMs;
                while (System.currentTimeMillis() < deadline) {
                    boolean drained;
                    synchronized (lifecycleLock) {
                        // A replacement can move from PENDING into an executor during a drain.
                        // Observe both sides of that handoff together.
                        drained = getQueuedCount() == 0 && activeRuns.isEmpty() && getActiveCount() == 0;
                    }
                    if (drained) {
                        TeeBoxLog.info("RunManager", "Drain complete — shutting down");
                        exitHandler.exit(0);
                        return;
                    }
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                TeeBoxLog.warn("RunManager", "Drain timeout exceeded — forcing shutdown");
                exitHandler.exit(0);
            }
        }, "teebox-drain");
        drainThread.setDaemon(false);
        drainThread.start();
    }

    public HealthStatus getHealthStatus() {
        HealthStatus health = new HealthStatus();
        health.healthy = true;
        health.uptimeMs = System.currentTimeMillis() - startTimeMs;
        health.activeRuns = runExecutor.getActiveCount() + immediateExecutor.getActiveCount();
        health.queuedRuns = runExecutor.getQueue().size() + immediateExecutor.getQueue().size() + getPendingScriptRunsCount();
        health.maxConcurrentRuns = runExecutor.getMaximumPoolSize();
        health.completedRuns = runExecutor.getCompletedTaskCount();

        if (systemInfoCollector != null) {
            try {
                File dataDirFile = this.dataDir;
                health.diskFreeMb = dataDirFile.getUsableSpace() / (1024L * 1024L);
                if (health.diskFreeMb < 100) {
                    health.healthy = false;
                    health.reason = "Disk space low: " + health.diskFreeMb + " MB free";
                }
            } catch (Exception e) {
                // ignore disk check failure
            }
        }
        return health;
    }

    public void shutdown() {
        // Flag flip + executor close under the lifecycle lock: submit()'s final enqueue re-checks
        // the flag under the same lock, so no run parks or submits after this block.
        synchronized (lifecycleLock) {
            shutdownRequested = true;
            // Order matters: let in-flight runs finish BEFORE tearing anything down. The task engine
            // shutdown clears the shared runner's task map, so a still-running SHELL() would die with
            // "Unknown task"; and clearing watchers early loses the runs' final output captures. The
            // flush/maintenance and timeout schedulers stay alive while we wait (periodic capture scans
            // and run timeouts keep working during the drain).
            runExecutor.shutdown();
            immediateExecutor.shutdown();
        }
        awaitExecutorTermination(runExecutor, 30);
        awaitExecutorTermination(immediateExecutor, 30);
        // Runs are terminal (or force-interrupted): their completion flushes have run. Now stop the
        // background machinery and tear down the engine last.
        maintenanceScheduler.shutdownNow();
        timeoutScheduler.shutdownNow();
        if (webhookDispatcher != null) {
            webhookDispatcher.shutdown();
        }
        outputWatchers.clear();
        runRegistry.flushDirty();
        managedTaskEngine.shutdown();
    }

    private void awaitExecutorTermination(ThreadPoolExecutor executor, long seconds) {
        try {
            if (!executor.awaitTermination(seconds, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                // Wait for the interrupted runs to actually unwind: the callers tear down the
                // watchers and the shared task engine next, and an unwinding run still uses both.
                if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                    // A run is ignoring the interrupt (e.g. spinning in native/blocking code the
                    // engine cannot preempt). The teardown proceeds — an embedded stop() cannot
                    // wait forever — so the "all completion flushes ran" assumption is void for
                    // these runs: their captures may be partial and their SHELL tasks die with
                    // "Unknown task" once the engine closes. Standalone exit is unaffected (the
                    // JVM ends the threads); embedded callers see this error with the run IDs.
                    TeeBoxLog.error("RunManager", "Executor did not terminate after interrupt; "
                            + "proceeding with teardown. Still-active runs: " + activeRuns.keySet());
                }
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private void startMaintenanceScheduler() {
        maintenanceScheduler.scheduleAtFixedRate(new Runnable() {
            @Override
            public void run() {
                try {
                    runRegistry.flushDirty();
                    scanOutputWatchers();
                } catch (Exception e) {
                    TeeBoxLog.warn("RunManager", "Flush failed", e);
                }
            }
        }, FLUSH_INTERVAL_MS, FLUSH_INTERVAL_MS, TimeUnit.MILLISECONDS);

        maintenanceScheduler.scheduleAtFixedRate(new Runnable() {
            @Override
            public void run() {
                try {
                    maintainRuns();
                    maintainTasks();
                    maintainScripts();
                    for (Runnable task : extraMaintenanceTasks) {
                        try {
                            task.run();
                        } catch (Exception e) {
                            TeeBoxLog.warn("RunManager", "Extra maintenance task failed", e);
                        }
                    }
                } catch (Exception e) {
                    TeeBoxLog.warn("RunManager", "Maintenance failed", e);
                }
            }
        }, maintenanceIntervalMs, maintenanceIntervalMs, TimeUnit.MILLISECONDS);
    }

    // --- debug re-run support (engine 0.29.0 debug hooks + worker frames/step returns; sessions
    //     owned by DebugSessionManager) ---

    /** Debug-session wiring for a debug re-run — implemented by DebugSessionManager. */
    public interface DebugAttach {
        /** The debug handler to arm on the run (runs ON the paused engine fiber at each break). */
        com.flatide.propertee2.interp.DebugHandler handler();
        /** Receives the engine's live breakpoint set before the run starts (seed + keep). */
        void onDebugReady(java.util.Set<Integer> liveBreakpoints);
        /** Receives each imported module's immutable launch source for source-aware frames. */
        default void onModuleSourceResolved(String sourceId, String source) { }
        /** Cancel was requested: wake a session paused at a break (an engine abort alone cannot —
         *  the fiber is blocked in the handler, not at a cooperative checkpoint). */
        void onCancelWake();
    }

    /** A prepared debug re-run: the registered/reset RunInfo plus the resolved script to execute. */
    public static class DebugTarget {
        public final RunInfo run;
        public final File scriptFile;
        /** Immutable content used by both the debug editor and the engine for this attempt. */
        public final String sourceCode;
        /** Which execution of {@code run} this is ({@link RunInfo#attempt}): what a cancel of
         *  this attempt, and of no later one under the same run id, is asked of. */
        public final long attempt;
        DebugTarget(RunInfo run, File scriptFile, String sourceCode) {
            this.run = run;
            this.scriptFile = scriptFile;
            this.sourceCode = sourceCode;
            this.attempt = attemptOf(run);
        }
    }

    /**
     * Build and register a debug re-run of a terminal run: the same script <b>version</b>, the
     * source run's input properties, and its iteration settings. One canonical debug runId is
     * reused for every execution of the same source Run; each execution completely resets its
     * prior lifecycle/output/result/task state. A first open executes the version's <b>current
     * stored content</b> — deliberately (user decision): editing the version after the failure and
     * re-debugging the fix is a supported workflow. Restart may instead supply the debug editor's
     * current source without saving it back to the version.
     *
     * <p>Deliberately exempt from the run timeout (a debug session pauses for as long as the
     * operator thinks; DebugSessionManager's idle timeout owns abandonment) and from per-script
     * concurrency (operator investigation must not queue behind production runs — the debug
     * executor's own small cap bounds it). The caller submits the returned target to the debug
     * executor.
     *
     * @throws IllegalArgumentException unknown run
     * @throws IllegalStateException    non-terminal or archived source (a debug re-run is offered
     *                                  only until a run is archived; its input is in its file by
     *                                  then, not in memory)
     */
    public DebugTarget prepareDebugRun(String sourceRunId, String requestedBy) {
        return prepareDebugRun(sourceRunId, requestedBy, null);
    }

    /** Prepare a retained debug Run, optionally from an unsaved debugger-editor snapshot. */
    public DebugTarget prepareDebugRun(String sourceRunId, String requestedBy,
                                       String sourceSnapshot) {
        if (draining || shutdownRequested) {
            throw new IllegalStateException("Server is shutting down; new runs are rejected");
        }
        RunInfo source = runRegistry.getRawRun(sourceRunId);
        if (source == null) {
            throw new IllegalArgumentException("Run not found: " + sourceRunId);
        }
        Map<String, Object> sourceProperties;
        int sourceMaxIterations;
        String sourceIterationLimitBehavior;
        synchronized (source) {
            if (source.status == RunStatus.QUEUED || source.status == RunStatus.PENDING
                    || source.status == RunStatus.RUNNING) {
                throw new IllegalStateException("Run " + sourceRunId + " is still " + source.status
                    + " — debug re-run needs a finished run");
            }
            if (source.archived) {
                throw new IllegalStateException("Run " + sourceRunId + " is archived — a debug "
                    + "re-run is only available until a run is archived");
            }
            // Copy the replay inputs under the SAME monitor as the archive check: the maintenance
            // archiver moves the properties out of memory under this monitor (RunRegistry.
            // maintainRuns), so a check-then-copy without it could pass and still replay empty inputs.
            sourceProperties = sanitizeProperties(source.properties);
            sourceMaxIterations = source.maxIterations;
            sourceIterationLimitBehavior = source.iterationLimitBehavior;
        }
        // Keep the failed version context, not the active one. First open reads its current
        // content; Restart may provide an unsaved debugger-editor snapshot (see javadoc).
        ScriptRegistry.ResolvedScript resolved = scriptRegistry.resolve(source.scriptId, source.version);
        // One launch snapshot: later edits cannot move the source/entry mapping underneath this
        // attempt; applying another edit requires Restart and therefore creates a new attempt.
        String sourceCode = sourceSnapshot != null ? sourceSnapshot
            : scriptRegistry.readVersionContent(resolved.scriptId, resolved.version);
        if (sourceCode == null) {
            sourceCode = "";
        }
        validateDebugSource(sourceCode);
        RunInfo previous = runRegistry.findDebugRun(sourceRunId);
        RunInfo run = new RunInfo();
        run.runId = previous != null ? previous.runId : null;   // a first debug run gets its id on registration
        run.scriptPath = resolved.displayPath;
        run.scriptId = resolved.scriptId;
        run.version = resolved.version;
        run.scriptAbsolutePath = resolved.file.getAbsolutePath();
        run.status = RunStatus.QUEUED;
        run.createdAt = System.currentTimeMillis();
        run.maxIterations = sourceMaxIterations;
        run.iterationLimitBehavior = sourceIterationLimitBehavior;
        run.timeoutMs = 0;
        run.properties = sourceProperties;
        run.submittedBy = requestedBy;
        run.origin = "debug";
        run.debug = true;
        run.debugOf = sourceRunId;
        if (previous != null) {
            synchronized (previous) {
                if (previous.status == RunStatus.QUEUED || previous.status == RunStatus.PENDING
                        || previous.status == RunStatus.RUNNING) {
                    throw new IllegalStateException("Debug run " + previous.runId + " is still "
                        + previous.status + " and cannot be re-used yet");
                }
            }
            // In this order:
            //  1. The record of the next attempt is written to the run's file. A re-run that
            //     cannot be saved is refused here, and nothing of the ended attempt has been
            //     touched: not its record, not its tasks.
            //  2. The ended attempt's tasks are killed and removed. A debug run may have spawned
            //     detached tasks that outlived the interpreter, and none of them may be left
            //     under the run id when it is executed again. If that fails the re-run is
            //     refused too, and the file is made to say again what the run still is.
            //  3. The run itself becomes the new attempt.
            // (The tasks used to be cleared first, and the record reset in memory before it was
            // saved: a save that failed left the ended attempt without its tasks and without its
            // result, as a QUEUED run nothing would execute.)
            runRegistry.saveDebugReset(previous, run);
            boolean cleared = false;
            try {
                managedTaskEngine.clearRunTasks(run.runId);
                cleared = true;
            } finally {
                if (!cleared) {
                    runRegistry.abandonDebugReset(previous);
                }
            }
            run = runRegistry.completeDebugReset(previous, run);
            TeeBoxLog.info("RunManager", "Reset debug run " + run.runId
                + " for source Run " + sourceRunId);
        } else {
            registerUnderNewId(run, false);
        }
        return new DebugTarget(run, resolved.file, sourceCode);
    }

    /** Parser backstop for source submitted by the debug console. Kept separate from the editor's
     * unknown-builtin lint because custom host functions may be valid at execution time. */
    void validateDebugSource(String sourceCode) {
        List<String> errors = scriptRegistry.validateContent(sourceCode != null ? sourceCode : "");
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException("Cannot debug invalid script: " + errors.get(0));
        }
    }

    /**
     * Prepare a debugger attempt directly from the script page's Version Source editor. The
     * currently edited source (possibly unsaved) and caller-supplied Debug Props/settings are
     * captured for the attempt, and there is deliberately no parent Run. A custom caller may omit
     * {@code sourceSnapshot} to load the selected saved version; Restart supplies the debug
     * console's current buffer.
     * The RunRegistry entry exists only while the session executes: it is neither persisted nor
     * returned by run list/count APIs.
     */
    public DebugTarget prepareScriptDebug(String scriptId, String version, String sourceSnapshot,
                                          Map<String, Object> properties, int maxIterations,
                                          boolean warnLoops, String requestedBy) {
        if (draining || shutdownRequested) {
            throw new IllegalStateException("Server is shutting down; new runs are rejected");
        }
        ScriptRegistry.ResolvedScript resolved = scriptRegistry.resolveEditorDebug(scriptId, version);
        String sourceCode = sourceSnapshot != null ? sourceSnapshot
            : scriptRegistry.readVersionContent(resolved.scriptId, resolved.version);
        if (sourceCode == null) {
            sourceCode = "";
        }
        validateDebugSource(sourceCode);
        RunInfo run = new RunInfo();
        run.scriptPath = resolved.displayPath;
        run.scriptId = resolved.scriptId;
        run.version = resolved.version;
        run.scriptAbsolutePath = resolved.file.getAbsolutePath();
        run.status = RunStatus.QUEUED;
        run.createdAt = System.currentTimeMillis();
        run.maxIterations = maxIterations > 0 ? maxIterations : 1000;
        run.iterationLimitBehavior = warnLoops ? "warn" : "error";
        run.timeoutMs = 0;
        run.properties = sanitizeProperties(properties);
        run.submittedBy = requestedBy;
        run.origin = "debug";
        run.debug = true;
        run.debugOf = null;
        registerUnderNewId(run, true);
        return new DebugTarget(run, resolved.file, sourceCode);
    }

    /** Remove every trace of a script-editor debug attempt after its Session copied the terminal
     *  output/result. Detached tasks are stopped as part of the same cleanup. */
    public void discardTransientDebugRun(String runId) {
        try {
            managedTaskEngine.clearRunTasks(runId);
        } finally {
            runRegistry.discardTransientDebug(runId);
        }
    }

    /** Terminalize a prepared-but-never-started debug run (its submit raced a shutdown): without
     *  this the registered run would sit QUEUED forever with nothing to ever execute it. */
    public void abandonDebugRun(RunInfo run, String reason) {
        runRegistry.markCancelled(run, reason);
    }

    /**
     * Execute a prepared debug run with the session's debug wiring attached — the same path as a
     * normal run (SHELL task runner, output/thread callbacks, terminal marking) minus the debug
     * exemptions. Blocks until the run is terminal; call from the debug executor.
     */
    public void executeDebugRun(RunInfo run, File scriptFile, String sourceCode, DebugAttach debug) {
        executeRun(run, scriptFile, debug, sourceCode);
    }

    private void executeRun(final RunInfo run, File scriptFile) {
        executeRun(run, scriptFile, null, null);
    }

    private void executeRun(final RunInfo run, File scriptFile, final DebugAttach debugAttach,
                            String sourceSnapshot) {
        final List<OutputPublishRule> outputRules = getOutputRulesForScript(run.scriptId, run.version);
        // Which execution of the run this is. A run is reset for another attempt only once it has
        // ended, so the attempt cannot change before this worker has started it; and what is kept
        // per attempt — the abort handle, a cancel's latch — is this worker's under this key only.
        final long attempt = attemptOf(run);
        final String attemptKey = attemptKey(run.runId, attempt);
        // True when a cancel made the run terminal while it was still queued: cancelRun has done
        // everything that ends a queued run (slot, webhook, activeRuns), so nothing is left here.
        boolean cancelledWhileQueued = false;
        try {
            if (!runRegistry.markStarted(run)) {
                cancelledWhileQueued = true;
                return;
            }
            if (debugAttach == null) {
                scheduleRunTimeout(run);
            }
            // Wrap task engine to auto-register watchers on task creation
            final ManagedTaskEngine engine = managedTaskEngine;
            com.flatide.propertee2.task.TaskRunner taskRunner = (outputRules != null && !outputRules.isEmpty())
                ? new OutputWatchingTaskRunner(engine, run.runId, outputRules, this)
                : (com.flatide.propertee2.task.TaskRunner) managedTaskEngine;
            ScriptExecutor.ExecutionResult result = scriptExecutor.execute(
                scriptFile,
                run.properties,
                run.maxIterations,
                run.iterationLimitBehavior,
                run.runId,
                run.scriptId,
                run.version,
                taskRunner,
                new ScriptExecutor.Callbacks() {
                    @Override
                    public void onStdout(String line) {
                        runRegistry.appendLog(run, true, line);
                    }

                    @Override
                    public void onStderr(String line) {
                        runRegistry.appendLog(run, false, line);
                    }

                    @Override
                    public void onThreadCreated(ThreadContext thread) {
                        runRegistry.upsertThread(run, createThreadSnapshot(thread));
                    }

                    @Override
                    public void onThreadUpdated(ThreadContext thread) {
                        runRegistry.upsertThread(run, createThreadSnapshot(thread));
                    }

                    @Override
                    public void onThreadCompleted(ThreadContext thread) {
                        runRegistry.upsertThread(run, createThreadSnapshot(thread));
                    }

                    @Override
                    public void onThreadError(ThreadContext thread) {
                        runRegistry.upsertThread(run, createThreadSnapshot(thread));
                    }

                    @Override
                    public void onModuleResolved(ResolvedModuleInfo module) {
                        synchronized (run) {
                            if (run.imports == null) {
                                run.imports = new ArrayList<ResolvedModuleInfo>();
                            }
                            run.imports.add(module.copy());
                        }
                        runRegistry.markDirty(run);
                    }

                    @Override
                    public void onModuleSourceResolved(String sourceId, String source) {
                        if (debugAttach != null) {
                            debugAttach.onModuleSourceResolved(sourceId, source);
                        }
                    }

                    @Override
                    public void onDebugReady(java.util.Set<Integer> liveBreakpoints) {
                        if (debugAttach != null) {
                            debugAttach.onDebugReady(liveBreakpoints);
                        }
                    }

                    @Override
                    public void onThreadControl(ScriptExecutor.ThreadControl control) {
                        threadControls.put(attemptKey, control);
                    }

                    @Override
                    public void onCancelHandle(final Runnable cancelHandle) {
                        Runnable handle = cancelHandle;
                        if (debugAttach != null) {
                            // Composite: latch the engine abort AND wake the session — a run
                            // paused at a break sits in the handler, not at a checkpoint, so
                            // only the session wake (a QUIT command) can unwind it.
                            handle = new Runnable() {
                                @Override
                                public void run() {
                                    cancelHandle.run();
                                    debugAttach.onCancelWake();
                                }
                            };
                        }
                        abortHandles.put(attemptKey, handle);
                        // A cancel that arrived before the engine existed latched a reason;
                        // apply it now that there is something to abort.
                        if (cancelLatches.containsKey(attemptKey)) {
                            handle.run();
                        }
                    }
                },
                debugAttach != null ? debugAttach.handler() : null,
                sourceSnapshot
            );
            // Flush watchers for this run before marking complete
            flushWatchersForRun(run.runId);
            runRegistry.flushDirty();
            if (result.cancelled || (!result.success && !result.scriptFailure && cancelLatches.containsKey(attemptKey))) {
                // Cancelled — the engine unwound with ProperTeeAborted, or a failure outside the
                // script raced the cancel. The engine settles a script failure itself, when the
                // error happens (spec v0.37.0): a stop asked for before it makes the run stopped,
                // so a failure the stop caused (the task kill made SHELL error out) is not one. A
                // successful completion always wins over a late cancel.
                markCancelledOnLatch(run, attemptKey);
                // Final sweep: a SHELL statement that had already passed its abort checkpoint may
                // have spawned a process after cancelRun's kill — close the orphan window.
                killRunTasksInBackground(run, attempt);
            } else if (result.success) {
                runRegistry.markCompleted(run, result.hasExplicitReturn, result.resultData);
            } else {
                // A failed run keeps what its `onerror` handler returned (spec v0.37.0).
                runRegistry.markFailed(run, result.errorMessage, result.resultData);
                if (cancelLatches.containsKey(attemptKey)) {
                    // A stop asked for after the error ended the handler; the run stays failed,
                    // and its processes are killed as after a cancel.
                    killRunTasksInBackground(run, attempt);
                }
            }
        } catch (Throwable error) {
            flushWatchersForRun(run.runId);
            if (cancelLatches.containsKey(attemptKey)) {
                markCancelledOnLatch(run, attemptKey);
                killRunTasksInBackground(run, attempt);
            } else {
                TeeBoxLog.error("RunManager", "Run failed: " + run.runId, error);
                runRegistry.markFailed(run, error != null ? error.getMessage() : "Unknown error");
            }
        } finally {
            if (!cancelledWhileQueued) {
                finishRun(run, attemptKey);
            }
        }
    }

    /**
     * Ends the run as cancelled, on the reason latched for this attempt, and leaves on the latch
     * that it was carried out — for a request that finds the run reset for its next attempt by
     * the time it looks again (see {@link #cancel}). Without a latch the engine was stopped by
     * something other than a cancel request (a debug session torn down with its executor).
     */
    private void markCancelledOnLatch(RunInfo run, String attemptKey) {
        CancelLatch latch = cancelLatches.get(attemptKey);
        runRegistry.markCancelled(run, latch != null ? latch.reason : null);
        if (latch != null) {
            latch.carriedOut = true;
        }
    }

    /** What ends every run that executeRun started, however it ended. */
    private void finishRun(RunInfo run, String attemptKey) {
        java.util.concurrent.ScheduledFuture<?> timeout = timeoutTasks.remove(run.runId);
        if (timeout != null) {
            timeout.cancel(false);
        }
        abortHandles.remove(attemptKey);
        threadControls.remove(attemptKey);
        cancelLatches.remove(attemptKey);
        if (webhookDispatcher != null) {
            webhookDispatcher.onRunTerminal(run);
        }
        // Same lock as submitToExecutor's put: guarantees the put happened before this
        // remove, so a fast run can never re-insert its own completed Future.
        synchronized (run) {
            activeRuns.remove(run.runId);
        }
        // A debug run never took a per-script slot (prepareDebugRun bypasses the limit), so
        // releasing one here would over-admit: it would decrement a counter it never
        // incremented, or promote a pending run beyond the script's max.
        if (!run.debug) {
            dequeueNextRun(run.scriptId);
            releaseSuccessor(run);
        }
    }

    private void dequeueNextRun(String scriptId) {
        if (scriptId == null) return;
        java.util.concurrent.atomic.AtomicInteger count = scriptActiveCount.get(scriptId);
        // If no counter exists, this script had unlimited concurrency — nothing to decrement
        if (count == null) return;

        synchronized (count) {
            // No promotions while shutting down: the executors are closing, the submit would be
            // rejected, and the run would strand in a non-terminal QUEUED. Left PENDING, startup
            // recovery reports it honestly as SERVER_RESTARTED.
            if (shutdownRequested) {
                return;
            }
            java.util.concurrent.ConcurrentLinkedQueue<PendingRun> queue = scriptPendingQueue.get(scriptId);
            PendingRun next = queue != null ? queue.poll() : null;
            if (next != null) {
                // Slot transferred to pending run — count stays the same
                TeeBoxLog.info("RunManager", "Dequeuing run " + next.run.runId + " for " + scriptId);
                runRegistry.markQueued(next.run);
                try {
                    submitToExecutor(next.run, next.scriptFile, next.run.immediate ? immediateExecutor : runExecutor);
                } catch (java.util.concurrent.RejectedExecutionException e) {
                    // Raced the shutdown flag: revert so the run is not stuck QUEUED.
                    runRegistry.markPending(next.run);
                    queue.add(next);
                    TeeBoxLog.warn("RunManager", "Dequeue rejected during shutdown; run "
                            + next.run.runId + " stays PENDING");
                }
            } else {
                // No pending runs — release slot (never go below 0)
                int current = count.get();
                if (current > 0) count.decrementAndGet();
            }
        }
    }

    private RunThreadInfo createThreadSnapshot(ThreadContext thread) {
        RunThreadInfo info = new RunThreadInfo();
        info.threadId = thread.id;
        info.name = thread.name;
        info.state = thread.state != null ? thread.state.name() : null;
        info.parentId = thread.parentId;
        info.inThreadContext = thread.inThreadContext;
        info.sleepUntil = thread.sleepUntil;
        info.asyncPending = thread.asyncFuture != null;
        info.resultKeyName = thread.resultKeyName;
        info.updatedAt = System.currentTimeMillis();
        if (thread.progress != null) {
            info.progress = summarizeValue(thread.progress);     // PROGRESS(value), spec v0.45.0
        }
        if (thread.result != null) {
            info.resultSummary = summarizeValue(thread.result);
        }
        if (thread.error != null) {
            info.errorMessage = threadErrorMessage(thread.error);
        }
        return info;
    }

    /**
     * What a failed thread shows as its reason. A Java Error may carry no message
     * (StackOverflowError): its type is shown then, so a failed thread always says why.
     */
    static String threadErrorMessage(Throwable error) {
        String message = error.getMessage();
        return message != null ? message : error.getClass().getSimpleName();
    }

    private String summarizeValue(Object value) {
        try {
            String formatted = TypeChecker.formatValue(value);
            if (formatted != null && formatted.length() > 300) {
                return formatted.substring(0, 300) + "...";
            }
            return formatted;
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    private ScriptRegistry.ResolvedScript resolveRunTarget(RunRequest request) {
        String scriptId = trimToNull(request != null ? request.scriptId : null);
        if (scriptId == null) {
            throw new IllegalArgumentException("scriptId is required");
        }
        return scriptRegistry.resolve(scriptId, trimToNull(request.version));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> sanitizeProperties(Map<String, Object> props) {
        if (props == null) {
            return new LinkedHashMap<String, Object>();
        }
        requireNotTooDeep(props);
        return (Map<String, Object>) TypeChecker.deepCopy(props);
    }

    /** @throws IllegalArgumentException when the input nests deeper than a run's values may ({@link ValueDepth}) */
    static void requireNotTooDeep(Map<String, Object> props) {
        if (ValueDepth.exceeds(props)) {
            throw new IllegalArgumentException("props is " + ValueDepth.tooDeep());
        }
    }

    /**
     * Gives the run an id and registers it under that id. The id's random part makes a clash a
     * once-in-ages event, and the registry's refusal makes one harmless: the id is drawn again
     * instead of the new run replacing the one already there. (The id used to be the time plus 16
     * bits of the nanosecond clock, and two submits in one millisecond could share it.)
     */
    private void registerUnderNewId(RunInfo run, boolean transientDebug) {
        for (int attempt = 0; attempt < 8; attempt++) {
            run.runId = createRunId();
            boolean registered = transientDebug
                ? runRegistry.registerTransientDebug(run)
                : runRegistry.registerIfAbsent(run);
            if (registered) {
                return;
            }
        }
        throw new IllegalStateException("Could not allocate a unique run id");
    }

    private static String createRunId() {
        return UniqueIds.timestamped("run-", "yyyyMMdd-HHmmss-SSS", "-", 6);
    }

    private static String createHostInstanceId() {
        return UniqueIds.timestamped("teebox-", "yyyyMMdd-HHmmss-SSS", "-", 6);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() == 0 ? null : trimmed;
    }

    private void maintainRuns() {
        List<String> purgedRunIds = runRegistry.maintainRuns();
        for (String runId : purgedRunIds) {
            activeRuns.remove(runId);
        }
    }

    /**
     * Allowed roots for STREAM_FILE / stream-result responses: the system property
     * {@code propertee.teebox.streamRoots} (a {@code File.pathSeparator}-separated list), defaulting
     * to the data directory when unset. A streamable file must canonicalize within one of these.
     */
    private static List<File> resolveStreamRoots(File dataDir, String configValue) {
        // Prefer the TeeBoxConfig setting (system property -> teebox.properties), then fall back to a
        // bare system property (for hosts that build RunManager without a TeeBoxConfig), else dataDir.
        String raw = (configValue != null && configValue.trim().length() > 0)
            ? configValue : System.getProperty("propertee.teebox.streamRoots");
        List<File> roots = new ArrayList<File>();
        if (raw != null && raw.trim().length() > 0) {
            for (String part : raw.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
                String p = part.trim();
                if (p.length() > 0) roots.add(new File(p));
            }
        }
        if (roots.isEmpty()) {
            roots.add(dataDir);
        }
        return roots;
    }

    /**
     * If the run's result is a stream descriptor, re-validate it against the allowed roots and
     * return the file to stream; otherwise null. Used by the {@code /result-stream} endpoint.
     */
    public File resolveStreamFile(String runId) {
        RunInfo run = getRun(runId);
        if (run == null || !StreamResultSupport.isStreamDescriptor(run.resultData)) {
            return null;
        }
        return streamSupport.resolveForStreaming(run.resultData);
    }

    /** True if the run's result is a stream descriptor (vs an inline value). */
    public boolean isStreamResult(String runId) {
        RunInfo run = getRun(runId);
        return run != null && StreamResultSupport.isStreamDescriptor(run.resultData);
    }

    private List<TaskInfo> toInfoList(List<Task> tasks) {
        List<TaskInfo> result = new ArrayList<TaskInfo>();
        for (Task task : tasks) {
            result.add(toInfo(task));
        }
        return result;
    }

    private TaskInfo toInfo(Task task) {
        TaskObservation obs = managedTaskEngine.observe(task.taskId);
        TeeBoxTaskInfo info = new TeeBoxTaskInfo();
        info.taskId = task.taskId;
        info.runId = task.runId;
        info.threadId = task.threadId;
        info.threadName = task.threadName;
        info.command = task.command;
        info.pid = task.pid;
        info.pgid = task.pgid;
        info.status = obs != null ? obs.status : (task.status != null ? task.status.value() : null);
        info.alive = obs != null ? obs.alive : task.alive;
        info.archived = task.archived;
        info.elapsedMs = obs != null ? obs.elapsedMs : 0;
        info.lastStdoutAt = task.lastStdoutAt;
        info.lastStderrAt = task.lastStderrAt;
        info.lastOutputAgeMs = obs != null ? obs.lastOutputAgeMs : null;
        info.timeoutExceeded = obs != null && obs.timeoutExceeded;
        info.exitCode = task.exitCode;
        info.cwd = task.cwd;
        info.hostInstanceId = task.hostInstanceId;
        if (task instanceof RemoteShell remote) info.shellHost = remote.shellHost;
        info.healthHints = obs != null ? obs.healthHints : new ArrayList<String>();
        // Populate lifecycle fields
        TaskLifecycle lc = managedTaskEngine.getLifecycle(task.taskId);
        if (lc != null) {
            info.phase = lc.getPhase() != null ? lc.getPhase().name() : null;
            info.lossReason = lc.getLossReason() != null ? lc.getLossReason().name() : null;
        }
        return info;
    }

    private void maintainTasks() {
        managedTaskEngine.archiveExpiredTasks();
    }

    private void maintainScripts() {
        List<String> purged = scriptRetentionMs < 0 ? java.util.Collections.emptyList()
                : scriptRegistry.purgeExpiredScripts(scriptRetentionMs);
        for (String scriptId : purged) {
            TeeBoxLog.info("RunManager", "Purged soft-deleted script: " + scriptId);
            // Clean up concurrency tracking for purged scripts
            cleanupScriptTracking(scriptId);
        }
        // Also clean up tracking entries for scripts that are idle and unknown
        // (script was deleted but never had active runs, or all runs completed long ago)
        cleanupIdleScriptTracking();
    }

    /** Remove concurrency tracking entries for a specific script, if safe. */
    private void cleanupScriptTracking(String scriptId) {
        java.util.concurrent.atomic.AtomicInteger count = scriptActiveCount.get(scriptId);
        if (count != null) {
            synchronized (count) {
                java.util.concurrent.ConcurrentLinkedQueue<PendingRun> q = scriptPendingQueue.get(scriptId);
                boolean queueEmpty = q == null || q.isEmpty();
                if (count.get() == 0 && queueEmpty) {
                    scriptActiveCount.remove(scriptId);
                    scriptPendingQueue.remove(scriptId);
                }
            }
        }
    }

    /** Sweep tracking maps for entries that are idle and whose scripts no longer exist. */
    private void cleanupIdleScriptTracking() {
        for (java.util.Map.Entry<String, java.util.concurrent.atomic.AtomicInteger> entry : scriptActiveCount.entrySet()) {
            String scriptId = entry.getKey();
            java.util.concurrent.atomic.AtomicInteger count = entry.getValue();
            synchronized (count) {
                java.util.concurrent.ConcurrentLinkedQueue<PendingRun> q = scriptPendingQueue.get(scriptId);
                boolean queueEmpty = q == null || q.isEmpty();
                if (count.get() == 0 && queueEmpty) {
                    // Only remove if the script doesn't exist anymore — otherwise
                    // leaving the entry costs little and avoids recreation churn for active scripts
                    if (scriptRegistry.loadScript(scriptId) == null) {
                        scriptActiveCount.remove(scriptId);
                        scriptPendingQueue.remove(scriptId);
                    }
                }
            }
        }
    }

    // --- Output publish watcher ---

    public void registerOutputWatcher(String taskId, String runId, File taskDir, List<OutputPublishRule> rules) {
        if (rules == null || rules.isEmpty()) return;
        TaskOutputWatcher watcher = new TaskOutputWatcher(taskId, runId, taskDir, rules);
        outputWatchers.put(taskId, watcher);
        TeeBoxLog.info("OutputWatcher", "Registered watcher for task=" + taskId + " run=" + runId + " rules=" + rules.size());
    }

    /**
     * Immediately flush all watchers belonging to a run. Called when run completes — on BOTH the
     * normal and the error path, so it must never throw: a watcher failure here used to re-throw
     * from the catch block and leave the run permanently RUNNING (no terminal transition). Each
     * watcher is isolated and always removed (completion is its last chance regardless).
     */
    private void flushWatchersForRun(String runId) {
        List<String> toRemove = new ArrayList<String>();
        for (Map.Entry<String, TaskOutputWatcher> entry : outputWatchers.entrySet()) {
            TaskOutputWatcher watcher = entry.getValue();
            if (runId.equals(watcher.getRunId())) {
                try {
                    // scan + apply under the watcher monitor as ONE unit: with only the scans
                    // serialized, the periodic tick could read older content, lose the CPU, and
                    // apply it AFTER this final flush applied newer content — captures out of
                    // order and the "latest" value rolled back.
                    synchronized (watcher) {
                        Map<String, List<String>> finalMatches = watcher.finalScan();
                        applyWatcherMatches(watcher, finalMatches);
                    }
                } catch (RuntimeException e) {
                    TeeBoxLog.warn("OutputWatcher", "Final flush failed for task=" + entry.getKey()
                            + " run=" + runId + ": " + e.getMessage());
                }
                toRemove.add(entry.getKey());
            }
        }
        for (String taskId : toRemove) {
            outputWatchers.remove(taskId);
        }
    }

    private void scanOutputWatchers() {
        List<String> toRemove = new ArrayList<String>();
        for (Map.Entry<String, TaskOutputWatcher> entry : outputWatchers.entrySet()) {
            TaskOutputWatcher watcher = entry.getValue();
            try {
                // Same one-unit locking as flushWatchersForRun (see there for the ordering race).
                synchronized (watcher) {
                    Map<String, List<String>> matches = watcher.scan();
                    applyWatcherMatches(watcher, matches);
                }

                // Remove if all rules matched or task is no longer alive
                if (watcher.isAllMatched()) {
                    toRemove.add(entry.getKey());
                } else {
                    TaskObservation obs = managedTaskEngine.observe(entry.getKey());
                    if (obs == null || !obs.alive) {
                        // Task terminated — flush remainder and do final match
                        synchronized (watcher) {
                            Map<String, List<String>> finalMatches = watcher.finalScan();
                            applyWatcherMatches(watcher, finalMatches);
                        }
                        toRemove.add(entry.getKey());
                    }
                }
            } catch (RuntimeException e) {
                // One failing watcher must not kill the shared flush tick for every other run —
                // and retrying a deterministic failure every 2s is noise. Drop the watcher.
                TeeBoxLog.warn("OutputWatcher", "Scan failed for task=" + entry.getKey()
                        + " run=" + watcher.getRunId() + " (watcher removed): " + e.getMessage());
                toRemove.add(entry.getKey());
            }
        }
        for (String taskId : toRemove) {
            outputWatchers.remove(taskId);
        }
    }

    /**
     * Merge a scan's captures into the run's published map. Every key publishes the same
     * shape: {@code key} = latest value, {@code key.values} = capture list (bounded by the
     * rule's maxCaptures — the watcher stops capturing at the cap, so a default rule holds
     * exactly one value), {@code key.count} = total captures, {@code key.detectedAt} = last
     * capture time.
     */
    @SuppressWarnings("unchecked")
    private void applyWatcherMatches(TaskOutputWatcher watcher, Map<String, List<String>> matches) {
        if (matches.isEmpty()) return;
        RunInfo run = runRegistry.getRawRun(watcher.getRunId());
        if (run == null) return;
        synchronized (run) {
            if (run.published == null) {
                run.published = new LinkedHashMap<String, Object>();
            }
            long now = System.currentTimeMillis();
            for (Map.Entry<String, List<String>> match : matches.entrySet()) {
                String key = match.getKey();
                List<String> values = match.getValue();
                if (values.isEmpty()) continue;
                List<String> all = (List<String>) run.published.get(key + ".values");
                if (all == null) {
                    all = new ArrayList<String>();
                    run.published.put(key + ".values", all);
                }
                all.addAll(values);
                run.published.put(key, values.get(values.size() - 1));
                run.published.put(key + ".count", Long.valueOf(all.size()));
                run.published.put(key + ".detectedAt", now);
                TeeBoxLog.info("OutputWatcher", "Published " + key + " +" + values.size()
                        + " (total " + all.size() + ", latest=" + values.get(values.size() - 1)
                        + ") for run=" + run.runId);
            }
        }
        runRegistry.markDirty(run);
    }

    // --- Accessors for watcher integration ---

    public List<OutputPublishRule> getOutputRulesForScript(String scriptId, String version) {
        ScriptInfo script = scriptRegistry.loadScript(scriptId);
        if (script == null) return null;
        ScriptVersionInfo vi = null;
        String resolvedVersion = version != null ? version : script.activeVersion;
        if (resolvedVersion == null) return null;
        for (ScriptVersionInfo v : script.versions) {
            if (resolvedVersion.equals(v.version)) {
                vi = v;
                break;
            }
        }
        return vi != null ? vi.outputRules : null;
    }

    public File getTaskDir(String taskId) {
        return managedTaskEngine.getTaskDir(taskId);
    }

}
