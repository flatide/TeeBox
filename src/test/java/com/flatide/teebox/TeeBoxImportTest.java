package com.flatide.teebox;

import com.flatide.propertee2.module.ModuleRequest;
import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class TeeBoxImportTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void moduleIdResolvesToScriptIdAndActiveOrExactNumericVersion() throws Exception {
        ScriptRegistry registry = new ScriptRegistry(temp.newFolder("data"));
        registry.registerVersion("util.file", "1", "function v() do return 1 end\n",
                "one", Collections.<String>emptyList(), true);
        registry.registerVersion("util.file", "2", "function v() do return 2 end\n",
                "two", Collections.<String>emptyList(), false);

        TeeBoxModuleResolver resolver = new TeeBoxModuleResolver(registry, null);
        Assert.assertEquals(Integer.valueOf(1),
                resolver.resolve(new ModuleRequest("util.file", null)).version());
        Assert.assertEquals(Integer.valueOf(2),
                resolver.resolve(new ModuleRequest("util.file", Integer.valueOf(2))).version());
    }

    @Test public void versionsAreNumericAndDeletedNumbersAreNeverReused() throws Exception {
        ScriptRegistry registry = new ScriptRegistry(temp.newFolder("versions"));
        ScriptRegistry.RegisteredVersion one = registry.registerVersionDetailed("tool", null,
                "return 1\n", "", Collections.<String>emptyList(), true, null, null);
        ScriptRegistry.RegisteredVersion two = registry.registerVersionDetailed("tool", null,
                "return 2\n", "", Collections.<String>emptyList(), true, null, null);
        Assert.assertEquals("1", one.version);
        Assert.assertEquals("2", two.version);

        registry.deleteVersion("tool", "1");
        ScriptRegistry.RegisteredVersion three = registry.registerVersionDetailed("tool", null,
                "return 3\n", "", Collections.<String>emptyList(), false, null, null);
        Assert.assertEquals("3", three.version);
        Assert.assertEquals(3, registry.loadScript("tool").lastAllocatedVersion);

        try {
            registry.registerVersion("tool", "v4", "return 4\n", "",
                    Collections.<String>emptyList(), false);
            Assert.fail("non-numeric versions must be rejected");
        } catch (IllegalArgumentException expected) {
            Assert.assertTrue(expected.getMessage().contains("canonical positive integer"));
        }

        try {
            registry.resolve("tool", "v1");
            Assert.fail("non-numeric versions must not be executable");
        } catch (IllegalArgumentException expected) {
            Assert.assertTrue(expected.getMessage().contains("canonical positive integer"));
        }
    }

    /** Spec v0.47.0: an imported script imports others; a run lists each version it used once. */
    @Test public void nestedImportsRunAndAreReportedOnceEach() throws Exception {
        ScriptRegistry registry = new ScriptRegistry(temp.newFolder("nested"));
        registry.registerVersion("util.config", "1", "function get() do return \"old\" end\n",
                "", Collections.<String>emptyList(), false);
        registry.registerVersion("util.config", "2", "" +
                "function init(v) do ::v = v end\nfunction get() do return ::v end\n",
                "", Collections.<String>emptyList(), true);
        registry.registerVersion("report", "1", "" +
                "import util.config.2 as config\nimport util.config.1 as old\n" +
                "function make() do return config::get() + \", \" + old::get() end\n",
                "", Collections.<String>emptyList(), true);

        List<String> stdout = new ArrayList<String>();
        List<ResolvedModuleInfo> resolved = new ArrayList<ResolvedModuleInfo>();
        ScriptExecutor.ExecutionResult result = run(registry, "" +
                "import report as r\nimport util.config as c\nc::init(\"new\")\nPRINT(r::make())\n", stdout, resolved);

        Assert.assertTrue(result.errorMessage, result.success);
        Assert.assertEquals(Collections.singletonList("new, old"), stdout);
        List<String> imports = new ArrayList<String>();
        for (ResolvedModuleInfo module : resolved) imports.add(module.scriptId + "@" + module.version);
        Assert.assertEquals(Arrays.asList("report@1", "util.config@2", "util.config@1"), imports);

        // a circle is refused before the script starts, in the script that closes it
        registry.registerVersion("util.config", "3", "\nimport report as r\n",
                "", Collections.<String>emptyList(), true);
        registry.registerVersion("report", "2", "import util.config as config\n",
                "", Collections.<String>emptyList(), true);
        stdout.clear();
        result = run(registry, "import report as r\nPRINT(\"must not run\")\n", stdout, resolved);
        Assert.assertFalse(result.success);
        Assert.assertEquals("Runtime Error at util.config@3 line 2:1: "
                + "Circular import: report.2 -> util.config.3 -> report.2", result.errorMessage);
        Assert.assertTrue(stdout.isEmpty());
    }

    /** The debugger runs unsaved edits: the circle an edit closes is refused, though the stored text has none. */
    @Test public void aCircleThroughTheTextBeingRunIsRefused() throws Exception {
        ScriptRegistry registry = new ScriptRegistry(temp.newFolder("edited"));
        registry.registerVersion("entry", "1", "function name() do return \"stored\" end\n",
                "", Collections.<String>emptyList(), true);
        registry.registerVersion("util.fmt", "1", "import entry as e\nfunction title() do return e::name() end\n",
                "", Collections.<String>emptyList(), true);

        List<String> stdout = new ArrayList<String>();
        ScriptExecutor.ExecutionResult result = run(registry,
                "import util.fmt as fmt\nfunction name() do return \"edited\" end\nPRINT(fmt::title())\n",
                stdout, new ArrayList<ResolvedModuleInfo>());
        Assert.assertFalse(result.success);
        Assert.assertEquals("Runtime Error at entry@1 line 1:1: "
                + "Circular import: util.fmt.1 -> entry.1 -> util.fmt.1", result.errorMessage);
        Assert.assertTrue(stdout.isEmpty());
    }

    @Test public void executorRunsRegistryModuleAndReportsPinnedIdentity() throws Exception {
        File data = temp.newFolder("execute");
        ScriptRegistry registry = new ScriptRegistry(data);
        registry.registerVersion("util.answer", "1", "" +
                "function get() do return 42 end\n", "", Collections.<String>emptyList(), true);
        List<String> stdout = new ArrayList<String>();
        List<ResolvedModuleInfo> resolved = new ArrayList<ResolvedModuleInfo>();
        ScriptExecutor.ExecutionResult result = run(registry,
                "import util.answer as answer\nPRINT(answer::get())\n", stdout, resolved);

        Assert.assertTrue(result.errorMessage, result.success);
        Assert.assertEquals(Collections.singletonList("42"), stdout);
        Assert.assertEquals(1, resolved.size());
        Assert.assertEquals("util.answer", resolved.get(0).scriptId);
        Assert.assertEquals("1", resolved.get(0).version);
        Assert.assertNotNull(resolved.get(0).sha256);
    }

    private ScriptExecutor.ExecutionResult run(ScriptRegistry registry, String source, final List<String> stdout,
                                               final List<ResolvedModuleInfo> resolved) throws Exception {
        File entry = temp.newFile();
        Files.writeString(entry.toPath(), source, StandardCharsets.UTF_8);
        ScriptExecutor executor = new ScriptExecutor(
                new com.flatide.propertee2.platform.DefaultPlatformProvider(), null, registry);
        return executor.execute(entry, Collections.<String, Object>emptyMap(),
                1000, "error", "run-1", "entry", "1",
                new com.flatide.propertee2.task.UnsupportedTaskRunner(), new ScriptExecutor.Callbacks() {
                    @Override public void onStdout(String line) { stdout.add(line); }
                    @Override public void onStderr(String line) { }
                    @Override public void onThreadCreated(com.flatide.propertee2.scheduler.ThreadContext thread) { }
                    @Override public void onThreadUpdated(com.flatide.propertee2.scheduler.ThreadContext thread) { }
                    @Override public void onThreadCompleted(com.flatide.propertee2.scheduler.ThreadContext thread) { }
                    @Override public void onThreadError(com.flatide.propertee2.scheduler.ThreadContext thread) { }
                    @Override public void onModuleResolved(ResolvedModuleInfo module) { resolved.add(module); }
                });
    }
}
