package com.flatide.tests;

import com.flatide.propertee2.platform.DefaultPlatformProvider;
import com.flatide.propertee2.task.Task;
import com.flatide.propertee2.task.TaskObservation;
import com.flatide.propertee2.task.TaskRequest;
import com.flatide.propertee2.task.UnsupportedTaskRunner;
import com.flatide.teebox.ScriptExecutor;
import org.junit.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class ShellHostBuiltinTest {
    private final ScriptExecutor executor = new ScriptExecutor(new DefaultPlatformProvider());
    private final CapturingRunner runner = new CapturingRunner();

    @Test
    public void selectsAHostInEitherShellFormAndKeepsBaseOptionsReusable() {
        String cwd = Path.of("").toAbsolutePath().toString();
        ScriptExecutor.ExecutionResult result = run("""
            opts = {"cwd": workingDir, "env": {"LABEL": "demo"}, "timeout": 1700}
            first = SHELL(SHELL_HOST("node1", opts), "first")
            second = SHELL("second", SHELL_HOST("node2"))
            local = SHELL("third", opts)
            return [first.ok, second.ok, local.ok]
            """, Map.of("workingDir", cwd));

        assertTrue(result.errorMessage, result.success);
        assertEquals(List.of(true, true, true), result.resultData);
        assertEquals(3, runner.requests.size());
        TaskRequest first = runner.requests.get(0);
        assertEquals("first", first.command);
        assertNull("the interpreter must not stat a worker's cwd locally", first.cwd);
        assertEquals(1700, first.timeoutMs);
        assertEquals(Map.of("TEEBOX_SHELL_HOST", "node1", "TEEBOX_SHELL_CWD", cwd, "LABEL", "demo"), first.env);
        assertEquals(Map.of("TEEBOX_SHELL_HOST", "node2"), runner.requests.get(1).env);
        assertEquals(Map.of("LABEL", "demo"), runner.requests.get(2).env);
        assertTrue(executor.knownFunctionNames().contains("SHELL_HOST"));
    }

    @Test
    public void aWorkerDirectoryDoesNotHaveToExistOnTeeBox() {
        String cwd = Path.of("worker-only-directory").toAbsolutePath().toString();
        var result = run("""
            r = SHELL("pwd", SHELL_HOST("node1", {"cwd": workerDir}))
            return r.ok
            """, Map.of("workerDir", cwd));
        assertTrue(result.errorMessage, result.success);
        assertEquals(true, result.resultData);
        assertEquals(cwd, runner.requests.getFirst().env.get("TEEBOX_SHELL_CWD"));
    }

    @Test
    public void malformedHostOrOptionsFailBeforeTaskSubmission() {
        for (String args : List.of("", "14", "\"bad host\"", "\"node1\", []",
                "\"node1\", {}, {}", "\"node1\", {\"env\": 42}",
                "\"node1\", {\"cwd\": \"relative\"}", "\"node1\", {\"cwd\": 42}",
                "\"node1\", {\"timeout\": \"10\"}", "\"node1\", {\"ok\": true, \"value\": {}}")) {
            ScriptExecutor.ExecutionResult result = run("return SHELL(SHELL_HOST(" + args + "), \"cmd\")\n", Map.of());
            assertFalse("Expected invalid SHELL_HOST(" + args + ") to fail", result.success);
        }
        assertTrue(runner.requests.isEmpty());
    }

    private ScriptExecutor.ExecutionResult run(String script, Map<String, Object> props) {
        return executor.execute(null, props, 1000, "error", "run-1", "shell_host", "1", runner, null, null, script);
    }

    private static class CapturingRunner extends UnsupportedTaskRunner {
        final List<TaskRequest> requests = new ArrayList<>();
        final Task finished = new Task();

        @Override public Task execute(TaskRequest request) {
            requests.add(request);
            finished.taskId = "test-task-" + requests.size();
            return finished;
        }

        @Override public Task waitForCompletion(String taskId, long timeoutMs) { return finished; }
        @Override public TaskObservation observe(String taskId) { return new TaskObservation(); }
        @Override public String getCombinedOutput(String taskId, int maxBytes) { return ""; }
        @Override public Integer getExitCode(String taskId) { return 0; }
    }
}
