package com.flatide.teebox;

import com.flatide.propertee2.core.ScriptParser;
import com.flatide.propertee2.interpreter.BuiltinFunctions;
import com.flatide.propertee2.interpreter.ProperTeeInterpreter;
import com.flatide.propertee2.parser.ProperTeeParser;
import com.flatide.propertee2.platform.PlatformProvider;
import com.flatide.propertee2.runtime.TypeChecker;
import com.flatide.propertee2.scheduler.Scheduler;
import com.flatide.propertee2.scheduler.SchedulerListener;
import com.flatide.propertee2.scheduler.ThreadContext;
import com.flatide.propertee2.task.TaskRunner;
import com.flatide.propertee2.value.TeeFormat;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ScriptExecutor {
    private final PlatformProvider platformProvider;
    private final StreamResultSupport streamSupport;
    private final ScriptRegistry scriptRegistry;

    public ScriptExecutor(PlatformProvider platformProvider) {
        this(platformProvider, null, null);
    }

    public ScriptExecutor(PlatformProvider platformProvider, StreamResultSupport streamSupport) {
        this(platformProvider, streamSupport, null);
    }

    public ScriptExecutor(PlatformProvider platformProvider, StreamResultSupport streamSupport,
                          ScriptRegistry scriptRegistry) {
        this.platformProvider = platformProvider;
        this.streamSupport = streamSupport;
        this.scriptRegistry = scriptRegistry;
    }

    /**
     * Every function name a TeeBox run can call: the engine set (interpreter dispatch + catalog)
     * plus the TeeBox host builtins registered in {@link #execute} — keep the registrations there
     * and the names here in step. Drives the editor's unknown-builtin lint (see ScriptLint), so
     * the lint and the runtime can never disagree about what exists.
     */
    public java.util.Set<String> knownFunctionNames() {
        BuiltinFunctions builtins = new BuiltinFunctions(null, null, null, null, platformProvider);
        java.util.Set<String> names = new java.util.TreeSet<String>(builtins.knownFunctionNames());
        names.add("SHELL_HOST");
        if (streamSupport != null) {
            names.add("STREAM_FILE");
            names.add("THUMBNAIL");
        }
        return names;
    }

    public ExecutionResult execute(File scriptFile,
                                   Map<String, Object> properties,
                                   int maxIterations,
                                   String iterationLimitBehavior,
                                   String runId,
                                   String scriptId,
                                   String version,
                                   TaskRunner taskRunner,
                                   final Callbacks callbacks) {
        return execute(scriptFile, properties, maxIterations, iterationLimitBehavior,
            runId, scriptId, version, taskRunner, callbacks, null);
    }

    /**
     * Debug variant (engine 0.29.0 hooks): with a non-null {@code debugHandler} the run becomes a
     * debug mode — {@code debug} statements, line breakpoints, and stepping pause the main or a
     * {@code multi} worker and hand a thread-identified {@code DebugFrame} to the handler ON the
     * paused engine fiber (the whole run is frozen while the handler blocks; monitor bodies stay
     * excluded). The handler receives the live breakpoint set via
     * {@link Callbacks#onDebugReady} before the run starts. {@code DebugFrame.quit()} ends the run
     * as {@link ExecutionResult#cancelled()} — an operator decision, never a script failure.
     */
    public ExecutionResult execute(File scriptFile,
                                   Map<String, Object> properties,
                                   int maxIterations,
                                   String iterationLimitBehavior,
                                   String runId,
                                   String scriptId,
                                   String version,
                                   TaskRunner taskRunner,
                                   final Callbacks callbacks,
                                   com.flatide.propertee2.interp.DebugHandler debugHandler) {
        return execute(scriptFile, properties, maxIterations, iterationLimitBehavior, runId,
            scriptId, version, taskRunner, callbacks, debugHandler, null);
    }

    /** As above, executing {@code sourceSnapshot} instead of re-reading {@code scriptFile} when
     *  non-null. Debug hosts use this so the displayed source, entry line, and executed AST remain
     *  one immutable launch snapshot even if an operator edits the same version concurrently. */
    public ExecutionResult execute(File scriptFile,
                                   Map<String, Object> properties,
                                   int maxIterations,
                                   String iterationLimitBehavior,
                                   String runId,
                                   String scriptId,
                                   String version,
                                   TaskRunner taskRunner,
                                   final Callbacks callbacks,
                                   com.flatide.propertee2.interp.DebugHandler debugHandler,
                                   String sourceSnapshot) {
        ProperTeeInterpreter visitor = null;
        try {
            String scriptText = sourceSnapshot != null ? sourceSnapshot : readFile(scriptFile);
            List<String> errors = new ArrayList<String>();
            ProperTeeParser.RootContext tree = ScriptParser.parse(scriptText,
                    scriptId + "@" + version, errors);
            if (tree == null) {
                return ExecutionResult.failed(joinErrors(errors));
            }

            BuiltinFunctions.PrintFunction stdout = new BuiltinFunctions.PrintFunction() {
                @Override
                public void print(Object[] args) {
                    if (callbacks != null) {
                        callbacks.onStdout(joinPrintArgs(args));
                    }
                }
            };
            BuiltinFunctions.PrintFunction stderr = new BuiltinFunctions.PrintFunction() {
                @Override
                public void print(Object[] args) {
                    if (callbacks != null) {
                        callbacks.onStderr(joinPrintArgs(args));
                    }
                }
            };

            // The runner is owned by RunManager and shared by every concurrent run. BuiltinFunctions
            // closes its runner when this interpreter finishes, so expose a non-closing per-run view;
            // otherwise one short script clears the task map used by every long-running SHELL().
            TaskRunner runTaskRunner = taskRunner != null ? new NonClosingTaskRunner(taskRunner) : null;
            BuiltinFunctions builtins = new BuiltinFunctions(stdout, stderr, runId, runTaskRunner, platformProvider);
            builtins.register("SHELL_HOST", ScriptExecutor::shellHost);
            if (streamSupport != null) {
                // Host builtin: STREAM_FILE(path, [contentType]) returns a small stream descriptor
                // (raw object, no Result wrapper) that TeeBox streams directly. Lets a script return a
                // large file without reading/parsing it into the engine heap. Throws on a path outside
                // the allowed stream roots or a missing file.
                final StreamResultSupport support = streamSupport;
                builtins.register("STREAM_FILE", new BuiltinFunctions.BuiltinFunction() {
                    @Override
                    public Object call(List<Object> args) {
                        if (args.isEmpty() || !(args.get(0) instanceof String)) {
                            throw new RuntimeException("STREAM_FILE() requires (path, [contentType])");
                        }
                        String contentType = (args.size() > 1 && args.get(1) instanceof String)
                            ? (String) args.get(1) : null;
                        return support.describe((String) args.get(0), contentType);
                    }
                });

                // Host builtin: THUMBNAIL(srcPath, destPath, maxWidth, [maxHeight]) — scales an image
                // (anything ImageIO reads: PNG/JPEG/...) to fit within the bounds preserving aspect ratio,
                // writes a PNG. Registered as BLOCKING so the read/scale/write runs OFF the cooperative
                // baton (real disk + CPU work). src + dest are restricted to the same allowed roots as
                // STREAM_FILE. Returns {path, width, height} (auto-wrapped in a Result) or Result.error.
                builtins.registerBlocking("THUMBNAIL", new BuiltinFunctions.BuiltinFunction() {
                    @Override
                    public Object call(List<Object> args) {
                        return Thumbnailer.create(args, support);
                    }
                });
            }
            visitor = new ProperTeeInterpreter(properties, stdout, stderr, maxIterations, iterationLimitBehavior, builtins);
            if (scriptRegistry != null) {
                final Callbacks importCallbacks = callbacks;
                visitor.setModuleResolver(new TeeBoxModuleResolver(scriptRegistry,
                        module -> { if (importCallbacks != null) importCallbacks.onModuleResolved(module); },
                        (sourceId, source) -> {
                            if (importCallbacks != null) {
                                importCallbacks.onModuleSourceResolved(sourceId, source);
                            }
                        }, scriptId + "@" + version, scriptText));
            }
            // Reserved `_SYS`: TeeBox system variables for the run, exposed as a global object so a
            // script can read its own run id (e.g. _SYS.runId, or ::_SYS.runId inside a function).
            // Injected as a global variable — NOT into properties — so `_PROPS` stays user-input only.
            Map<String, Object> sys = new java.util.LinkedHashMap<String, Object>();
            sys.put("runId", runId != null ? runId : "");
            sys.put("scriptId", scriptId != null ? scriptId : "");
            sys.put("version", version != null ? version : "");
            visitor.variables.put("_SYS", sys);
            if (debugHandler != null) {
                visitor.setDebugHandler(debugHandler);
                // Hand out the engine's LIVE breakpoint set (concurrent; mutations before or
                // mid-run take effect) before the cancel handle, so a cancel that fires at
                // registration finds the debug session fully wired.
                if (callbacks != null) {
                    callbacks.onDebugReady(visitor.debugBreakpoints());
                }
            }
            // Hand the host a cancel handle BEFORE the run starts. RunManager re-checks its cancel
            // latch right after storing the handle, so a cancel that raced this registration still
            // aborts the run (the engine-side abort is itself latched and thread-safe).
            if (callbacks != null) {
                final ProperTeeInterpreter running = visitor;
                callbacks.onCancelHandle(new Runnable() {
                    @Override
                    public void run() {
                        running.abort();
                    }
                });
                callbacks.onThreadControl(new ThreadControl() {
                    @Override
                    public boolean stopThread(int threadId, boolean kill) {
                        return running.stopThread(threadId, kill);
                    }
                });
            }
            Scheduler scheduler = new Scheduler(visitor, callbacks != null ? new CallbackSchedulerListener(callbacks) : null);
            ProperTeeInterpreter.RootStepper mainStepper = visitor.createRootStepper(tree);
            Object result = scheduler.run(mainStepper);
            // Resolve the run's result value. ProperTee has "no implicit null" — absence is {} (an empty
            // object), never null — so a script that neither returns nor sets a `result` variable yields
            // {} here, exactly like `return` / `return {}`. (An explicit `return null` is the same empty
            // object to a script, spec v0.41.0, but it stays written null in the result.)
            Object outputData;
            if (mainStepper.hasExplicitReturn() || visitor.variables.containsKey("result")) {
                Object value = mainStepper.hasExplicitReturn() ? result : visitor.variables.get("result");
                // A result nested deeper than a run's values may be fails the run (see ValueDepth),
                // before anything walks it.
                if (ValueDepth.exceeds(value)) {
                    return ExecutionResult.failed("The result is " + ValueDepth.tooDeep());
                }
                outputData = TypeChecker.deepCopy(value);
            } else {
                outputData = new LinkedHashMap<String, Object>();
            }
            String unstorable = nonFiniteResultMessage(outputData);
            if (unstorable != null) {
                return ExecutionResult.failed(unstorable);
            }
            return ExecutionResult.completed(mainStepper.hasExplicitReturn(), outputData);
        } catch (com.flatide.propertee2.runtime.ProperTeeAborted aborted) {
            // Host-initiated cancel — deliberately NOT a script error (the Throwable arm below
            // would misreport it as FAILED); RunManager maps this to RunStatus.CANCELLED.
            return ExecutionResult.cancelled();
        } catch (com.flatide.propertee2.interp.DebugQuit quit) {
            // Operator ended the run from the debugger (DebugFrame.quit()) — like an abort, an
            // operator decision, never a script failure; the Throwable arm would mark it FAILED.
            return ExecutionResult.cancelled();
        } catch (com.flatide.propertee2.runtime.ProperTeeError error) {
            // A script failure, settled by the engine when the error happened (spec v0.37.0): a stop
            // asked for before it would have made this ProperTeeAborted. When the script's
            // `onerror` handler ran, the run keeps the value the handler returned.
            if (error.handled() && ValueDepth.exceeds(error.handlerResult())) {
                // The value the handler returned is deeper than a run's values may be: not kept.
                return ExecutionResult.scriptFailed(error.getMessage() + " (the value the 'onerror' handler"
                    + " returned is " + ValueDepth.tooDeep() + ", and was not kept)", null);
            }
            return ExecutionResult.scriptFailed(error.getMessage(),
                error.handled() ? TypeChecker.deepCopy(error.handlerResult()) : null);
        } catch (Throwable error) {
            return ExecutionResult.failed(error != null ? error.getMessage() : "Unknown error");
        } finally {
            if (visitor != null) {
                visitor.builtins.shutdown();
            }
        }
    }

    /** Build ordinary SHELL options. TeeBox consumes the host selector before starting the process. */
    private static Object shellHost(List<Object> args) {
        if (args.isEmpty() || args.size() > 2 || !(args.get(0) instanceof String name)) {
            throw new IllegalArgumentException("SHELL_HOST() requires a host name and optional options object");
        }
        String host = RemoteShell.requireHost(name);
        Map<String, Object> context = new LinkedHashMap<>();
        Map<String, Object> env = new LinkedHashMap<>();
        String workingDirectory = null;
        if (args.size() == 2) {
            if (!(args.get(1) instanceof Map<?, ?> options)) {
                throw new IllegalArgumentException("SHELL_HOST() options must be an object");
            }
            for (var option : options.entrySet()) {
                Object value = option.getValue();
                switch (String.valueOf(option.getKey())) {
                    case "cwd" -> {
                        if (!(value instanceof String cwd) || !new File(cwd).isAbsolute()) {
                            throw new IllegalArgumentException("SHELL_HOST() cwd must be an absolute path");
                        }
                        // The runtime stats a normal cwd locally. Only the worker should touch a
                        // remote directory, especially one on a slow or unmounted filesystem.
                        workingDirectory = cwd;
                    }
                    case "timeout" -> {
                        if (!TypeChecker.isNumber(value)) {
                            throw new IllegalArgumentException("SHELL_HOST() timeout must be a number");
                        }
                        context.put("timeout", value);
                    }
                    case "env" -> {
                        if (!(value instanceof Map<?, ?> variables)) {
                            throw new IllegalArgumentException("SHELL_HOST() env must be an object");
                        }
                        variables.forEach((key, item) -> env.put(String.valueOf(key), item));
                    }
                    default -> throw new IllegalArgumentException("Unknown SHELL_HOST() option: " + option.getKey());
                }
            }
        }
        env.put(RemoteShell.HOST_ENV, host);
        env.remove(RemoteShell.CWD_ENV);
        if (workingDirectory != null) env.put(RemoteShell.CWD_ENV, workingDirectory);
        context.put("env", env);
        return context;
    }

    /**
     * The run's error message when its result holds a number JSON has no form for — Infinity,
     * -Infinity or NaN, which arithmetic past the double range produces (TO_NUMBER("1e308") * 10,
     * CEIL(TO_NUMBER("1.7976931348623157e308"), -308), Infinity - Infinity) — or null. Such a result
     * could be neither saved nor served, so the run fails with a message naming the first one, at a
     * path written the way a script reaches it (result.list.2, 1-based), as the engine's JSON_FORMAT
     * does since spec v0.32.0.
     */
    private static String nonFiniteResultMessage(Object result) {
        TeeFormat.NonFinite found = TeeFormat.firstNonFinite(result, "result");
        if (found == null) {
            return null;
        }
        return found.path().equals("result")
            ? "The result is " + found.number() + ", which JSON cannot represent"
            : "The result contains " + found.number() + " at " + found.path() + ", which JSON cannot represent";
    }

    /** Stops or kills one {@code multi} worker of a running execution, as the script's
     *  STOP_THREAD/KILL_THREAD would (engine 0.51.0, spec v0.39.0). Thread-safe. */
    public interface ThreadControl {
        /** True when the request was taken; false when that worker has ended, is the main thread
         *  or is unknown. */
        boolean stopThread(int threadId, boolean kill);
    }

    public interface Callbacks {
        void onStdout(String line);
        void onStderr(String line);
        void onThreadCreated(ThreadContext thread);
        void onThreadUpdated(ThreadContext thread);
        void onThreadCompleted(ThreadContext thread);
        void onThreadError(ThreadContext thread);
        /** Receives a handle that cooperatively aborts this execution (thread-safe, callable from
         *  any thread). Delivered once the engine exists, before the run starts; hosts store it to
         *  implement run cancel. Default: ignored, so existing Callbacks impls keep compiling. */
        default void onCancelHandle(Runnable cancelHandle) { }

        /** Receives the run's thread control (spec v0.39.0), with {@link #onCancelHandle}: it stops
         *  or kills one multi worker. Default: ignored. */
        default void onThreadControl(ThreadControl control) { }

        /** Debug runs only: receives the engine's live breakpoint set (1-based lines; concurrent,
         *  mutable before and mid-run) once the engine exists, before the run starts and before
         *  {@link #onCancelHandle}. Default: ignored. */
        default void onDebugReady(java.util.Set<Integer> liveBreakpoints) { }

        /** Called once for each exact imported script version pinned before entry execution. */
        default void onModuleResolved(ResolvedModuleInfo module) { }

        /** Debug runs only: the immutable module source snapshot keyed by its frame sourceId. */
        default void onModuleSourceResolved(String sourceId, String source) { }
    }

    public static class ExecutionResult {
        public final boolean success;
        /** True when the run ended because the host cancelled it (never a script failure). */
        public final boolean cancelled;
        public final boolean hasExplicitReturn;
        /** The run's result, or, after a failure, what the script's {@code onerror} handler returned (or null). */
        public final Object resultData;
        public final String errorMessage;
        /**
         * True when the script itself failed, as the engine decided (spec v0.37.0): a stop asked for
         * after the error does not make such a run cancelled.
         */
        public final boolean scriptFailure;

        private ExecutionResult(boolean success, boolean cancelled, boolean hasExplicitReturn,
                                Object resultData, String errorMessage, boolean scriptFailure) {
            this.success = success;
            this.cancelled = cancelled;
            this.hasExplicitReturn = hasExplicitReturn;
            this.resultData = resultData;
            this.errorMessage = errorMessage;
            this.scriptFailure = scriptFailure;
        }

        public static ExecutionResult completed(boolean hasExplicitReturn, Object resultData) {
            return new ExecutionResult(true, false, hasExplicitReturn, resultData, null, false);
        }

        public static ExecutionResult failed(String errorMessage) {
            return new ExecutionResult(false, false, false, null, errorMessage, false);
        }

        /** The script failed; {@code handlerResult} is what its {@code onerror} handler returned, or null. */
        public static ExecutionResult scriptFailed(String errorMessage, Object handlerResult) {
            return new ExecutionResult(false, false, false, handlerResult, errorMessage, true);
        }

        public static ExecutionResult cancelled() {
            return new ExecutionResult(false, true, false, null, "Run aborted", false);
        }
    }

    private static class CallbackSchedulerListener implements SchedulerListener {
        private final Callbacks callbacks;

        private CallbackSchedulerListener(Callbacks callbacks) {
            this.callbacks = callbacks;
        }

        @Override
        public void onThreadCreated(ThreadContext thread) {
            callbacks.onThreadCreated(thread);
        }

        @Override
        public void onThreadUpdated(ThreadContext thread) {
            callbacks.onThreadUpdated(thread);
        }

        @Override
        public void onThreadCompleted(ThreadContext thread) {
            callbacks.onThreadCompleted(thread);
        }

        @Override
        public void onThreadError(ThreadContext thread) {
            callbacks.onThreadError(thread);
        }
    }

    private static String readFile(File file) throws IOException {
        InputStream input = null;
        try {
            input = new FileInputStream(file);
            byte[] bytes = new byte[(int) file.length()];
            int offset = 0;
            while (offset < bytes.length) {
                int read = input.read(bytes, offset, bytes.length - offset);
                if (read < 0) break;
                offset += read;
            }
            return new String(bytes, 0, offset, Charset.forName("UTF-8"));
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignore) {
                }
            }
        }
    }

    private static String joinErrors(List<String> errors) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < errors.size(); i++) {
            if (i > 0) sb.append("\n");
            sb.append(errors.get(i));
        }
        return sb.toString();
    }

    private static String joinPrintArgs(Object[] args) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < args.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(args[i]);
        }
        return sb.toString();
    }
}
