package com.flatide.tests;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.flatide.teebox.RunManager;
import com.flatide.teebox.TeeBoxClient;
import com.flatide.teebox.TeeBoxServer;
import com.flatide.teebox.TeeBoxConfig;

import org.junit.Assert;
import org.junit.Assume;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Type;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class TeeBoxServerTest {
    private final Gson gson = new Gson();
    private final Type mapType = new TypeToken<Map<String, Object>>() {}.getType();
    private final Type listType = new TypeToken<List<Map<String, Object>>>() {}.getType();

    @Test
    public void serverShouldExposeRunThreadsAndTasks() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("multi_tasks", "1",
                "function worker(name) do\n" +
                "    return SHELL(\"" + testServer.script("sleep_echo") + " \" + name)\n" +
                "end\n\n" +
                "multi result do\n" +
                "    thread alpha: worker(\"alpha\")\n" +
                "    thread beta: worker(\"beta\")\n" +
                "end\n\n" +
                "PRINT(result.alpha.ok)\n" +
                "PRINT(result.beta.ok)\n",
                "multi tasks test", Arrays.asList("test"), true);

            String runId = (String) client.submitRun("multi_tasks", null, new LinkedHashMap<String, Object>()).get("runId");
            Assert.assertNotNull(runId);

            Map<String, Object> detail = waitForRunWithTasks(testServer.baseUrl, runId, 2, 3, 8000L);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> threads = (List<Map<String, Object>>) detail.get("threads");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> tasks = (List<Map<String, Object>>) detail.get("tasks");

            Assert.assertTrue(hasThreadName(threads, "main"));
            Assert.assertTrue(hasThreadResultKey(threads, "alpha"));
            Assert.assertTrue(hasThreadResultKey(threads, "beta"));
            Assert.assertEquals(2, tasks.size());

            Map<String, Object> completed = waitForRunStatus(testServer.baseUrl, runId, "COMPLETED", 10000L);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> completedTasks = (List<Map<String, Object>>) completed.get("tasks");
            Assert.assertEquals(2, completedTasks.size());
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldAllowKillingTaskFromAdminApi() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("kill_task", "1",
                "result = SHELL(\"" + testServer.script("sleep30") + "\")\n" +
                "PRINT(result.ok)\n",
                "kill task test", Arrays.asList("test"), true);

            String runId = (String) client.submitRun("kill_task", null, new LinkedHashMap<String, Object>()).get("runId");
            Assert.assertNotNull(runId);

            Map<String, Object> detail = waitForRunWithTasks(testServer.baseUrl, runId, 1, 1, 8000L);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> tasks = (List<Map<String, Object>>) detail.get("tasks");
            String taskId = (String) tasks.get(0).get("taskId");

            Map<String, Object> killResult = postJson(testServer.baseUrl + "/api/admin/tasks/" + taskId + "/kill", new LinkedHashMap<String, Object>(), 200);
            Assert.assertEquals(Boolean.TRUE, killResult.get("killed"));

            Map<String, Object> taskDetail = waitForTaskStatus(testServer.baseUrl, taskId, "killed", 8000L);
            @SuppressWarnings("unchecked")
            Map<String, Object> taskInfo = (Map<String, Object>) taskDetail.get("task");
            Assert.assertEquals("killed", taskInfo.get("status"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldKeepKilledStatusAfterRepeatedKillRequests() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("kill_task_repeat", "1",
                "result = SHELL(\"" + testServer.script("sleep30") + "\")\n" +
                "PRINT(result.ok)\n",
                "repeat kill task test", Arrays.asList("test"), true);

            String runId = (String) client.submitRun("kill_task_repeat", null, new LinkedHashMap<String, Object>()).get("runId");
            Assert.assertNotNull(runId);

            Map<String, Object> detail = waitForRunWithTasks(testServer.baseUrl, runId, 1, 1, 8000L);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> tasks = (List<Map<String, Object>>) detail.get("tasks");
            String taskId = (String) tasks.get(0).get("taskId");

            Map<String, Object> firstKillResult = postJson(testServer.baseUrl + "/api/admin/tasks/" + taskId + "/kill", new LinkedHashMap<String, Object>(), 200);
            Assert.assertEquals(Boolean.TRUE, firstKillResult.get("killed"));

            Map<String, Object> secondKillResult = postJson(testServer.baseUrl + "/api/admin/tasks/" + taskId + "/kill", new LinkedHashMap<String, Object>(), 200);
            Assert.assertEquals(Boolean.TRUE, secondKillResult.get("killed"));

            Map<String, Object> taskDetail = waitForTaskStatus(testServer.baseUrl, taskId, "killed", 8000L);
            @SuppressWarnings("unchecked")
            Map<String, Object> taskInfo = (Map<String, Object>) taskDetail.get("task");
            Assert.assertEquals("killed", taskInfo.get("status"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void adminUiKillShouldRedirectImmediatelyAndKillInBackground() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("kill_task_ui", "1",
                "result = SHELL(\"" + testServer.script("sleep30") + "\")\n" +
                "PRINT(result.ok)\n",
                "ui kill test", Arrays.asList("test"), true);

            String runId = (String) client.submitRun("kill_task_ui", null, new LinkedHashMap<String, Object>()).get("runId");
            Assert.assertNotNull(runId);

            Map<String, Object> detail = waitForRunWithTasks(testServer.baseUrl, runId, 1, 1, 8000L);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> tasks = (List<Map<String, Object>>) detail.get("tasks");
            String taskId = (String) tasks.get(0).get("taskId");

            // The UI kill hands the termination to a background thread and redirects at once,
            // flagging the target page so it shows the kill-requested notice.
            String location = postExpectingRedirect(testServer.baseUrl + "/admin/tasks/" + taskId + "/kill");
            Assert.assertTrue("unexpected redirect: " + location, location.startsWith("/admin/runs/"));
            Assert.assertTrue("missing killRequested flag: " + location, location.endsWith("?killRequested=1"));

            String page = getHtml(testServer.baseUrl + location, 200);
            Assert.assertTrue(page.contains("Kill requested"));

            Map<String, Object> taskDetail = waitForTaskStatus(testServer.baseUrl, taskId, "killed", 10000L);
            @SuppressWarnings("unchecked")
            Map<String, Object> taskInfo = (Map<String, Object>) taskDetail.get("task");
            Assert.assertEquals("killed", taskInfo.get("status"));

            // Kill-all-tasks for a run takes the same background path.
            String runKillLocation = postExpectingRedirect(testServer.baseUrl + "/admin/runs/" + runId + "/kill-tasks");
            Assert.assertTrue("missing killRequested flag: " + runKillLocation, runKillLocation.endsWith("?killRequested=1"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldExposeStructuredResultContract() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("return_result", "1",
                "return {\"ok\": true, \"value\": 42}\n",
                "return result test", Arrays.asList("test"), true);
            client.registerScript("variable_result", "1",
                "value = 41\n" +
                "result = {\"ok\": true, \"value\": value + 1}\n",
                "variable result test", Arrays.asList("test"), true);
            // No return and no `result` variable: ProperTee's "no implicit null" means the result is {}
            // (empty object), never null — consistent with `return` / `return {}`.
            client.registerScript("no_return", "1", "PRINT(\"test\")\n",
                "no-return result test", Arrays.asList("test"), true);

            String returnRunId = (String) client.submitRun("return_result", null, new LinkedHashMap<String, Object>()).get("runId");
            String variableRunId = (String) client.submitRun("variable_result", null, new LinkedHashMap<String, Object>()).get("runId");
            String noReturnRunId = (String) client.submitRun("no_return", null, new LinkedHashMap<String, Object>()).get("runId");

            Map<String, Object> returnDetail = waitForRunStatus(testServer.baseUrl, returnRunId, "COMPLETED", 8000L);
            @SuppressWarnings("unchecked")
            Map<String, Object> returnRun = (Map<String, Object>) returnDetail.get("run");
            Assert.assertEquals(Boolean.TRUE, returnRun.get("hasExplicitReturn"));
            @SuppressWarnings("unchecked")
            Map<String, Object> returnData = (Map<String, Object>) returnRun.get("resultData");
            Assert.assertEquals(Boolean.TRUE, returnData.get("ok"));
            Assert.assertEquals(42.0, ((Number) returnData.get("value")).doubleValue(), 0.0);

            Map<String, Object> variableDetail = waitForRunStatus(testServer.baseUrl, variableRunId, "COMPLETED", 8000L);
            @SuppressWarnings("unchecked")
            Map<String, Object> variableRun = (Map<String, Object>) variableDetail.get("run");
            Assert.assertEquals(Boolean.FALSE, variableRun.get("hasExplicitReturn"));
            @SuppressWarnings("unchecked")
            Map<String, Object> variableData = (Map<String, Object>) variableRun.get("resultData");
            Assert.assertEquals(Boolean.TRUE, variableData.get("ok"));
            Assert.assertEquals(42.0, ((Number) variableData.get("value")).doubleValue(), 0.0);

            Map<String, Object> noReturnDetail = waitForRunStatus(testServer.baseUrl, noReturnRunId, "COMPLETED", 8000L);
            @SuppressWarnings("unchecked")
            Map<String, Object> noReturnRun = (Map<String, Object>) noReturnDetail.get("run");
            Assert.assertEquals(Boolean.FALSE, noReturnRun.get("hasExplicitReturn"));
            Object noReturnData = noReturnRun.get("resultData");
            Assert.assertNotNull("no-return result must be {} (no implicit null), not null", noReturnData);
            Assert.assertTrue("no-return result is an empty object", noReturnData instanceof Map);
            Assert.assertTrue("no-return result is empty", ((Map<?, ?>) noReturnData).isEmpty());
        } finally {
            testServer.close();
        }
    }

    @Test
    public void runRecordsTheExactImportedScriptVersionAndHash() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("lib.answer", "1",
                "function value() do return 42 end\n",
                "library one", Arrays.asList("test"), true);
            client.registerScript("import_entry", "1",
                "import lib.answer as answer\nreturn {\"value\": answer::value()}\n",
                "import entry", Arrays.asList("test"), true);

            Map<String, Object> first = client.runAndWait("import_entry", null,
                new LinkedHashMap<String, Object>(), 8000L);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> firstImports =
                (List<Map<String, Object>>) first.get("imports");
            Assert.assertEquals(1, firstImports.size());
            Assert.assertEquals("lib.answer", firstImports.get(0).get("scriptId"));
            Assert.assertEquals("1", firstImports.get(0).get("version"));
            Assert.assertEquals(64, String.valueOf(firstImports.get(0).get("sha256")).length());
            @SuppressWarnings("unchecked")
            Map<String, Object> firstData = (Map<String, Object>) first.get("resultData");
            Assert.assertEquals(42.0, ((Number) firstData.get("value")).doubleValue(), 0.0);

            client.registerScript("lib.answer", "2",
                "function value() do return 84 end\n",
                "library two", Arrays.asList("test"), true);
            Map<String, Object> second = client.runAndWait("import_entry", null,
                new LinkedHashMap<String, Object>(), 8000L);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> secondImports =
                (List<Map<String, Object>>) second.get("imports");
            Assert.assertEquals("2", secondImports.get(0).get("version"));
            Assert.assertNotEquals(firstImports.get(0).get("sha256"),
                secondImports.get(0).get("sha256"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void firstClassNullInResultSerializesAsJsonNullNotEmptyObject() throws Exception {
        // ProperTee's null is the empty object written `null` (spec v0.41.0): equal to {} in a script,
        // but written differently. The engine's JsonNull singleton must reach API consumers as JSON null,
        // not {} — a lossless-round-trip fix at the host serialization boundary (JsonNullGsonAdapter).
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("null_in_data", "1", "return {\"coupon\": null, \"n\": 1}\n",
                "nested null", Arrays.asList("test"), true);
            client.registerScript("null_top", "1", "return null\n",
                "top-level null", Arrays.asList("test"), true);

            String dataRunId = (String) client.submitRun("null_in_data", null, new LinkedHashMap<String, Object>()).get("runId");
            String topRunId = (String) client.submitRun("null_top", null, new LinkedHashMap<String, Object>()).get("runId");
            waitForRunStatus(testServer.baseUrl, dataRunId, "COMPLETED", 8000L);
            waitForRunStatus(testServer.baseUrl, topRunId, "COMPLETED", 8000L);

            // Assert on the raw JSON so {} vs null is unambiguous (a parser would collapse both to a map/absent).
            String dataJson = getHtml(testServer.baseUrl + "/api/client/runs/" + dataRunId + "/result", 200);
            Assert.assertTrue("nested null preserved as JSON null, not {}\n" + dataJson,
                dataJson.contains("\"coupon\": null"));
            Assert.assertFalse("null must not become {}", dataJson.contains("\"coupon\": {}"));

            String topJson = getHtml(testServer.baseUrl + "/api/client/runs/" + topRunId + "/result", 200);
            Assert.assertTrue("top-level return null is JSON null\n" + topJson,
                topJson.contains("\"resultData\": null"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void resultDataSurvivesAServerRestartByteFaithfully() throws Exception {
        // The disk round-trip half of the first-class-null fix: RunStore persists the engine's null as
        // JSON null and reconstructs engine value shapes on load — without this, a restart turned
        // "coupon": null into a dropped key and "n": 1 into 1.0 (Gson's generic Object mapping).
        TestServer testServer = createServer();
        TeeBoxServer restarted = null;
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("restart_null", "1", "return {\"coupon\": null, \"n\": 1}\n",
                "restart round-trip", Arrays.asList("test"), true);
            String runId = (String) client.submitRun("restart_null", null, new LinkedHashMap<String, Object>()).get("runId");
            waitForRunStatus(testServer.baseUrl, runId, "COMPLETED", 8000L);
            String before = getHtml(testServer.baseUrl + "/api/client/runs/" + runId + "/result", 200);

            testServer.server.stop();
            TeeBoxConfig config = new TeeBoxConfig();
            config.bindAddress = "127.0.0.1";
            config.port = 0;
            config.dataDir = testServer.dataDir;   // same data — a real restart
            config.maxConcurrentRuns = 2;
            restarted = new TeeBoxServer(config);
            restarted.start();
            String base = "http://127.0.0.1:" + restarted.getPort();

            String after = getHtml(base + "/api/client/runs/" + runId + "/result", 200);
            Assert.assertTrue("null survives the restart\n" + after, after.contains("\"coupon\": null"));
            Assert.assertFalse("null must not collapse to {} after reload", after.contains("\"coupon\": {}"));
            Assert.assertTrue("integers keep their shape (not 1.0)\n" + after, after.contains("\"n\": 1\n")
                || after.contains("\"n\": 1,"));
            Assert.assertFalse("no Double corruption on reload", after.contains("\"n\": 1.0"));
            Assert.assertEquals("the served result JSON is byte-identical across the restart", before, after);
        } finally {
            if (restarted != null) {
                restarted.stop();
            }
            testServer.close();
        }
    }

    @Test
    public void runsListShouldFilterByInstantAndSearch() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            // One normal script, one instant (immediate=true) script.
            client.registerScript("normal_calc", "1", "return {\"n\": 1}\n",
                "normal", Arrays.asList("test"), true);
            client.registerScript("instant_ping", "1", "return {\"pong\": true}\n",
                "instant", Arrays.asList("test"), true);
            Map<String, Object> settings = new LinkedHashMap<String, Object>();
            settings.put("maxConcurrentRuns", Double.valueOf(0));
            settings.put("immediate", Boolean.TRUE);
            assertStatus(testServer.baseUrl + "/api/publisher/scripts/instant_ping/settings", "PUT", settings, null, 200);

            Map<String, Object> payload = new LinkedHashMap<String, Object>();
            payload.put("props", new LinkedHashMap<String, Object>());
            String normalRun = (String) postJson(testServer.baseUrl + "/api/client/scripts/normal_calc/runs", payload, 202).get("runId");
            String instantRun = (String) postJson(testServer.baseUrl + "/api/client/scripts/instant_ping/runs", payload, 202).get("runId");
            waitForRunStatus(testServer.baseUrl, normalRun, "COMPLETED", 8000L);
            waitForRunStatus(testServer.baseUrl, instantRun, "COMPLETED", 8000L);

            // Admin API: no param = all (backward compatible); instant=exclude / instant=only filter.
            List<Map<String, Object>> all = getJsonList(testServer.baseUrl + "/api/admin/runs", 200);
            Assert.assertEquals(2, all.size());
            Assert.assertEquals(2,
                getJsonList(testServer.baseUrl + "/api/admin/runs?origin=api", 200).size());
            Assert.assertEquals(0,
                getJsonList(testServer.baseUrl + "/api/admin/runs?origin=ui", 200).size());
            List<Map<String, Object>> excl = getJsonList(testServer.baseUrl + "/api/admin/runs?instant=exclude", 200);
            Assert.assertEquals(1, excl.size());
            Assert.assertEquals(normalRun, excl.get(0).get("runId"));
            Assert.assertEquals(Boolean.FALSE, excl.get(0).get("immediate"));
            List<Map<String, Object>> only = getJsonList(testServer.baseUrl + "/api/admin/runs?instant=only", 200);
            Assert.assertEquals(1, only.size());
            Assert.assertEquals(instantRun, only.get(0).get("runId"));
            Assert.assertEquals(Boolean.TRUE, only.get(0).get("immediate"));

            // Search: scriptId substring is case-insensitive; a full runId matches exactly one run.
            List<Map<String, Object>> byScript = getJsonList(testServer.baseUrl + "/api/admin/runs?q=NORMAL_", 200);
            Assert.assertEquals(1, byScript.size());
            Assert.assertEquals(normalRun, byScript.get(0).get("runId"));
            List<Map<String, Object>> byRunId = getJsonList(testServer.baseUrl + "/api/admin/runs?q=" + instantRun, 200);
            Assert.assertEquals(1, byRunId.size());
            Assert.assertEquals(instantRun, byRunId.get(0).get("runId"));
            // Filters combine: searching the instant script while excluding instant runs finds nothing.
            List<Map<String, Object>> none = getJsonList(testServer.baseUrl + "/api/admin/runs?instant=exclude&q=instant_ping", 200);
            Assert.assertEquals(0, none.size());

            // The UI fragment (the Runs page's data path) honors the same params, and instant rows carry a badge.
            String fragExcl = getHtml(testServer.baseUrl + "/admin/fragments/all-runs?instant=exclude", 200);
            Assert.assertTrue(fragExcl.contains(normalRun));
            Assert.assertFalse(fragExcl.contains(instantRun));
            String fragOnly = getHtml(testServer.baseUrl + "/admin/fragments/all-runs?instant=only", 200);
            Assert.assertTrue(fragOnly.contains(instantRun));
            Assert.assertFalse(fragOnly.contains(normalRun));
            Assert.assertTrue("instant badge on the row", fragOnly.contains(">instant</span>"));

            // The Runs page defaults to API origin and excludes instant runs.
            String page = getHtml(testServer.baseUrl + "/admin/runs", 200);
            Assert.assertTrue(page.contains("id='origin-filter'"));
            Assert.assertTrue("API origin checkbox must default checked",
                page.contains("type='checkbox' value='api' checked"));
            Assert.assertTrue(page.contains("type='checkbox' value='ui'"));
            Assert.assertTrue(page.contains("type='checkbox' value='debug'"));
            Assert.assertTrue("multiple origins are not serialized as a union",
                page.contains("origins.join(',')"));
            Assert.assertTrue("no checked origins must produce an empty result",
                page.contains("origins.length?origins.join(','):'none'"));
            Assert.assertTrue(page.contains("Include instant"));
            Assert.assertFalse("checkbox must default to unchecked",
                page.contains("id='instant-filter' checked"));
            Assert.assertTrue(page.contains(normalRun));
            Assert.assertFalse("default view hides instant runs", page.contains(instantRun));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void scriptsListShouldShowInstantTagForImmediateScripts() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("plain_calc", "1", "return {\"n\": 1}\n",
                "normal", Arrays.asList("test"), true);
            client.registerScript("quick_ping", "1", "return {\"pong\": true}\n",
                "instant", Arrays.asList("test"), true);
            Map<String, Object> settings = new LinkedHashMap<String, Object>();
            settings.put("maxConcurrentRuns", Double.valueOf(0));
            settings.put("immediate", Boolean.TRUE);
            assertStatus(testServer.baseUrl + "/api/publisher/scripts/quick_ping/settings", "PUT", settings, null, 200);

            // The Script ID cell carries the instant tag for immediate scripts only.
            String page = getHtml(testServer.baseUrl + "/admin/scripts", 200);
            String instantRow = tableRow(page, "quick_ping");
            Assert.assertTrue("instant tag inside the Script ID cell",
                instantRow.substring(0, instantRow.indexOf("</td>")).contains(">instant</span>"));
            String normalRow = tableRow(page, "plain_calc");
            Assert.assertFalse("no instant tag on a non-immediate script", normalRow.contains(">instant</span>"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void scriptsListSearchesTheScriptIdAndAlias() throws Exception {
        TestServer testServer = createServer();
        try {
            Assert.assertFalse("no search box while there is no script",
                    getHtml(testServer.baseUrl + "/admin/scripts", 200).contains("id='scripts-search'"));

            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("calc_sum", "1", "return {\"n\": 1}\n", "one", Arrays.asList("test"), true);
            client.updateScriptSettings("calc_sum", 0, false, "Say \"sum\"");
            client.registerScript("old_job", "1", "return {\"n\": 2}\n", "one", Arrays.asList("test"), true);
            assertStatus(testServer.baseUrl + "/api/publisher/scripts/old_job", "DELETE", null, null, 200);

            // What the page's script filters on: the rows of both tables, with their ID and alias.
            String page = getHtml(testServer.baseUrl + "/admin/scripts", 200);
            Assert.assertTrue("search box", page.contains("<input type='text' id='scripts-search' "));
            Assert.assertTrue("an empty box without a query", page.contains("value=\"\""));
            Assert.assertTrue("the search script is on the page", page.contains("getElementById('scripts-search')"));
            Assert.assertTrue("a registered row carries its ID and alias",
                    page.contains("<tbody id='scripts-rows'><tr data-script-id=\"calc_sum\" data-alias=\"Say &quot;sum&quot;\">"));
            Assert.assertTrue("a deleted row carries its ID",
                    page.contains("<tbody id='deleted-scripts-rows'><tr data-script-id=\"old_job\">"));
            Assert.assertTrue("counts the script can rewrite",
                    page.contains("Registered Scripts <span id='scripts-count'>(1)</span>")
                            && page.contains("Deleted Scripts <span id='deleted-scripts-count'>(1)</span>"));

            // The query in the address goes back into the box, escaped.
            String echoed = getHtml(testServer.baseUrl + "/admin/scripts?q=%20%22%3E%3Cb%3Ecalc%20", 200);
            Assert.assertTrue("query put back, trimmed and escaped",
                    echoed.contains("value=\"&quot;&gt;&lt;b&gt;calc\""));
            Assert.assertFalse("no markup from the query", echoed.contains("<b>calc"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void scriptVersionCanBeDeletedButNotTheActiveOne() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("ver_del", "1", "return {\"n\": 1}\n", "one", Arrays.asList("test"), true);
            client.registerScript("ver_del", "2", "return {\"n\": 2}\n", "two", Arrays.asList("test"), false);

            // The active version is protected (explicit 400, not a silent no-op), and unknown
            // versions error rather than 200-with-nothing-deleted.
            Map<String, Object> active = deleteJson(testServer.baseUrl + "/api/publisher/scripts/ver_del/versions/1", 400);
            Assert.assertTrue(String.valueOf(active.get("error")).contains("Cannot delete the active version"));
            Map<String, Object> unknown = deleteJson(testServer.baseUrl + "/api/publisher/scripts/ver_del/versions/99", 400);
            Assert.assertTrue(String.valueOf(unknown.get("error")).contains("Unknown script version"));

            // Deleting an inactive version drops it from the metadata; the active version survives.
            Map<String, Object> info = deleteJson(testServer.baseUrl + "/api/publisher/scripts/ver_del/versions/2", 200);
            List<?> versions = (List<?>) info.get("versions");
            Assert.assertEquals(1, versions.size());
            Assert.assertEquals("1", ((Map<?, ?>) versions.get(0)).get("version"));
            Assert.assertEquals("1", info.get("activeVersion"));

            // A submit pinned to the deleted version is refused; the active version still runs.
            Map<String, Object> payload = new LinkedHashMap<String, Object>();
            payload.put("props", new LinkedHashMap<String, Object>());
            payload.put("version", "2");
            assertStatus(testServer.baseUrl + "/api/client/scripts/ver_del/runs", "POST", payload, null, 400);
            Map<String, Object> result = client.runAndWait("ver_del", null, new LinkedHashMap<String, Object>(), 8000L);
            Assert.assertEquals(1.0, resultValue(result, "n"), 0.0);

            // Admin UI: only inactive rows offer Delete (the active row must not), and posting the
            // form removes the version.
            client.registerScript("ver_del", "3", "return {\"n\": 3}\n", "three", Arrays.asList("test"), false);
            String page = getHtml(testServer.baseUrl + "/admin/scripts/ver_del", 200);
            String marker = "/admin/scripts/delete-version/ver_del";
            Assert.assertTrue("inactive row offers Delete", page.contains(marker));
            Assert.assertEquals("exactly one Delete form (not on the active row)",
                    page.indexOf(marker), page.lastIndexOf(marker));
            Assert.assertEquals(302, postForm(testServer.baseUrl + "/admin/scripts/delete-version/ver_del", "version=3", null));
            String after = getHtml(testServer.baseUrl + "/admin/scripts/ver_del", 200);
            Assert.assertTrue("back to one version", after.contains("Versions (1)"));
            Assert.assertFalse("no Delete form remains", after.contains(marker));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void scriptCanBeDuplicatedWithAllVersionsAndSettings() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("dup_src", "1", "return {\"n\": 1}\n", "one", Arrays.asList("test"), true);
            client.registerScript("dup_src", "2", "return {\"n\": 2}\n", "two", Arrays.asList("test"), false);
            Map<String, Object> settings = new LinkedHashMap<String, Object>();
            settings.put("maxConcurrentRuns", Double.valueOf(3));
            settings.put("immediate", Boolean.TRUE);
            settings.put("alias", "Duplicated Script");
            assertStatus(testServer.baseUrl + "/api/publisher/scripts/dup_src/settings", "PUT", settings, null, 200);

            // The copy carries every version, the active-version choice, and the settings.
            Map<String, Object> payload = new LinkedHashMap<String, Object>();
            payload.put("newScriptId", "dup_copy");
            Map<String, Object> copy = postJson(testServer.baseUrl + "/api/publisher/scripts/dup_src/duplicate", payload, 201);
            Assert.assertEquals("dup_copy", copy.get("scriptId"));
            Assert.assertEquals("1", copy.get("activeVersion"));
            Assert.assertEquals(2, ((List<?>) copy.get("versions")).size());
            Assert.assertEquals(3.0, ((Number) copy.get("maxConcurrentRuns")).doubleValue(), 0.0);
            Assert.assertEquals(Boolean.TRUE, copy.get("immediate"));
            Assert.assertEquals("Duplicated Script", copy.get("alias"));

            // The copy is immediately runnable: the active version by default, the inactive one by pin.
            Map<String, Object> active = client.runAndWait("dup_copy", null, new LinkedHashMap<String, Object>(), 8000L);
            Assert.assertEquals(1.0, resultValue(active, "n"), 0.0);
            Map<String, Object> pinned = client.runAndWait("dup_copy", "2", new LinkedHashMap<String, Object>(), 8000L);
            Assert.assertEquals(2.0, resultValue(pinned, "n"), 0.0);

            // Target collision and unknown source are explicit errors.
            assertStatus(testServer.baseUrl + "/api/publisher/scripts/dup_src/duplicate", "POST", payload, null, 400);
            assertStatus(testServer.baseUrl + "/api/publisher/scripts/no_such/duplicate", "POST", payload, null, 400);

            // The copy is independent of the source: deleting a version in one leaves the other intact.
            deleteJson(testServer.baseUrl + "/api/publisher/scripts/dup_copy/versions/2", 200);
            Map<String, Object> src = getJsonMap(testServer.baseUrl + "/api/publisher/scripts/dup_src", 200);
            Assert.assertEquals(2, ((List<?>) src.get("versions")).size());

            // Admin UI: the detail page offers the Duplicate card; posting creates the copy.
            String page = getHtml(testServer.baseUrl + "/admin/scripts/dup_copy", 200);
            Assert.assertTrue("detail page offers Duplicate", page.contains("/admin/scripts/duplicate/dup_copy"));
            Assert.assertEquals(302, postForm(testServer.baseUrl + "/admin/scripts/duplicate/dup_copy", "newScriptId=dup_ui", null));
            String uiCopy = getHtml(testServer.baseUrl + "/admin/scripts/dup_ui", 200);
            Assert.assertTrue("UI copy carries the remaining version", uiCopy.contains("Versions (1)"));

            // A soft-deleted source cannot be duplicated (restore it first).
            deleteJson(testServer.baseUrl + "/api/publisher/scripts/dup_src", 200);
            payload.put("newScriptId", "dup_after_delete");
            assertStatus(testServer.baseUrl + "/api/publisher/scripts/dup_src/duplicate", "POST", payload, null, 400);
        } finally {
            testServer.close();
        }
    }

    private Map<String, Object> deleteJson(String url, int expectedStatus) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("DELETE");
        int status = conn.getResponseCode();
        Assert.assertEquals(expectedStatus, status);
        InputStream input = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        try {
            return gson.fromJson(readAll(input), mapType);
        } finally {
            if (input != null) {
                input.close();
            }
            conn.disconnect();
        }
    }

    @Test
    public void editorSyntaxPreCheckValidatesWithoutSaving() throws Exception {
        TestServer testServer = createServer();
        try {
            // Valid content parses clean.
            Map<String, Object> ok = postFormJson(testServer.baseUrl + "/admin/scripts/validate",
                    "content=" + java.net.URLEncoder.encode("return {\"n\": 1}\n", "UTF-8"));
            Assert.assertEquals(Boolean.TRUE, ok.get("ok"));
            Assert.assertFalse(ok.containsKey("errors"));

            // A parse error reports the parser's positioned message (same parser the save rejects with).
            Map<String, Object> bad = postFormJson(testServer.baseUrl + "/admin/scripts/validate",
                    "content=" + java.net.URLEncoder.encode("if x then\n", "UTF-8"));
            Assert.assertEquals(Boolean.FALSE, bad.get("ok"));
            String badErrors = String.valueOf(bad.get("errors"));
            Assert.assertTrue("positioned parser error: " + badErrors, badErrors.contains("Line "));

            // Empty content reports the save paths' "content is required".
            Map<String, Object> empty = postFormJson(testServer.baseUrl + "/admin/scripts/validate", "content=");
            Assert.assertEquals(Boolean.FALSE, empty.get("ok"));
            Assert.assertTrue(String.valueOf(empty.get("errors")).contains("content is required"));

            // Builtin typos: an ALL-CAPS call outside the known set is a guaranteed call-time
            // failure (all-uppercase names cannot be script functions — spec v0.12.0), so the
            // pre-check reports it with a suggestion. Dead branches are scanned too.
            Map<String, Object> typo = postFormJson(testServer.baseUrl + "/admin/scripts/validate",
                    "content=" + java.net.URLEncoder.encode("if false then\n    PRIN(\"x\")\nend\n", "UTF-8"));
            Assert.assertEquals(Boolean.FALSE, typo.get("ok"));
            String typoErrors = String.valueOf(typo.get("errors"));
            Assert.assertTrue(typoErrors, typoErrors.contains("Line 2:5 - unknown function 'PRIN'"));   // from 1 (engine 0.46.0)
            Assert.assertTrue(typoErrors, typoErrors.contains("did you mean 'PRINT'?"));

            // No false positives: catalog + interpreter-dispatched + TeeBox host builtins are all
            // known, and lowercase calls (possible script functions, even forward references) are
            // not checked.
            Map<String, Object> knowns = postFormJson(testServer.baseUrl + "/admin/scripts/validate",
                    "content=" + java.net.URLEncoder.encode(
                        "x = helper()\nPRINT(CONTAINS([1], 1))\nd = STREAM_FILE(\"a\")\nfunction helper() do\n    return 1\nend\n", "UTF-8"));
            Assert.assertEquals(String.valueOf(knowns.get("errors")), Boolean.TRUE, knowns.get("ok"));

            // Nothing was saved by any of the checks.
            Assert.assertEquals(0, getJsonList(testServer.baseUrl + "/api/publisher/scripts", 200).size());

            // The editor page wires the pre-check: Check-syntax button, result area, submit hook.
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("syn_check", "1", "return {\"n\": 1}\n", "s", Arrays.asList("t"), true);
            String page = getHtml(testServer.baseUrl + "/admin/scripts/syn_check?version=1", 200);
            Assert.assertTrue(page.contains("id='check-syntax-btn'"));
            Assert.assertTrue(page.contains("id='syntax-result'"));
            Assert.assertTrue(page.contains("function ptCheckSyntax"));
            Assert.assertTrue("save is intercepted for the pre-check",
                    page.contains("form.addEventListener('submit'"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void versionDescriptionIsEditableViaSaveInPlace() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("desc_edit", "1", "return {\"n\": 1}\n", "first cut", Arrays.asList("t"), true);

            // The editor prefills the field with the version's current description.
            String page = getHtml(testServer.baseUrl + "/admin/scripts/desc_edit?version=1", 200);
            Assert.assertTrue("description prefilled",
                    page.contains("name='description' value='first cut'"));

            // Save-in-place updates the description (same content — a description-only edit works).
            Assert.assertEquals(302, postForm(testServer.baseUrl + "/admin/scripts/update-source",
                    "scriptId=desc_edit&version=1&content=" + java.net.URLEncoder.encode("return {\"n\": 1}\n", "UTF-8")
                        + "&description=" + java.net.URLEncoder.encode("second cut", "UTF-8"), null));
            Map<String, Object> info = getJsonMap(testServer.baseUrl + "/api/publisher/scripts/desc_edit", 200);
            Assert.assertEquals("second cut", ((Map<?, ?>) ((List<?>) info.get("versions")).get(0)).get("description"));

            // An emptied field clears it; an absent field (non-UI caller) keeps it.
            Assert.assertEquals(302, postForm(testServer.baseUrl + "/admin/scripts/update-source",
                    "scriptId=desc_edit&version=1&description=&content=" + java.net.URLEncoder.encode("return {\"n\": 1}\n", "UTF-8"), null));
            info = getJsonMap(testServer.baseUrl + "/api/publisher/scripts/desc_edit", 200);
            Assert.assertEquals("", ((Map<?, ?>) ((List<?>) info.get("versions")).get(0)).get("description"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void saveAndSaveInputsAnswerJsonToThePageScript() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("in_place", "1", "return 1\n", "first", Arrays.asList("t"), true);

            String page = getHtml(testServer.baseUrl + "/admin/scripts/in_place", 200);
            Assert.assertTrue("Save is saved in place",
                    page.contains("value='1' data-save-in-place title='Overwrite version 1 in place'>Save (1)</button>"));
            Assert.assertTrue("Save inputs is saved in place", page.contains("data-inputs-save data-save-in-place"));
            Assert.assertFalse("Save as new version still submits",
                    page.contains("formaction='/admin/scripts/register' data-save-in-place"));
            Assert.assertTrue("the page has the save script", page.contains("'data-save-in-place'"));
            Assert.assertTrue("the version row can be found",
                    page.contains("<tr data-version=\"1\"><td class='mono'>1</td>"));
            Assert.assertTrue(page.contains("<td class='version-description'>first</td>"));
            Assert.assertTrue(page.contains("<td class='mono dim version-sha'>"));
            Assert.assertTrue(page.contains("id='script-updated'"));

            String content = java.net.URLEncoder.encode("return 2\r\n", "UTF-8");
            String[] saved = postFormForJson(testServer.baseUrl + "/admin/scripts/update-source",
                    "scriptId=in_place&content=" + content + "&description=" + java.net.URLEncoder.encode("  second ", "UTF-8")
                        + "&version=1");
            Assert.assertEquals("200", saved[0]);
            Assert.assertTrue(saved[1], saved[1].startsWith("application/json"));
            Map<String, Object> result = gson.fromJson(saved[2], mapType);
            Map<String, Object> info = getJsonMap(testServer.baseUrl + "/api/publisher/scripts/in_place", 200);
            Map<?, ?> version = (Map<?, ?>) ((List<?>) info.get("versions")).get(0);
            Assert.assertEquals(Boolean.TRUE, result.get("ok"));
            Assert.assertEquals("in_place", result.get("scriptId"));
            Assert.assertEquals("1", result.get("version"));
            Assert.assertEquals("second", result.get("description"));
            Assert.assertEquals("second", version.get("description"));
            Assert.assertEquals(((String) version.get("sha256")).substring(0, 12) + "...", result.get("sha256Short"));
            Assert.assertTrue(String.valueOf(result.get("updated")).matches("\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d"));
            Assert.assertTrue("the content is saved as sent",
                    getHtml(testServer.baseUrl + "/admin/scripts/in_place", 200).contains("return 2\r\n</textarea>"));

            // A refused save answers JSON too, and keeps the version as it was.
            String[] refused = postFormForJson(testServer.baseUrl + "/admin/scripts/update-source",
                    "scriptId=in_place&version=1&content=" + java.net.URLEncoder.encode("return (\n", "UTF-8"));
            Assert.assertEquals("400", refused[0]);
            Assert.assertTrue(refused[1], refused[1].startsWith("application/json"));
            Map<String, Object> refusal = gson.fromJson(refused[2], mapType);
            Assert.assertFalse(String.valueOf(refusal.get("error")).isBlank());
            Assert.assertEquals(version.get("sha256"), ((Map<?, ?>) ((List<?>) getJsonMap(
                    testServer.baseUrl + "/api/publisher/scripts/in_place", 200).get("versions")).get(0)).get("sha256"));

            String[] inputs = postFormForJson(testServer.baseUrl + "/admin/scripts/inputs/in_place",
                    "version=1&inputSchemaJson=" + java.net.URLEncoder.encode("{\"type\":\"object\",\"properties\":{\"n\":{\"type\":\"integer\"}}}", "UTF-8"));
            Assert.assertEquals("200", inputs[0]);
            Map<String, Object> inputsResult = gson.fromJson(inputs[2], mapType);
            Assert.assertEquals(Boolean.TRUE, inputsResult.get("ok"));
            Assert.assertEquals("1", inputsResult.get("version"));
            Assert.assertEquals("second", inputsResult.get("description"));

            // A plain form submit (no script) is still answered with the page.
            Assert.assertEquals(302, postForm(testServer.baseUrl + "/admin/scripts/update-source",
                    "scriptId=in_place&version=1&content=" + content, null));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void runsLinkTheirScriptToTheScriptPage() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("linked_job", "1", "return 1\n", "first", Arrays.asList("t"), true);
            String runId = (String) client.submitRun("linked_job", null, new LinkedHashMap<String, Object>()).get("runId");
            waitForRunStatus(testServer.baseUrl, runId, "COMPLETED", 8000L);

            String link = "<a href='/admin/scripts/linked_job?version=1'>linked_job</a>";
            Assert.assertTrue("runs list",
                    getHtml(testServer.baseUrl + "/admin/fragments/all-runs", 200).contains(link + " <span class='dim'>@1</span>"));
            Assert.assertTrue("run detail",
                    getHtml(testServer.baseUrl + "/admin/runs/" + runId, 200).contains("<code>" + link + "@1</code>"));
        } finally {
            testServer.close();
        }
    }

    /** POST a form as the script page's own script does (Accept: application/json); answers
     *  {status, Content-Type, body}. */
    private String[] postFormForJson(String url, String formBody) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8");
        conn.setRequestProperty("Accept", "application/json");
        OutputStream out = conn.getOutputStream();
        try {
            out.write(formBody.getBytes("UTF-8"));
        } finally {
            out.close();
        }
        int code = conn.getResponseCode();
        InputStream input = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        try {
            return new String[] {String.valueOf(code), String.valueOf(conn.getContentType()), input != null ? readAll(input) : ""};
        } finally {
            if (input != null) input.close();
            conn.disconnect();
        }
    }

    @Test
    public void scriptAliasReplacesVersionLabelsAcrossApiPersistenceAndUi() throws Exception {
        TestServer testServer = createServer();
        try {
            Map<String, Object> payload = new LinkedHashMap<String, Object>();
            payload.put("scriptId", "alias_demo");
            payload.put("version", "1");
            payload.put("content", "return {\"n\": 1}\n");
            payload.put("description", "first version");
            payload.put("alias", "  Friendly Calculator  ");
            // Pre-alias publishers may still send this field; it is accepted but not retained.
            payload.put("labels", Arrays.asList("legacy", "prod"));
            payload.put("activate", Boolean.TRUE);
            Map<String, Object> created = postJson(
                    testServer.baseUrl + "/api/publisher/scripts", payload, 201);
            Assert.assertEquals("Friendly Calculator", created.get("alias"));
            Map<?, ?> firstVersion = (Map<?, ?>) ((List<?>) created.get("versions")).get(0);
            Assert.assertFalse("version labels must no longer be serialized",
                    firstVersion.containsKey("labels"));

            // A fresh GET reloads script.json, proving the alias is script-level persisted state.
            Map<String, Object> loaded = getJsonMap(
                    testServer.baseUrl + "/api/publisher/scripts/alias_demo", 200);
            Assert.assertEquals("Friendly Calculator", loaded.get("alias"));
            Assert.assertFalse(((Map<?, ?>) ((List<?>) loaded.get("versions")).get(0))
                    .containsKey("labels"));

            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            Map<String, Object> updated = client.updateScriptSettings(
                    "alias_demo", 2, true, "Math Tool");
            Assert.assertEquals("Math Tool", updated.get("alias"));
            Assert.assertEquals(2.0,
                    ((Number) updated.get("maxConcurrentRuns")).doubleValue(), 0.0);
            Assert.assertEquals(Boolean.TRUE, updated.get("immediate"));

            String detail = getHtml(testServer.baseUrl + "/admin/scripts/alias_demo", 200);
            Assert.assertTrue("detail shows script alias", detail.contains("Math Tool"));
            Assert.assertTrue("settings editor carries the alias",
                    detail.contains("name='alias' maxlength='128' value='Math Tool'"));
            Assert.assertFalse("Versions table must not retain a Labels column",
                    detail.contains("<th>Labels</th>"));
            Assert.assertTrue("scripts list shows alias",
                    getHtml(testServer.baseUrl + "/admin/scripts", 200).contains("Math Tool"));

            // The old client overload remains callable but its labels are a no-op.
            Map<String, Object> second = client.registerScript("alias_demo", "2",
                    "return {\"n\": 2}\n", "second version", Arrays.asList("ignored"), false);
            Assert.assertEquals("Math Tool", second.get("alias"));
            for (Object item : (List<?>) second.get("versions")) {
                Assert.assertFalse(((Map<?, ?>) item).containsKey("labels"));
            }

            Map<String, Object> cleared = client.updateScriptSettings("alias_demo", 2, true, "");
            Assert.assertNull("empty alias clears it", cleared.get("alias"));
        } finally {
            testServer.close();
        }
    }

    private Map<String, Object> postFormJson(String url, String formBody) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        OutputStream out = conn.getOutputStream();
        try {
            out.write(formBody.getBytes("UTF-8"));
        } finally {
            out.close();
        }
        Assert.assertEquals(200, conn.getResponseCode());
        return readJsonMap(conn);
    }

    /** The scripts-table row (up to its closing tag) whose script link contains the given id. */
    private static String tableRow(String page, String scriptId) {
        int start = page.indexOf("scripts/" + scriptId);
        Assert.assertTrue("row for " + scriptId + " present", start >= 0);
        int end = page.indexOf("</tr>", start);
        Assert.assertTrue(end > start);
        return page.substring(start, end);
    }

    @Test
    public void clientRunAndWaitShouldReturnResultSynchronously() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("sync_result", "1",
                "return {\"ok\": true, \"value\": 42}\n",
                "runAndWait happy path", Arrays.asList("test"), true);

            Map<String, Object> result = client.runAndWait("sync_result", null,
                new LinkedHashMap<String, Object>(), 8000L);

            Assert.assertEquals("COMPLETED", result.get("status"));
            Assert.assertEquals(Boolean.TRUE, result.get("hasExplicitReturn"));
            @SuppressWarnings("unchecked")
            Map<String, Object> data = (Map<String, Object>) result.get("resultData");
            Assert.assertEquals(Boolean.TRUE, data.get("ok"));
            Assert.assertEquals(42.0, ((Number) data.get("value")).doubleValue(), 0.0);
        } finally {
            testServer.close();
        }
    }

    @Test
    public void clientRunAndWaitShouldThrowOnTimeout() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("sync_slow", "1",
                "result = SHELL(\"sleep 5\")\n",
                "runAndWait timeout path", Arrays.asList("test"), true);

            long start = System.currentTimeMillis();
            try {
                client.runAndWait("sync_slow", null, new LinkedHashMap<String, Object>(), 500L);
                Assert.fail("Expected runAndWait to time out before the run finished");
            } catch (IOException expected) {
                // Client-side wait gives up; the run keeps executing server-side. The message
                // carries the runId so the caller can re-poll instead of losing the run.
                String message = expected.getMessage();
                Assert.assertNotNull(message);
                Assert.assertTrue("message should mention timeout: " + message, message.contains("Timed out"));
            }
            long elapsed = System.currentTimeMillis() - start;
            Assert.assertTrue("should give up near the 500ms budget, was " + elapsed + "ms", elapsed < 4000L);
        } finally {
            testServer.close();
        }
    }

    @Test
    public void scriptVersionsShouldAutoIncrementAndResolveActive() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);

            // register without a version -> auto "1", activated
            Map<String, Object> reg = client.registerScript("autover", "return {\"v\": 1}\n", true);
            Assert.assertEquals("1", reg.get("activeVersion"));

            // update without a version -> auto "2", NOT activated (active stays "1")
            Map<String, Object> upd = client.addScriptVersion("autover", "return {\"v\": 2}\n", false);
            Assert.assertEquals("1", upd.get("activeVersion"));

            List<String> versions = versionLabels(client.getScript("autover"));
            Assert.assertEquals(2, versions.size());
            Assert.assertTrue(versions.contains("1") && versions.contains("2"));

            // version-less run resolves the ACTIVE version (1), not the latest (2)
            Map<String, Object> r1 = client.runAndWait("autover", null, new LinkedHashMap<String, Object>(), 8000L);
            Assert.assertEquals(1.0, resultValue(r1, "v"), 0.0);

            // promote 2, then version-less run resolves 2
            client.activateScript("autover", "2");
            Assert.assertEquals("2", client.getScript("autover").get("activeVersion"));
            Map<String, Object> r2 = client.runAndWait("autover", null, new LinkedHashMap<String, Object>(), 8000L);
            Assert.assertEquals(2.0, resultValue(r2, "v"), 0.0);

            // a third auto version continues the sequence -> "3"
            Map<String, Object> v3 = client.addScriptVersion("autover", "return {\"v\": 3}\n", true);
            Assert.assertEquals("3", v3.get("activeVersion"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void adminUiShouldSetActiveVersion() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("uiver", "return {\"v\": 1}\n", true);    // version "1", active
            client.addScriptVersion("uiver", "return {\"v\": 2}\n", false); // version "2", active still "1"
            Assert.assertEquals("1", client.getScript("uiver").get("activeVersion"));

            int code = postForm(testServer.baseUrl + "/admin/scripts/activate/uiver", "version=2", null);
            Assert.assertTrue("expected a redirect, got " + code, code >= 300 && code < 400);

            Assert.assertEquals("2", client.getScript("uiver").get("activeVersion"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void scriptListAndContentShouldBeRetrievable() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            String src1 = "return {\"v\": 1}\n";
            String src2 = "return {\"v\": 2}\n";
            client.registerScript("content_test", src1, true);   // auto "1", active
            client.addScriptVersion("content_test", src2, true);  // auto "2", active

            // list includes the script
            List<Map<String, Object>> scripts = client.listScripts();
            boolean found = false;
            for (Map<String, Object> s : scripts) {
                if ("content_test".equals(s.get("scriptId"))) found = true;
            }
            Assert.assertTrue("listScripts should include content_test", found);

            // content of the active version (2)
            Map<String, Object> active = client.getScriptContent("content_test", null);
            Assert.assertEquals("2", active.get("version"));
            Assert.assertEquals(src2, active.get("content"));

            // content of a specific version (1)
            Map<String, Object> v1 = client.getScriptContent("content_test", "1");
            Assert.assertEquals(src1, v1.get("content"));

            // unknown version -> 404 -> IOException
            try {
                client.getScriptContent("content_test", "999");
                Assert.fail("expected an error for unknown version");
            } catch (IOException expected) {
                // expected
            }
        } finally {
            testServer.close();
        }
    }

    @Test
    public void outputPublishShouldBeTrackableWithSplitTokens() throws Exception {
        // Distinct publisher/client tokens: register needs the publisher token, submit/track the client token.
        TestServer testServer = createServer(null, "client-secret", "publisher-secret", null);
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, "client-secret", "publisher-secret", null);

            Map<String, Object> rule = new LinkedHashMap<String, Object>();
            rule.put("stream", "stdout");
            rule.put("pattern", "jobid:\\s*(\\S+)");
            rule.put("captureGroup", Integer.valueOf(1));
            rule.put("publishKey", "jobId");
            rule.put("firstOnly", Boolean.TRUE);
            List<Map<String, Object>> rules = new ArrayList<Map<String, Object>>();
            rules.add(rule);

            // register with a capture rule (publisher token); SHELL prints the id then lingers
            client.registerScript("published_job",
                "result = SHELL(\"echo jobid: ABC123; sleep 2\")\n", true, rules);

            // submit (client token) and wait for the published id to appear mid-run
            String runId = (String) client.submitRun("published_job", null, new LinkedHashMap<String, Object>()).get("runId");
            Object jobId = client.waitForPublished(runId, "jobId", 8000L);
            Assert.assertEquals("ABC123", jobId);
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldRequireBearerTokenWhenConfigured() throws Exception {
        TestServer testServer = createServer("secret-token");
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, "secret-token");
            client.registerScript("auth_result", "1",
                "result = {\"ok\": true}\n",
                "auth test", Arrays.asList("test"), true);

            assertStatus(testServer.baseUrl + "/api/client/runs", "GET", null, null, 401);

            Map<String, Object> created = client.submitRun("auth_result", null, new LinkedHashMap<String, Object>());
            String runId = (String) created.get("runId");
            Assert.assertNotNull(runId);

            Map<String, Object> detail = waitForRunStatus(testServer.baseUrl, runId, "COMPLETED", 8000L, "secret-token");
            @SuppressWarnings("unchecked")
            Map<String, Object> run = (Map<String, Object>) detail.get("run");
            Assert.assertEquals(Boolean.FALSE, run.get("hasExplicitReturn"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldRequireNamespaceSpecificTokensWhenConfigured() throws Exception {
        TestServer testServer = createServer(null, "client-secret", "publisher-secret", "admin-secret");
        try {
            assertStatus(testServer.baseUrl + "/api/client/runs", "GET", null, null, 401);
            assertStatus(testServer.baseUrl + "/api/publisher/scripts", "GET", null, null, 401);
            assertStatus(testServer.baseUrl + "/api/admin/runs", "GET", null, null, 401);

            assertStatus(testServer.baseUrl + "/api/client/runs", "GET", null, "publisher-secret", 401);
            assertStatus(testServer.baseUrl + "/api/publisher/scripts", "GET", null, "client-secret", 401);
            assertStatus(testServer.baseUrl + "/api/admin/runs", "GET", null, "client-secret", 401);

            TeeBoxClient upstreamClient = new TeeBoxClient(testServer.baseUrl, "client-secret", "publisher-secret", "admin-secret");
            Map<String, Object> registered = upstreamClient.registerScript(
                "secured_calc",
                "1",
                "return {\"ok\": true, \"sum\": a + b}\n",
                "secured",
                Arrays.asList("secure"),
                true
            );
            Assert.assertEquals("secured_calc", registered.get("scriptId"));

            Map<String, Object> props = new LinkedHashMap<String, Object>();
            props.put("a", Integer.valueOf(40));
            props.put("b", Integer.valueOf(2));
            String runId = (String) upstreamClient.submitRun("secured_calc", null, props).get("runId");
            upstreamClient.waitForRunTerminal(runId, 8000L);

            @SuppressWarnings("unchecked")
            Map<String, Object> resultData = (Map<String, Object>) upstreamClient.getRunResult(runId).get("resultData");
            Assert.assertEquals(42.0, ((Number) resultData.get("sum")).doubleValue(), 0.0);

            assertStatus(testServer.baseUrl + "/api/admin/runs/" + runId, "GET", null, "client-secret", 401);
            Map<String, Object> adminRun = getJsonMap(testServer.baseUrl + "/api/admin/runs/" + runId, 200, "admin-secret");
            @SuppressWarnings("unchecked")
            Map<String, Object> run = (Map<String, Object>) adminRun.get("run");
            Assert.assertEquals("secured_calc", run.get("scriptId"));

            assertStatus(testServer.baseUrl + "/api/runs", "GET", null, null, 404);
            assertStatus(testServer.baseUrl + "/api/tasks", "GET", null, null, 404);
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldSupportPublisherClientAndAdminNamespaces() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);

            Map<String, Object> registered = client.registerScript(
                "calc_sum",
                "1",
                "return {\"ok\": true, \"sum\": a + b}\n",
                "sum values",
                Arrays.asList("calc", "sum"),
                true
            );
            Assert.assertEquals("calc_sum", registered.get("scriptId"));
            Assert.assertEquals("1", registered.get("activeVersion"));

            List<Map<String, Object>> scripts = client.listScripts();
            Assert.assertEquals(1, scripts.size());

            Map<String, Object> props = new LinkedHashMap<String, Object>();
            props.put("a", Integer.valueOf(40));
            props.put("b", Integer.valueOf(2));

            Map<String, Object> submitted = client.submitRun("calc_sum", "1", props);
            String runId = (String) submitted.get("runId");
            Assert.assertNotNull(runId);

            Map<String, Object> status = client.waitForRunTerminal(runId, 8000L);
            Assert.assertEquals("COMPLETED", status.get("status"));

            Map<String, Object> result = client.getRunResult(runId);
            @SuppressWarnings("unchecked")
            Map<String, Object> resultData = (Map<String, Object>) result.get("resultData");
            Assert.assertEquals(42.0, ((Number) resultData.get("sum")).doubleValue(), 0.0);

            Map<String, Object> taskSummary = client.getRunTaskSummary(runId);
            Assert.assertEquals(0.0, ((Number) taskSummary.get("total")).doubleValue(), 0.0);

            Map<String, Object> adminRun = client.getAdminRun(runId);
            @SuppressWarnings("unchecked")
            Map<String, Object> adminRunData = (Map<String, Object>) adminRun.get("run");
            Assert.assertEquals("calc_sum", adminRunData.get("scriptId"));
            Assert.assertEquals("1", adminRunData.get("version"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldExposePlatformBuiltinsThroughRuns() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript(
                "platform_builtins",
                "1",
                "MKDIR(baseDir + \"/sub\")\n" +
                "WRITE_FILE(baseDir + \"/sub/test.txt\", \"line1\\nline2\\n\")\n" +
                "lines = READ_LINES(baseDir + \"/sub/test.txt\")\n" +
                "info = FILE_INFO(baseDir + \"/sub/test.txt\")\n" +
                "entries = LIST_DIR(baseDir + \"/sub\")\n" +
                "return {\n" +
                "  \"exists\": FILE_EXISTS(baseDir + \"/sub/test.txt\"),\n" +
                "  \"envType\": TYPE_OF(ENV(\"PATH\", \"\")),\n" +
                "  \"line1\": lines.value.1,\n" +
                "  \"line2\": lines.value.2,\n" +
                "  \"fileType\": info.value.type,\n" +
                "  \"entryCount\": LEN(entries.value)\n" +
                "}\n",
                "platform builtins test",
                Arrays.asList("test"),
                true
            );

            Map<String, Object> props = new LinkedHashMap<String, Object>();
            props.put("baseDir", new File(testServer.dataDir, "platform-builtins").getAbsolutePath());
            String runId = (String) client.submitRun("platform_builtins", null, props).get("runId");
            client.waitForRunTerminal(runId, 8000L);

            @SuppressWarnings("unchecked")
            Map<String, Object> resultData = (Map<String, Object>) client.getRunResult(runId).get("resultData");
            Assert.assertEquals(Boolean.TRUE, resultData.get("exists"));
            Assert.assertEquals("string", resultData.get("envType"));
            Assert.assertEquals("line1", resultData.get("line1"));
            Assert.assertEquals("line2", resultData.get("line2"));
            Assert.assertEquals("file", resultData.get("fileType"));
            Assert.assertEquals(1.0, ((Number) resultData.get("entryCount")).doubleValue(), 0.0);
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldListDirectoriesWithLinksAndPatterns() throws Exception {
        // Spec v0.27.0 (engine 0.36.0): TeeBox's provider lists like the CLI — a link that cannot be
        // followed is a "link" (it was an empty "file"), a directory has size 0 (it had its on-disk
        // size), patterns filter by name, and failures name a reason. Spec v0.28.0 (engine 0.37.0):
        // LIST_DIR_NAMES gives each entry's own type, so every link is a "link" there.
        TestServer testServer = createServer();
        try {
            File base = new File(testServer.dataDir, "list-dir");
            Assert.assertTrue(new File(base, "sub").mkdirs());
            Files.write(new File(base, "a.ice").toPath(), "aa".getBytes("UTF-8"));
            Files.write(new File(base, "b.txt").toPath(), "b".getBytes("UTF-8"));
            Files.write(new File(base, ".rc.txt").toPath(), "rc".getBytes("UTF-8"));
            try {
                Files.createSymbolicLink(new File(base, "broken").toPath(), Path.of("missing", "target"));
                Files.createSymbolicLink(new File(base, "to-a").toPath(), Path.of("a.ice"));
            } catch (UnsupportedOperationException | IOException e) {
                Assume.assumeNoException("symbolic links are not available here", e);
            }

            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript(
                "list_dir",
                "1",
                "return {\n" +
                "  \"entries\": UNWRAP(LIST_DIR(baseDir)),\n" +
                "  \"ice\": UNWRAP(LIST_DIR(baseDir, \"*.ice\")),\n" +
                "  \"names\": UNWRAP(LIST_DIR_NAMES(baseDir)),\n" +
                "  \"notIce\": UNWRAP(LIST_DIR_NAMES(baseDir, \"[!a]*\")),\n" +
                "  \"several\": UNWRAP(LIST_DIR_NAMES(baseDir, \"*.ice, *.txt; sub\")),\n" +
                "  \"missing\": LIST_DIR(baseDir + \"/nope\").value,\n" +
                "  \"emptyPattern\": LIST_DIR_NAMES(baseDir, \"\").value,\n" +
                "  \"emptyOne\": LIST_DIR(baseDir, \"*.ice,\").value,\n" +
                "  \"dirs\": UNWRAP(LIST_DIR_NAMES(baseDir, {\"type\": \"dir\"})),\n" +
                "  \"files\": UNWRAP(LIST_DIR(baseDir, \"*\", {\"type\": \"file\", \"hidden\": true})),\n" +
                "  \"unknownType\": LIST_DIR(baseDir, \"*\", {\"type\": \"folder\"}).value\n" +
                "}\n",
                "list dir test",
                Arrays.asList("test"),
                true
            );
            Map<String, Object> props = new LinkedHashMap<String, Object>();
            props.put("baseDir", base.getAbsolutePath());

            String runId = (String) client.submitRun("list_dir", null, props).get("runId");
            Assert.assertEquals("COMPLETED", client.waitForRunTerminal(runId, 8000L).get("status"));
            @SuppressWarnings("unchecked")
            Map<String, Object> resultData = (Map<String, Object>) client.getRunResult(runId).get("resultData");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> entries = (List<Map<String, Object>>) resultData.get("entries");
            List<String> listed = new ArrayList<String>();
            for (Map<String, Object> e : entries) {
                listed.add(e.get("name") + " " + e.get("type") + " " + ((Number) e.get("size")).intValue());
            }
            Assert.assertEquals(Arrays.asList("a.ice file 2", "b.txt file 1", "broken link 0", "sub dir 0", "to-a file 2"),
                    listed);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> ice = (List<Map<String, Object>>) resultData.get("ice");
            Assert.assertEquals(1, ice.size());
            Assert.assertEquals("a.ice", ice.get(0).get("name"));
            Assert.assertEquals(Arrays.asList("a.ice file", "b.txt file", "broken link", "sub dir", "to-a link"),
                    nameTypes(resultData.get("names")));
            Assert.assertEquals(Arrays.asList("b.txt file", "broken link", "sub dir", "to-a link"),
                    nameTypes(resultData.get("notIce")));
            Assert.assertEquals("No such file or directory: " + new File(base, "nope").getAbsolutePath(),
                    resultData.get("missing"));
            Assert.assertEquals("LIST_DIR_NAMES() pattern must not be empty", resultData.get("emptyPattern"));
            // spec v0.42.0: several patterns in one, separated by , or ;
            Assert.assertEquals(Arrays.asList("a.ice file", "b.txt file", "sub dir"),
                    nameTypes(resultData.get("several")));
            Assert.assertEquals("LIST_DIR() pattern holds an empty pattern: *.ice,", resultData.get("emptyOne"));
            // spec v0.46.0: options pick types and hidden entries, which the listings above leave out
            Assert.assertEquals(Arrays.asList("sub dir"), nameTypes(resultData.get("dirs")));
            Assert.assertEquals(Arrays.asList(".rc.txt file", "a.ice file", "b.txt file", "to-a file"),
                    nameTypes(resultData.get("files")));
            Assert.assertEquals("LIST_DIR() unsupported type 'folder' (use file, dir or link)",
                    resultData.get("unknownType"));
        } finally {
            testServer.close();
        }
    }

    /** LIST_DIR / LIST_DIR_NAMES entries as "name type" strings. */
    @SuppressWarnings("unchecked")
    private static List<String> nameTypes(Object entries) {
        List<String> out = new ArrayList<String>();
        for (Map<String, Object> e : (List<Map<String, Object>>) entries) {
            out.add(e.get("name") + " " + e.get("type"));
        }
        return out;
    }

    @Test
    public void serverShouldReturnRegexMatchObjects() throws Exception {
        // Spec v0.29.0 (engine 0.38.0): REGEX_FIND returns a match object {match, position, groups,
        // named} and REGEX_FIND_ALL an array of them; a run's result carries them as JSON.
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript(
                "regex",
                "1",
                "return {\n" +
                "  \"first\": REGEX_FIND(\"id=42, id=7\", \"id=(?<n>[0-9]+)\"),\n" +
                "  \"all\": REGEX_FIND_ALL(\"id=42, id=7\", \"id=([0-9]+)(x)?\"),\n" +
                "  \"none\": REGEX_FIND_ALL(\"abc\", \"[0-9]\")\n" +
                "}\n",
                "regex test",
                Arrays.asList("test"),
                true
            );
            String runId = (String) client.submitRun("regex", null, new LinkedHashMap<String, Object>()).get("runId");
            Assert.assertEquals("COMPLETED", client.waitForRunTerminal(runId, 8000L).get("status"));
            @SuppressWarnings("unchecked")
            Map<String, Object> resultData = (Map<String, Object>) client.getRunResult(runId).get("resultData");
            @SuppressWarnings("unchecked")
            Map<String, Object> first = (Map<String, Object>) resultData.get("first");
            Assert.assertEquals("id=42", first.get("match"));
            Assert.assertEquals(1, ((Number) first.get("position")).intValue());
            Assert.assertEquals(Arrays.asList("42"), first.get("groups"));
            Map<String, Object> named = new LinkedHashMap<String, Object>();
            named.put("n", "42");
            Assert.assertEquals(named, first.get("named"));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> all = (List<Map<String, Object>>) resultData.get("all");
            Assert.assertEquals(2, all.size());
            Assert.assertEquals("id=7", all.get(1).get("match"));
            Assert.assertEquals(8, ((Number) all.get(1).get("position")).intValue());
            // a group that took no part in the match is {}
            Assert.assertEquals(Arrays.asList("7", new LinkedHashMap<String, Object>()), all.get(1).get("groups"));
            Assert.assertEquals(new ArrayList<Object>(), resultData.get("none"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldReadDataThatMayNotBeThere() throws Exception {
        // Spec v0.38.0 (engine 0.50.0): HAS_KEY follows keys into nested data, and GET reads the same
        // way and returns a Result, so `otherwise` says what to use when a step is not there. An
        // object comes back whole.
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript(
                "nested",
                "1",
                "a = {\"b\": {\"c\": 1}, \"users\": [{\"name\": \"Alice\"}]}\n" +
                "d = GET(a, \"b\", \"c\", \"d\") otherwise 0\n" +
                "b = GET(a, \"b\") otherwise {}\n" +
                "missing = GET(a, \"users\", 2, \"name\")\n" +
                "return {\n" +
                "  \"has\": HAS_KEY(a, \"users\", 1, \"name\"),\n" +
                "  \"hasNot\": HAS_KEY(a, \"b\", \"c\", \"d\"),\n" +
                "  \"fallback\": d,\n" +
                "  \"object\": b,\n" +
                "  \"name\": GET(a, \"users\", 1, \"name\").value,\n" +
                "  \"missingOk\": missing.ok,\n" +
                "  \"missing\": missing.value\n" +
                "}\n",
                "nested data test",
                Arrays.asList("test"),
                true
            );
            String runId = (String) client.submitRun("nested", null, new LinkedHashMap<String, Object>()).get("runId");
            Assert.assertEquals("COMPLETED", client.waitForRunTerminal(runId, 8000L).get("status"));
            @SuppressWarnings("unchecked")
            Map<String, Object> resultData = (Map<String, Object>) client.getRunResult(runId).get("resultData");
            Assert.assertEquals(Boolean.TRUE, resultData.get("has"));
            Assert.assertEquals(Boolean.FALSE, resultData.get("hasNot"));
            Assert.assertEquals(0, ((Number) resultData.get("fallback")).intValue());
            Map<?, ?> object = (Map<?, ?>) resultData.get("object");
            Assert.assertEquals(1, object.size());
            Assert.assertEquals(1, ((Number) object.get("c")).intValue());
            Assert.assertEquals("Alice", resultData.get("name"));
            Assert.assertEquals(Boolean.FALSE, resultData.get("missingOk"));
            Assert.assertEquals("GET() users.2 does not exist", resultData.get("missing"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldStopAThreadAndKillItsCommand() throws Exception {
        // Spec v0.39.0 (engine 0.51.0): STOP_THREAD ends another thread of the block. Its SHELL
        // command is killed, its function's `onstop` block runs, and what the block returns is
        // the entry's value; the run goes on and completes. The thread list shows it STOPPED.
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript(
                "stopper",
                "1",
                "function job() do\n" +
                "    r = SHELL(\"sleep 30\")\n" +
                "    onstop do\n" +
                "        return \"cleaned up\"\n" +
                "    end\n" +
                "end\n" +
                "function boss() do\n" +
                "    SLEEP(300)\n" +
                "    STOP_THREAD(\"job\")\n" +
                "    return \"boss\"\n" +
                "end\n" +
                "t0 = MILTIME()\n" +
                "multi r do\n" +
                "    thread job: job()\n" +
                "    thread boss: boss()\n" +
                "end\n" +
                "return {\"status\": r.job.status, \"value\": r.job.value, \"fast\": MILTIME() - t0 < 10000}\n",
                "stop thread test",
                Arrays.asList("test"),
                true
            );
            String runId = (String) client.submitRun("stopper", null, new LinkedHashMap<String, Object>()).get("runId");
            Assert.assertEquals("COMPLETED", client.waitForRunTerminal(runId, 15000L).get("status"));
            @SuppressWarnings("unchecked")
            Map<String, Object> resultData = (Map<String, Object>) client.getRunResult(runId).get("resultData");
            Assert.assertEquals("stopped", resultData.get("status"));
            Assert.assertEquals("cleaned up", resultData.get("value"));
            Assert.assertEquals("the command was killed, not waited for", Boolean.TRUE, resultData.get("fast"));

            Map<String, String> states = new LinkedHashMap<String, String>();
            for (Map<String, Object> thread : getJsonList(testServer.baseUrl + "/api/admin/runs/" + runId + "/threads", 200)) {
                if (thread.get("resultKeyName") != null) {
                    states.put((String) thread.get("resultKeyName"), (String) thread.get("state"));
                }
            }
            Assert.assertEquals("STOPPED", states.get("job"));
            Assert.assertEquals("COMPLETED", states.get("boss"));
            List<Map<String, Object>> tasks = getJsonList(testServer.baseUrl + "/api/admin/runs/" + runId + "/tasks", 200);
            Assert.assertEquals(1, tasks.size());
            Assert.assertEquals(Boolean.FALSE, tasks.get(0).get("alive"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void saveRefusesAScriptEveryRuntimeRefuses() throws Exception {
        // Spec v0.40.0 (engine 0.52.0): the save validation runs the language's load-time rules
        // after the parser, so the API refuses a script that no runtime would start — here a
        // misplaced `onerror` — as the editor pre-check already did; the two-word form of
        // v0.37.0–v0.39.0 is a syntax error.
        TestServer testServer = createServer();
        try {
            String base = testServer.baseUrl;
            Map<String, Object> misplaced = new LinkedHashMap<String, Object>();
            misplaced.put("content", "PRINT(1)\nonerror e do\nend\n");
            Map<String, Object> body = gson.fromJson(
                postJsonError(base + "/api/publisher/scripts/misplaced/versions", misplaced, 400), mapType);
            String refused = String.valueOf(body.get("error"));
            Assert.assertTrue(refused, refused.contains("Line 2:1 - 'onerror' must come right after the imports"));

            Map<String, Object> twoWords = new LinkedHashMap<String, Object>();
            twoWords.put("content", "on error do\n    PRINT(1)\nend\n");
            postJsonError(base + "/api/publisher/scripts/twowords/versions", twoWords, 400);

            Map<String, Object> placed = new LinkedHashMap<String, Object>();
            placed.put("content", "onerror e do\n    PRINT(e.message)\nend\nPRINT(1)\n");
            postJson(base + "/api/publisher/scripts/placed/versions", placed, 201);
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldShowEachThreadsProgress() throws Exception {
        // Spec v0.45.0 (engine 0.60.0): PROGRESS(value) says how far a thread has come. The thread
        // list and the run page show it while the thread runs and after it has ended — a worker's
        // own, and the main thread's, which here the monitor of the block it runs gives for it.
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript(
                "progress",
                "1",
                "function work(n) do\n" +
                "    PROGRESS(n + \" started\")\n" +
                "    SLEEP(1500)\n" +
                "    PROGRESS({\"n\": n, \"done\": true})\n" +
                "    return n\n" +
                "end\n" +
                "function quiet() do\n" +
                "    return 0\n" +
                "end\n" +
                "PROGRESS(\"starting\")\n" +
                "multi r do\n" +
                "    thread a: work(1)\n" +
                "    thread b: work(2)\n" +
                "    thread q: quiet()\n" +
                "monitor 100\n" +
                "    ended = 0\n" +
                "    loop k, e in r do\n" +
                "        if e.status != \"running\" then\n" +
                "            ended = ended + 1\n" +
                "        end\n" +
                "    end\n" +
                "    PROGRESS(ended + \" of \" + LEN(r) + \" ended\")\n" +
                "end\n" +
                "return r.a.value + r.b.value\n",
                "thread progress test",
                Arrays.asList("test"),
                true
            );
            String runId = (String) client.submitRun("progress", null, new LinkedHashMap<String, Object>()).get("runId");
            String base = testServer.baseUrl;

            // While a and b sleep: their own progress, and the main thread's from the monitor.
            Map<String, String> running = new LinkedHashMap<String, String>();
            long deadline = System.currentTimeMillis() + 10000L;
            while (System.currentTimeMillis() < deadline) {
                running = threadProgress(base, runId);
                if ("1 started".equals(running.get("a")) && "1 of 3 ended".equals(running.get("main"))) {
                    break;
                }
                Thread.sleep(20);
            }
            Assert.assertEquals("1 started", running.get("a"));
            Assert.assertEquals("2 started", running.get("b"));
            Assert.assertEquals("1 of 3 ended", running.get("main"));
            Assert.assertFalse("a thread that gave none has none", running.containsKey("q"));
            String page = getHtml(base + "/admin/runs/" + runId, 200);
            Assert.assertTrue(page.contains("<th>Progress</th>"));
            Assert.assertTrue(page.contains("<td>1 started</td>"));
            Assert.assertTrue(page.contains("<td>1 of 3 ended</td>"));

            // After the run: each thread's last progress stays with it.
            Assert.assertEquals("COMPLETED", client.waitForRunTerminal(runId, 15000L).get("status"));
            Map<String, String> ended = threadProgress(base, runId);
            Assert.assertEquals("{ \"n\": 1, \"done\": true }", ended.get("a"));
            Assert.assertEquals("{ \"n\": 2, \"done\": true }", ended.get("b"));
            Assert.assertEquals("3 of 3 ended", ended.get("main"));
            Assert.assertFalse(ended.containsKey("q"));
            Assert.assertTrue(getHtml(base + "/admin/runs/" + runId, 200).contains("<td>3 of 3 ended</td>"));
            Assert.assertEquals(3.0, ((Number) client.getRunResult(runId).get("resultData")).doubleValue(), 0.0);
        } finally {
            testServer.close();
        }
    }

    /** Each thread's progress as the thread list gives it, by result key ("main" for thread 0); none, no entry. */
    private Map<String, String> threadProgress(String base, String runId) throws IOException {
        Map<String, String> progress = new LinkedHashMap<String, String>();
        for (Map<String, Object> thread : getJsonList(base + "/api/admin/runs/" + runId + "/threads", 200)) {
            String key = thread.get("resultKeyName") != null ? (String) thread.get("resultKeyName") : (String) thread.get("name");
            if (thread.get("progress") != null) {
                progress.put(key, (String) thread.get("progress"));
            }
        }
        return progress;
    }

    @Test
    public void serverShouldStopOrKillOneThreadFromTheThreadTable() throws Exception {
        // Spec v0.39.0 (engine 0.51.0): the run page's thread table stops or kills one multi
        // worker, as the script's STOP_THREAD/KILL_THREAD would — Stop after its `onstop` block,
        // Kill without it — and the run goes on and completes. The main thread has no buttons.
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript(
                "threads",
                "1",
                "function w(name) do\n" +
                "    SLEEP(20000)\n" +
                "    onstop do\n" +
                "        return name + \" cleaned up\"\n" +
                "    end\n" +
                "end\n" +
                "multi r do\n" +
                "    thread a: w(\"a\")\n" +
                "    thread b: w(\"b\")\n" +
                "end\n" +
                "return {\"a\": r.a.status, \"av\": r.a.value, \"b\": r.b.status, \"bv\": r.b.value}\n",
                "thread table test",
                Arrays.asList("test"),
                true
            );
            String runId = (String) client.submitRun("threads", null, new LinkedHashMap<String, Object>()).get("runId");
            String base = testServer.baseUrl;
            Map<String, Integer> ids = new LinkedHashMap<String, Integer>();
            long deadline = System.currentTimeMillis() + 10000L;
            while (ids.size() < 2 && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
                ids.clear();
                for (Map<String, Object> thread : getJsonList(base + "/api/admin/runs/" + runId + "/threads", 200)) {
                    if (thread.get("resultKeyName") != null) {
                        ids.put((String) thread.get("resultKeyName"), Integer.valueOf(((Number) thread.get("threadId")).intValue()));
                    }
                }
            }
            Thread.sleep(300);   // both workers are in their SLEEP: a stop runs the `onstop` block
            int a = ids.get("a").intValue();
            int b = ids.get("b").intValue();

            String page = getHtml(base + "/admin/runs/" + runId, 200);
            Assert.assertTrue(page.contains("action='/admin/runs/" + runId + "/threads/" + a + "/stop'"));
            Assert.assertTrue(page.contains("action='/admin/runs/" + runId + "/threads/" + b + "/kill'"));
            Assert.assertFalse("the main thread has no buttons", page.contains("/threads/0/"));

            assertStatus(base + "/api/admin/runs/" + runId + "/threads/0/stop", "POST", null, null, 409);
            assertStatus(base + "/api/admin/runs/" + runId + "/threads/999/stop", "POST", null, null, 404);
            assertStatus(base + "/api/admin/runs/no-such-run/threads/1/stop", "POST", null, null, 404);
            assertStatus(base + "/admin/runs/" + runId + "/threads/" + a + "/stop", "GET", null, null, 405);

            Map<String, Object> stopped = postJson(base + "/api/admin/runs/" + runId + "/threads/" + a + "/stop",
                new LinkedHashMap<String, Object>(), 202);
            Assert.assertEquals("stop", stopped.get("action"));
            String location = postExpectingRedirect(base + "/admin/runs/" + runId + "/threads/" + b + "/kill");
            Assert.assertEquals("/admin/runs/" + runId + "?threadKill=" + b, location);
            Assert.assertTrue(getHtml(base + location, 200).contains("Kill requested for thread #" + b));

            Assert.assertEquals("COMPLETED", client.waitForRunTerminal(runId, 15000L).get("status"));
            @SuppressWarnings("unchecked")
            Map<String, Object> resultData = (Map<String, Object>) client.getRunResult(runId).get("resultData");
            Assert.assertEquals("stopped", resultData.get("a"));
            Assert.assertEquals("a cleaned up", resultData.get("av"));
            Assert.assertEquals("stopped", resultData.get("b"));
            Assert.assertEquals("a killed entry holds the stop's message", "Stopped by the host", resultData.get("bv"));

            assertStatus(base + "/api/admin/runs/" + runId + "/threads/" + a + "/stop", "POST", null, null, 409);
            Assert.assertFalse("no buttons once the run has ended",
                getHtml(base + "/admin/runs/" + runId, 200).contains("/threads/" + a + "/stop"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldKeepPrintfLinesAndRoundToDigits() throws Exception {
        // Spec v0.30.0 (engine 0.39.0): PRINTF writes one line to the run's stdout, as PRINT does;
        // FORMAT returns that text; ROUND/TRUNC with digits round the digits PRINT shows. Spec
        // v0.31.0 (engine 0.40.0): placeholders hold number patterns, TEXT writes one number, and
        // ALIGN_* pad to screen columns, a Hangul syllable taking two.
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript(
                "format",
                "1",
                "PRINTF(\"{}|{}|\", ALIGN_LEFT(\"합계\", 6), ALIGN_RIGHT(TEXT(1234.5, \"#,##0.00\"), 9))\n" +
                "PRINTF(\"{0.0%} {000}\", 0.4567, 7)\n" +
                "PRINT(\"after\")\n" +
                "return {\n" +
                "  \"text\": FORMAT(\"{#,##0.00}\", 1234567.891),\n" +
                "  \"round\": ROUND(2.675, 2),\n" +
                "  \"trunc\": TRUNC(-3.48, 1),\n" +
                "  \"tie\": ROUND(-2.5)\n" +
                "}\n",
                "format test",
                Arrays.asList("test"),
                true
            );
            String runId = (String) client.submitRun("format", null, new LinkedHashMap<String, Object>()).get("runId");
            Assert.assertEquals("COMPLETED", client.waitForRunTerminal(runId, 8000L).get("status"));
            Map<String, Object> stdout = getJsonMap(testServer.baseUrl + "/api/client/runs/" + runId + "/stdout", 200);
            Assert.assertEquals(Arrays.asList("합계  | 1,234.50|", "45.7% 007", "after"), stdout.get("lines"));
            @SuppressWarnings("unchecked")
            Map<String, Object> resultData = (Map<String, Object>) client.getRunResult(runId).get("resultData");
            Assert.assertEquals("1,234,567.89", resultData.get("text"));
            Assert.assertEquals(2.68, ((Number) resultData.get("round")).doubleValue(), 0.0);
            Assert.assertEquals(-3.4, ((Number) resultData.get("trunc")).doubleValue(), 0.0);
            Assert.assertEquals(-3, ((Number) resultData.get("tie")).intValue());
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldFailRunWhoseResultJsonCannotRepresent() throws Exception {
        // JSON has no Infinity or NaN, which arithmetic past the double range produced (CEIL with
        // digits -308 included); such a result failed the run with a message naming the number and
        // where it was (ScriptExecutor still checks). Since spec v0.36.0 (engine 0.45.0) a script
        // cannot make one: the arithmetic fails the run. Either way the failure is saved (the run
        // file used to stay RUNNING) and the result endpoint answers 200 with it (it used to answer
        // 400).
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            String[][] cases = {
                { "nonfinite_top", "return CEIL(TO_NUMBER(\"1.7976931348623157e308\"), -308)\n",
                  "Runtime Error at line 1:8: Number overflow: the result is too large to represent" },   // at the call (engine 0.46.0)
                { "nonfinite_nested", "big = TO_NUMBER(\"1e308\") * 10\n"
                      + "return {\"ok\": 1, \"list\": [1, big - big], \"later\": -big}\n",
                  "Runtime Error at line 1:7: Number overflow: the result is too large to represent" },
            };
            for (String[] c : cases) {
                client.registerScript(c[0], "1", c[1], "non-finite result", Arrays.asList("test"), true);
                String runId = (String) client.submitRun(c[0], null, new LinkedHashMap<String, Object>()).get("runId");
                Assert.assertEquals(c[0], "FAILED", client.waitForRunTerminal(runId, 8000L).get("status"));
                Map<String, Object> result = getJsonMap(testServer.baseUrl + "/api/client/runs/" + runId + "/result", 200);
                Assert.assertEquals(c[0], c[2], result.get("errorMessage"));
                Assert.assertNull(c[0] + " keeps no result", result.get("resultData"));
                @SuppressWarnings("unchecked")
                Map<String, Object> envelope = (Map<String, Object>) result.get("result");
                Assert.assertEquals(c[0], Boolean.FALSE, envelope.get("ok"));
                Assert.assertEquals(c[0], c[2], envelope.get("value"));
                String runJson = new String(Files.readAllBytes(
                    new File(new File(testServer.dataDir, "runs"), runId + ".json").toPath()), "UTF-8");
                Assert.assertTrue(c[0] + " saved as FAILED, got: " + firstStatus(runJson),
                    runJson.contains("\"status\": \"FAILED\""));
            }
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldRefuseRunPropsJsonCannotRepresent() throws Exception {
        // An input number past the double range (1e999) reads as Infinity, which JSON has no form
        // for. Such a run could not be saved: the client used to get Gson's message while the run
        // stayed QUEUED in memory and a partial .json.tmp stayed on disk. Now the request is refused
        // before a run exists.
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("echo_props", "1", "return x\n", "props echo", Arrays.asList("test"), true);
            String url = testServer.baseUrl + "/api/client/scripts/echo_props/runs";
            Map<String, Object> refused = postRawJson(url, "{\"props\": {\"x\": [1, -1e999]}}", 400);
            Assert.assertEquals("props.x.2 is -Infinity (a number out of range), which JSON cannot represent",
                refused.get("error"));
            Assert.assertTrue("no run is listed", getJsonList(testServer.baseUrl + "/api/client/runs", 200).isEmpty());
            String[] files = new File(testServer.dataDir, "runs").list();
            Assert.assertTrue("no run file is left: " + Arrays.toString(files), files == null || files.length == 0);
            // the largest double is a number like any other
            Map<String, Object> accepted = postRawJson(url, "{\"props\": {\"x\": 1.7976931348623157e308}}", 202);
            Assert.assertEquals("COMPLETED", client.waitForRunTerminal((String) accepted.get("runId"), 8000L).get("status"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldTreatNumbersPast32BitsAsIntegers() throws Exception {
        // Spec v0.33.0 (engine 0.42.0): integers run to ±9,007,199,254,740,991, so sizes past
        // 2 GiB add up from 0. Whole input numbers inside the range are integers, one past it the
        // nearest decimal, and a result's integers are written as integers, where a Double past 32
        // bits used to come out as 3.301534883328E12.
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("sizes", "1",
                "total = 0\n" +
                "loop s in sizes do\n" +
                "    total = total + s\n" +
                "end\n" +
                "return {\"total\": total, \"next\": total + 1, \"tb\": 1024 * 1024 * 1024 * 1024, \"big\": big + 1}\n",
                "integers past 32 bits", Arrays.asList("test"), true);
            Map<String, Object> accepted = postRawJson(testServer.baseUrl + "/api/client/scripts/sizes/runs",
                "{\"props\": {\"sizes\": [1500000000, 1500000000, 3298534883328], \"big\": 9007199254740993}}", 202);
            String runId = (String) accepted.get("runId");
            Assert.assertEquals("COMPLETED", client.waitForRunTerminal(runId, 8000L).get("status"));
            String json = getHtml(testServer.baseUrl + "/api/client/runs/" + runId + "/result", 200);
            Assert.assertTrue(json, json.matches("(?s).*\"total\":\\s*3301534883328[,}\\s].*"));
            Assert.assertTrue(json, json.matches("(?s).*\"next\":\\s*3301534883329[,}\\s].*"));
            Assert.assertTrue(json, json.matches("(?s).*\"tb\":\\s*1099511627776[,}\\s].*"));
            Map<String, Object> body = gson.fromJson(json, mapType);
            @SuppressWarnings("unchecked")
            Map<String, Object> resultData = (Map<String, Object>) body.get("resultData");
            Assert.assertEquals(9007199254740992.0, ((Number) resultData.get("big")).doubleValue(), 0.0);
            String runJson = new String(Files.readAllBytes(
                new File(new File(testServer.dataDir, "runs"), runId + ".json").toPath()), "UTF-8");
            Assert.assertTrue(runJson, runJson.matches("(?s).*\"total\":\\s*3301534883328[,}\\s].*"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldReadAndWriteFilesInAnotherEncoding() throws Exception {
        // Spec v0.43.0 (engine 0.57.0): the text file built-ins take the file's encoding as their
        // last argument. Through TeeBox's provider the bytes on disk are the encoding's, a file that
        // is not valid in the encoding named is an error Result naming the line, and a character the
        // encoding has no bytes for writes nothing.
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript(
                "file_encodings",
                "1",
                "MKDIR(baseDir)\n" +
                "f = baseDir + \"/legacy.txt\"\n" +
                "text = \"한글 ABC\\r\\n둘째 줄\\n\"\n" +
                "written = WRITE_FILE(f, text, \"EUC-KR\")\n" +
                "lines = []\n" +
                "loop line in FILE_LINES(f, \"EUC-KR\") do\n" +
                "    lines = PUSH(lines, line)\n" +
                "end\n" +
                "appended = APPEND_FILE(f, \"똠\\n\", \"CP949\")\n" +
                "return {\n" +
                "  \"written\": written.ok and appended.ok,\n" +
                "  \"size\": UNWRAP(FILE_INFO(f)).size,\n" +
                "  \"same\": UNWRAP(READ_FILE(f, \"cp949\")) == text + \"똠\\n\",\n" +
                "  \"lines\": lines,\n" +
                "  \"window\": UNWRAP(READ_LINES(f, 3, \"MS949\")),\n" +
                "  \"notEucKr\": READ_FILE(f, \"EUC-KR\").value,\n" +
                "  \"notInEncoding\": WRITE_FILE(f, \"a😀\", \"EUC-KR\").value,\n" +
                "  \"unsupported\": READ_LINES(f, \"UTF-16\").value,\n" +
                "  \"notInTheList\": [READ_FILE(f, \"Shift_JIS\").value, READ_FILE(f, \"euckr\").value],\n" +
                "  \"latin1\": LEN(UNWRAP(READ_FILE(f, \"ISO-8859-1\")))\n" +
                "}\n",
                "file encodings test",
                Arrays.asList("test"),
                true
            );
            File base = new File(testServer.dataDir, "file-encodings");
            Map<String, Object> props = new LinkedHashMap<String, Object>();
            props.put("baseDir", base.getAbsolutePath());

            String runId = (String) client.submitRun("file_encodings", null, props).get("runId");
            Assert.assertEquals("COMPLETED", client.waitForRunTerminal(runId, 8000L).get("status"));
            @SuppressWarnings("unchecked")
            Map<String, Object> resultData = (Map<String, Object>) client.getRunResult(runId).get("resultData");
            String legacy = new File(base, "legacy.txt").getAbsolutePath();
            Assert.assertEquals(Boolean.TRUE, resultData.get("written"));
            Assert.assertEquals(21.0, ((Number) resultData.get("size")).doubleValue(), 0.0);
            Assert.assertEquals(Boolean.TRUE, resultData.get("same"));
            Assert.assertEquals(Arrays.asList("한글 ABC", "둘째 줄"), resultData.get("lines"));
            Assert.assertEquals(Arrays.asList("똠"), resultData.get("window"));
            Assert.assertEquals("READ_FILE() cannot read '" + legacy + "': line 3 is not valid EUC-KR",
                    resultData.get("notEucKr"));
            Assert.assertEquals("WRITE_FILE() cannot write '" + legacy + "': '😀' (U+1F600) is not in EUC-KR",
                    resultData.get("notInEncoding"));
            Assert.assertEquals("READ_LINES() unsupported encoding 'UTF-16'", resultData.get("unsupported"));
            // Spec v0.44.0 (engine 0.59.0): the list is closed — a charset the JDK has, and a JDK
            // alias of one of the six, are not encodings of the language.
            Assert.assertEquals(Arrays.asList("READ_FILE() unsupported encoding 'Shift_JIS'",
                    "READ_FILE() unsupported encoding 'euckr'"), resultData.get("notInTheList"));
            Assert.assertEquals(21.0, ((Number) resultData.get("latin1")).doubleValue(), 0.0);

            // The bytes are the encoding's, and the write that failed left the file as it was.
            java.io.ByteArrayOutputStream expected = new java.io.ByteArrayOutputStream();
            expected.write("한글 ABC\r\n둘째 줄\n".getBytes(java.nio.charset.Charset.forName("EUC-KR")));
            expected.write("똠\n".getBytes(java.nio.charset.Charset.forName("x-windows-949")));
            Assert.assertArrayEquals(expected.toByteArray(),
                    java.nio.file.Files.readAllBytes(new File(base, "legacy.txt").toPath()));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldReadUtf8StrictlyAndReadFileAsItIs() throws Exception {
        // Engine 0.57.0 (spec v0.43.0): without an encoding a file is UTF-8, read as the spec has it.
        // Until then TeeBox's provider put U+FFFD in place of bytes that are not valid UTF-8 and the
        // read succeeded, and READ_FILE came back put together from the lines — "\r\n" as "\n", and
        // without the final line terminator.
        TestServer testServer = createServer();
        try {
            File base = new File(testServer.dataDir, "utf8-files");
            Assert.assertTrue(base.mkdirs());
            java.nio.file.Files.write(new File(base, "crlf.txt").toPath(),
                    "a\r\nb\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            java.nio.file.Files.write(new File(base, "version.txt").toPath(),
                    "v1.2.3\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            java.io.ByteArrayOutputStream legacy = new java.io.ByteArrayOutputStream();
            legacy.write("name\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            legacy.write("한글\n".getBytes(java.nio.charset.Charset.forName("x-windows-949")));
            java.nio.file.Files.write(new File(base, "legacy.txt").toPath(), legacy.toByteArray());

            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript(
                "utf8_files",
                "1",
                "copied = WRITE_FILE(baseDir + \"/copy.txt\", UNWRAP(READ_FILE(baseDir + \"/crlf.txt\")))\n" +
                "return {\n" +
                "  \"crlf\": UNWRAP(READ_FILE(baseDir + \"/crlf.txt\")) == \"a\\r\\nb\\r\\n\",\n" +
                "  \"version\": UNWRAP(READ_FILE(baseDir + \"/version.txt\")),\n" +
                "  \"trimmed\": TRIM(UNWRAP(READ_FILE(baseDir + \"/version.txt\"))),\n" +
                "  \"lines\": UNWRAP(READ_LINES(baseDir + \"/crlf.txt\")),\n" +
                "  \"copied\": copied.ok,\n" +
                "  \"legacyFile\": READ_FILE(baseDir + \"/legacy.txt\").value,\n" +
                "  \"legacyLines\": READ_LINES(baseDir + \"/legacy.txt\").value,\n" +
                "  \"legacyJson\": READ_JSON_FILE(baseDir + \"/legacy.txt\").value,\n" +
                "  \"firstLine\": UNWRAP(READ_LINES(baseDir + \"/legacy.txt\", 1, 1)),\n" +
                "  \"named\": UNWRAP(READ_LINES(baseDir + \"/legacy.txt\", \"CP949\"))\n" +
                "}\n",
                "utf-8 files test",
                Arrays.asList("test"),
                true
            );
            Map<String, Object> props = new LinkedHashMap<String, Object>();
            props.put("baseDir", base.getAbsolutePath());

            String runId = (String) client.submitRun("utf8_files", null, props).get("runId");
            Assert.assertEquals("COMPLETED", client.waitForRunTerminal(runId, 8000L).get("status"));
            @SuppressWarnings("unchecked")
            Map<String, Object> resultData = (Map<String, Object>) client.getRunResult(runId).get("resultData");
            String legacyPath = new File(base, "legacy.txt").getAbsolutePath();
            Assert.assertEquals(Boolean.TRUE, resultData.get("crlf"));
            Assert.assertEquals("v1.2.3\n", resultData.get("version"));
            Assert.assertEquals("v1.2.3", resultData.get("trimmed"));
            Assert.assertEquals(Arrays.asList("a", "b"), resultData.get("lines"));
            Assert.assertEquals(Boolean.TRUE, resultData.get("copied"));
            Assert.assertArrayEquals(java.nio.file.Files.readAllBytes(new File(base, "crlf.txt").toPath()),
                    java.nio.file.Files.readAllBytes(new File(base, "copy.txt").toPath()));
            Assert.assertEquals("READ_FILE() cannot read '" + legacyPath + "': line 2 is not valid UTF-8",
                    resultData.get("legacyFile"));
            Assert.assertEquals("READ_LINES() cannot read '" + legacyPath + "': line 2 is not valid UTF-8",
                    resultData.get("legacyLines"));
            Assert.assertEquals("READ_JSON_FILE() cannot read '" + legacyPath + "': line 2 is not valid UTF-8",
                    resultData.get("legacyJson"));
            Assert.assertEquals(Arrays.asList("name"), resultData.get("firstLine"));   // only the lines it returns
            Assert.assertEquals(Arrays.asList("name", "한글"), resultData.get("named"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldReadFileLinesArraysThroughRuns() throws Exception {
        // Spec v0.26.0 (engine 0.35.0): FILE_LINES(path) is an ordinary array the engine reads as it
        // is used — a loop streams the file, LEN counts it — and the host boundary (an explicit
        // return, or the final `result` global that ScriptExecutor deep-copies) gets a plain array.
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript(
                "file_lines",
                "1",
                "MKDIR(baseDir)\n" +
                "WRITE_LINES(baseDir + \"/rows.csv\", [\"name,age\", \"Alice,30\", \"Bob,25\"])\n" +
                "rows = FILE_LINES(baseDir + \"/rows.csv\")\n" +
                "names = []\n" +
                "loop n, line in rows do\n" +
                "    if n == 1 then continue end\n" +
                "    names = PUSH(names, SPLIT(line, \",\").1)\n" +
                "end\n" +
                "return {\n" +
                "  \"type\": TYPE_OF(rows),\n" +
                "  \"count\": LEN(rows),\n" +
                "  \"names\": names,\n" +
                "  \"rows\": rows\n" +
                "}\n",
                "file lines test",
                Arrays.asList("test"),
                true
            );
            client.registerScript(
                "file_lines_result",
                "1",
                "WRITE_LINES(baseDir + \"/two.txt\", [\"a\", \"b\"])\n" +
                "result = FILE_LINES(baseDir + \"/two.txt\")\n",
                "file lines as the result global",
                Arrays.asList("test"),
                true
            );
            client.registerScript(
                "file_lines_missing",
                "1",
                "lines = FILE_LINES(baseDir + \"/no-such-file.txt\")\n" +
                "return LEN(lines)\n",
                "file lines of a missing file",
                Arrays.asList("test"),
                true
            );

            Map<String, Object> props = new LinkedHashMap<String, Object>();
            props.put("baseDir", new File(testServer.dataDir, "file-lines").getAbsolutePath());

            String runId = (String) client.submitRun("file_lines", null, props).get("runId");
            Assert.assertEquals("COMPLETED", client.waitForRunTerminal(runId, 8000L).get("status"));
            @SuppressWarnings("unchecked")
            Map<String, Object> resultData = (Map<String, Object>) client.getRunResult(runId).get("resultData");
            Assert.assertEquals("array", resultData.get("type"));
            Assert.assertEquals(3.0, ((Number) resultData.get("count")).doubleValue(), 0.0);
            Assert.assertEquals(Arrays.asList("Alice", "Bob"), resultData.get("names"));
            Assert.assertEquals(Arrays.asList("name,age", "Alice,30", "Bob,25"), resultData.get("rows"));

            String resultRunId = (String) client.submitRun("file_lines_result", null, props).get("runId");
            Assert.assertEquals("COMPLETED", client.waitForRunTerminal(resultRunId, 8000L).get("status"));
            Assert.assertEquals(Arrays.asList("a", "b"), client.getRunResult(resultRunId).get("resultData"));

            // Not a Result: a file that cannot be read fails the run at the call.
            String missingRunId = (String) client.submitRun("file_lines_missing", null, props).get("runId");
            Map<String, Object> missingStatus = client.waitForRunTerminal(missingRunId, 8000L);
            Assert.assertEquals("FAILED", missingStatus.get("status"));
            String message = String.valueOf(missingStatus.get("errorMessage"));
            Assert.assertTrue(message, message.contains("FILE_LINES() cannot read '")
                    && message.contains("no-such-file.txt': no such file"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldRunActivatedPublisherVersionByDefault() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);

            client.registerScript(
                "versioned_calc",
                "1",
                "return {\"ok\": true, \"sum\": a + b}\n",
                "1",
                Arrays.asList("calc"),
                true
            );
            client.registerScript(
                "versioned_calc",
                "2",
                "return {\"ok\": true, \"sum\": a + b + 1}\n",
                "2",
                Arrays.asList("calc"),
                false
            );

            Map<String, Object> beforeActivateProps = new LinkedHashMap<String, Object>();
            beforeActivateProps.put("a", Integer.valueOf(40));
            beforeActivateProps.put("b", Integer.valueOf(2));
            String runV1 = (String) client.submitRun("versioned_calc", null, beforeActivateProps).get("runId");
            client.waitForRunTerminal(runV1, 8000L);
            @SuppressWarnings("unchecked")
            Map<String, Object> resultV1 = (Map<String, Object>) client.getRunResult(runV1).get("resultData");
            Assert.assertEquals(42.0, ((Number) resultV1.get("sum")).doubleValue(), 0.0);

            Map<String, Object> activated = client.activateScript("versioned_calc", "2");
            Assert.assertEquals("2", activated.get("activeVersion"));

            String runV2 = (String) client.submitRun("versioned_calc", null, beforeActivateProps).get("runId");
            client.waitForRunTerminal(runV2, 8000L);
            @SuppressWarnings("unchecked")
            Map<String, Object> resultV2 = (Map<String, Object>) client.getRunResult(runV2).get("resultData");
            Assert.assertEquals(43.0, ((Number) resultV2.get("sum")).doubleValue(), 0.0);
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldSupportRunAndTaskQueryParameters() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("query_a", "1",
                "function run_task(arg) do\n" +
                "    return SHELL(\"" + testServer.script("echo_args") + " \" + arg)\n" +
                "end\n\n" +
                "multi result do\n" +
                "    thread t1: run_task(\"a1\")\n" +
                "    thread t2: run_task(\"a2\")\n" +
                "end\n",
                "query a", Arrays.asList("test"), true);
            client.registerScript("query_b", "1",
                "result = {\"name\": \"b\"}\n",
                "query b", Arrays.asList("test"), true);

            String runA = (String) client.submitRun("query_a", null, new LinkedHashMap<String, Object>()).get("runId");
            String runB = (String) client.submitRun("query_b", null, new LinkedHashMap<String, Object>()).get("runId");

            waitForRunStatus(testServer.baseUrl, runA, "COMPLETED", 8000L);
            waitForRunStatus(testServer.baseUrl, runB, "COMPLETED", 8000L);

            List<Map<String, Object>> completedRuns = getJsonList(testServer.baseUrl + "/api/admin/runs?status=COMPLETED&offset=0&limit=1", 200);
            Assert.assertEquals(1, completedRuns.size());
            @SuppressWarnings("unchecked")
            String runStatus = String.valueOf(completedRuns.get(0).get("status"));
            Assert.assertEquals("COMPLETED", runStatus);

            Map<String, Object> filteredTasks = getJsonMap(testServer.baseUrl + "/api/admin/tasks?runId=" + runA + "&status=completed&offset=0&limit=1", 200);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> tasks = (List<Map<String, Object>>) filteredTasks.get("tasks");
            Assert.assertEquals(1, tasks.size());
            Assert.assertNull("detached field should no longer exist", filteredTasks.get("detached"));
            Assert.assertEquals(runA, tasks.get(0).get("runId"));
            Assert.assertEquals("completed", tasks.get(0).get("status"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldExposeTimeoutExceededOnTask() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("timeout_task", "1",
                "result = SHELL(\"" + testServer.script("sleep1") + "\", {\"timeout\": 10})\n" +
                "PRINT(result.ok)\n",
                "timeout task test", Arrays.asList("test"), true);

            String runId = (String) client.submitRun("timeout_task", null, new LinkedHashMap<String, Object>()).get("runId");

            Map<String, Object> detail = waitForRunWithTasks(testServer.baseUrl, runId, 1, 1, 8000L);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> tasks = (List<Map<String, Object>>) detail.get("tasks");
            String taskId = (String) tasks.get(0).get("taskId");

            Map<String, Object> taskDetail = waitForTaskTimeoutExceeded(testServer.baseUrl, taskId, 4000L);
            @SuppressWarnings("unchecked")
            Map<String, Object> taskInfo = (Map<String, Object>) taskDetail.get("task");
            @SuppressWarnings("unchecked")
            Map<String, Object> observation = (Map<String, Object>) taskDetail.get("observation");
            Assert.assertEquals(Boolean.TRUE, taskInfo.get("timeoutExceeded"));
            Assert.assertEquals(Boolean.TRUE, observation.get("timeoutExceeded"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void serverShouldArchiveOldRuns() throws Exception {
        String oldRunRetention = System.getProperty("propertee.teebox.runRetentionMs");
        String oldRunArchiveRetention = System.getProperty("propertee.teebox.runArchiveRetentionMs");
        String oldMaintenanceInterval = System.getProperty("propertee.teebox.maintenanceIntervalMs");
        System.setProperty("propertee.teebox.runRetentionMs", "0ms");
        System.setProperty("propertee.teebox.runArchiveRetentionMs", "24h");
        System.setProperty("propertee.teebox.maintenanceIntervalMs", "500ms");
        try {
            TestServer testServer = createServer();
            try {
                TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
                client.registerScript("archive_run", "1",
                    "PRINT(\"line1\")\n" +
                    "PRINT(\"line2\")\n" +
                    "result = {\"ok\": true}\n",
                    "archive run test", Arrays.asList("test"), true);

                String runId = (String) client.submitRun("archive_run", null, new LinkedHashMap<String, Object>()).get("runId");

                waitForRunStatus(testServer.baseUrl, runId, "COMPLETED", 8000L);
                Map<String, Object> archivedDetail = waitForRunArchived(testServer.baseUrl, runId, 8000L);
                @SuppressWarnings("unchecked")
                Map<String, Object> completedRun = (Map<String, Object>) archivedDetail.get("run");
                Assert.assertEquals(Boolean.TRUE, completedRun.get("archived"));

                List<Map<String, Object>> runsAfterArchive = getJsonList(testServer.baseUrl + "/api/admin/runs", 200);
                Assert.assertTrue(containsRun(runsAfterArchive, runId));
            } finally {
                testServer.close();
            }
        } finally {
            restoreProperty("propertee.teebox.runRetentionMs", oldRunRetention);
            restoreProperty("propertee.teebox.runArchiveRetentionMs", oldRunArchiveRetention);
            restoreProperty("propertee.teebox.maintenanceIntervalMs", oldMaintenanceInterval);
        }
    }

    @Test
    public void serverShouldPurgeArchivedRuns() throws Exception {
        String oldRunRetention = System.getProperty("propertee.teebox.runRetentionMs");
        String oldRunArchiveRetention = System.getProperty("propertee.teebox.runArchiveRetentionMs");
        String oldMaintenanceInterval = System.getProperty("propertee.teebox.maintenanceIntervalMs");
        System.setProperty("propertee.teebox.runRetentionMs", "0ms");
        System.setProperty("propertee.teebox.runArchiveRetentionMs", "100ms");
        System.setProperty("propertee.teebox.maintenanceIntervalMs", "500ms");
        try {
            TestServer testServer = createServer();
            try {
                TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
                client.registerScript("purge_run", "1",
                    "result = {\"ok\": true}\n",
                    "purge run test", Arrays.asList("test"), true);

                String runId = (String) client.submitRun("purge_run", null, new LinkedHashMap<String, Object>()).get("runId");

                waitForRunAbsentFromList(testServer.baseUrl, runId, 8000L);
                Map<String, Object> next = client.submitRun("purge_run", null, null, runId);
                Assert.assertNotNull(next.get("runId"));
                Assert.assertNotEquals(runId, next.get("runId"));
                Assert.assertNull(next.get("previousRunId"));
            } finally {
                testServer.close();
            }
        } finally {
            restoreProperty("propertee.teebox.runRetentionMs", oldRunRetention);
            restoreProperty("propertee.teebox.runArchiveRetentionMs", oldRunArchiveRetention);
            restoreProperty("propertee.teebox.maintenanceIntervalMs", oldMaintenanceInterval);
        }
    }

    @Test
    public void serverShouldServeFragmentEndpoints() throws Exception {
        TestServer testServer = createServer();
        try {
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("frag_test", "1",
                "result = SHELL(\"" + testServer.script("sleep2") + "\")\n",
                "fragment test", Arrays.asList("test"), true);

            String runId = (String) client.submitRun("frag_test", null, new LinkedHashMap<String, Object>()).get("runId");

            Map<String, Object> detail = waitForRunWithTasks(testServer.baseUrl, runId, 1, 1, 8000L);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> tasks = (List<Map<String, Object>>) detail.get("tasks");
            String taskId = (String) tasks.get(0).get("taskId");

            // nav-counts fragment
            String navCounts = getHtml(testServer.baseUrl + "/admin/fragments/nav-counts", 200);
            Assert.assertTrue("nav-counts should contain active count", navCounts.contains("active"));
            Assert.assertTrue("nav-counts should contain queued count", navCounts.contains("queued"));

            // run-detail fragment
            String runDetail = getHtml(testServer.baseUrl + "/admin/fragments/run-detail/" + runId, 200);
            Assert.assertTrue("run-detail should contain runId", runDetail.contains(runId));

            // task-detail fragment
            String taskDetail = getHtml(testServer.baseUrl + "/admin/fragments/task-detail/" + taskId, 200);
            Assert.assertTrue("task-detail should contain taskId", taskDetail.contains(taskId));

            // unknown fragment should 404
            assertStatus(testServer.baseUrl + "/admin/fragments/nonexistent", "GET", null, null, 404);
        } finally {
            testServer.close();
        }
    }

    @Test
    public void outputPublishShouldCaptureJobId() throws Exception {
        TestServer testServer = createServer();
        try {
            // Register script with outputRules
            Map<String, Object> registerPayload = new LinkedHashMap<String, Object>();
            registerPayload.put("scriptId", "publish_test");
            registerPayload.put("version", "1");
            registerPayload.put("content",
                "result = SHELL(\"echo 'jobid: 12345'\")\n" +
                "PRINT(result.value)\n");
            registerPayload.put("activate", Boolean.TRUE);
            List<Map<String, Object>> rules = new ArrayList<Map<String, Object>>();
            Map<String, Object> rule = new LinkedHashMap<String, Object>();
            rule.put("stream", "stdout");
            rule.put("pattern", "jobid:\\s*(\\S+)");
            rule.put("captureGroup", Double.valueOf(1));
            rule.put("publishKey", "jobId");
            rule.put("firstOnly", Boolean.TRUE);
            rules.add(rule);
            registerPayload.put("outputRules", rules);
            postJson(testServer.baseUrl + "/api/publisher/scripts", registerPayload, 201);

            // Submit run
            Map<String, Object> runPayload = new LinkedHashMap<String, Object>();
            runPayload.put("props", new LinkedHashMap<String, Object>());
            Map<String, Object> submitResult = postJson(
                testServer.baseUrl + "/api/client/scripts/publish_test/runs", runPayload, 202);
            String runId = (String) submitResult.get("runId");

            // Wait for completion
            Map<String, Object> detail = waitForRunStatus(testServer.baseUrl, runId, "COMPLETED", 10000L);

            // Wait a bit for watcher scan cycle to publish
            // Check published field in client API
            Map<String, Object> clientRun = getJsonMap(
                testServer.baseUrl + "/api/client/runs/" + runId, 200);
            @SuppressWarnings("unchecked")
            Map<String, Object> published = (Map<String, Object>) clientRun.get("published");
            Assert.assertNotNull("published should exist", published);
            Assert.assertEquals("jobId should be 12345", "12345", published.get("jobId"));
            Assert.assertNotNull("detectedAt should exist", published.get("jobId.detectedAt"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void continuousCaptureShouldPublishEveryMatch() throws Exception {
        TestServer testServer = createServer();
        try {
            Map<String, Object> registerPayload = new LinkedHashMap<String, Object>();
            registerPayload.put("scriptId", "continuous_capture");
            registerPayload.put("version", "1");
            registerPayload.put("content",
                "result = SHELL(\"for i in 1 2 3 4 5; do echo item: a$i; done\")\n");
            registerPayload.put("activate", Boolean.TRUE);
            List<Map<String, Object>> rules = new ArrayList<Map<String, Object>>();
            Map<String, Object> rule = new LinkedHashMap<String, Object>();
            rule.put("stream", "stdout");
            rule.put("pattern", "item:\\s*(\\S+)");
            rule.put("publishKey", "item");
            rule.put("maxCaptures", Double.valueOf(0));
            rules.add(rule);
            registerPayload.put("outputRules", rules);
            postJson(testServer.baseUrl + "/api/publisher/scripts", registerPayload, 201);

            Map<String, Object> runPayload = new LinkedHashMap<String, Object>();
            runPayload.put("props", new LinkedHashMap<String, Object>());
            Map<String, Object> submitResult = postJson(
                testServer.baseUrl + "/api/client/scripts/continuous_capture/runs", runPayload, 202);
            String runId = (String) submitResult.get("runId");

            waitForRunStatus(testServer.baseUrl, runId, "COMPLETED", 10000L);

            Map<String, Object> clientRun = getJsonMap(
                testServer.baseUrl + "/api/client/runs/" + runId, 200);
            @SuppressWarnings("unchecked")
            Map<String, Object> published = (Map<String, Object>) clientRun.get("published");
            Assert.assertNotNull("published should exist", published);
            Assert.assertEquals("key holds the latest value", "a5", published.get("item"));
            @SuppressWarnings("unchecked")
            List<Object> values = (List<Object>) published.get("item.values");
            Assert.assertNotNull("item.values should exist", values);
            Assert.assertEquals("all 5 matches captured",
                java.util.Arrays.asList((Object) "a1", "a2", "a3", "a4", "a5"), values);
            Assert.assertEquals("count is total captures", 5,
                ((Number) published.get("item.count")).intValue());
            Assert.assertNotNull("detectedAt should exist", published.get("item.detectedAt"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void continuousCaptureShouldStopAtMaxCaptures() throws Exception {
        TestServer testServer = createServer();
        try {
            Map<String, Object> registerPayload = new LinkedHashMap<String, Object>();
            registerPayload.put("scriptId", "capped_capture");
            registerPayload.put("version", "1");
            registerPayload.put("content",
                "result = SHELL(\"for i in 1 2 3 4 5; do echo item: a$i; done\")\n");
            registerPayload.put("activate", Boolean.TRUE);
            List<Map<String, Object>> rules = new ArrayList<Map<String, Object>>();
            Map<String, Object> rule = new LinkedHashMap<String, Object>();
            rule.put("stream", "stdout");
            rule.put("pattern", "item:\\s*(\\S+)");
            rule.put("publishKey", "item");
            rule.put("maxCaptures", Double.valueOf(3));
            rules.add(rule);
            registerPayload.put("outputRules", rules);
            postJson(testServer.baseUrl + "/api/publisher/scripts", registerPayload, 201);

            Map<String, Object> runPayload = new LinkedHashMap<String, Object>();
            runPayload.put("props", new LinkedHashMap<String, Object>());
            Map<String, Object> submitResult = postJson(
                testServer.baseUrl + "/api/client/scripts/capped_capture/runs", runPayload, 202);
            String runId = (String) submitResult.get("runId");

            waitForRunStatus(testServer.baseUrl, runId, "COMPLETED", 10000L);

            Map<String, Object> clientRun = getJsonMap(
                testServer.baseUrl + "/api/client/runs/" + runId, 200);
            @SuppressWarnings("unchecked")
            Map<String, Object> published = (Map<String, Object>) clientRun.get("published");
            Assert.assertNotNull("published should exist", published);
            @SuppressWarnings("unchecked")
            List<Object> values = (List<Object>) published.get("item.values");
            Assert.assertEquals("cap of 3 keeps the first three",
                java.util.Arrays.asList((Object) "a1", "a2", "a3"), values);
            Assert.assertEquals("a3", published.get("item"));
            Assert.assertEquals(3, ((Number) published.get("item.count")).intValue());
        } finally {
            testServer.close();
        }
    }

    @Test
    public void deprecatedFirstOnlyFalseInputMapsToUnlimitedCapture() throws Exception {
        // Pre-1.18 clients send firstOnly=false with no maxCaptures to mean "continuous,
        // unlimited" — the deprecated-alias mapping must preserve that.
        TestServer testServer = createServer();
        try {
            Map<String, Object> registerPayload = new LinkedHashMap<String, Object>();
            registerPayload.put("scriptId", "legacy_continuous");
            registerPayload.put("version", "1");
            registerPayload.put("content",
                "result = SHELL(\"for i in 1 2 3 4 5; do echo item: a$i; done\")\n");
            registerPayload.put("activate", Boolean.TRUE);
            List<Map<String, Object>> rules = new ArrayList<Map<String, Object>>();
            Map<String, Object> rule = new LinkedHashMap<String, Object>();
            rule.put("stream", "stdout");
            rule.put("pattern", "item:\\s*(\\S+)");
            rule.put("publishKey", "item");
            rule.put("firstOnly", Boolean.FALSE);
            rules.add(rule);
            registerPayload.put("outputRules", rules);
            postJson(testServer.baseUrl + "/api/publisher/scripts", registerPayload, 201);

            Map<String, Object> runPayload = new LinkedHashMap<String, Object>();
            runPayload.put("props", new LinkedHashMap<String, Object>());
            Map<String, Object> submitResult = postJson(
                testServer.baseUrl + "/api/client/scripts/legacy_continuous/runs", runPayload, 202);
            String runId = (String) submitResult.get("runId");

            waitForRunStatus(testServer.baseUrl, runId, "COMPLETED", 10000L);

            Map<String, Object> clientRun = getJsonMap(
                testServer.baseUrl + "/api/client/runs/" + runId, 200);
            @SuppressWarnings("unchecked")
            Map<String, Object> published = (Map<String, Object>) clientRun.get("published");
            Assert.assertNotNull("published should exist", published);
            Assert.assertEquals("firstOnly=false with no maxCaptures = unlimited", 5,
                ((Number) published.get("item.count")).intValue());
        } finally {
            testServer.close();
        }
    }

    @Test
    public void taskIndexRuleShouldWatchTheNthTaskNotTheFirst() throws Exception {
        TestServer testServer = createServer();
        try {
            // Three sequential SHELLs all emit a matching line; the rule with taskIndex=1
            // must capture from the SECOND task only.
            Map<String, Object> registerPayload = new LinkedHashMap<String, Object>();
            registerPayload.put("scriptId", "task_index_capture");
            registerPayload.put("version", "1");
            registerPayload.put("content",
                "r1 = SHELL(\"echo 'jobid: WRONG0'\")\n" +
                "r2 = SHELL(\"echo 'jobid: RIGHT'\")\n" +
                "r3 = SHELL(\"echo 'jobid: WRONG2'\")\n");
            registerPayload.put("activate", Boolean.TRUE);
            List<Map<String, Object>> rules = new ArrayList<Map<String, Object>>();
            Map<String, Object> rule = new LinkedHashMap<String, Object>();
            rule.put("stream", "stdout");
            rule.put("pattern", "jobid:\\s*(\\S+)");
            rule.put("publishKey", "jobId");
            rule.put("taskIndex", Double.valueOf(1));
            rules.add(rule);
            registerPayload.put("outputRules", rules);
            postJson(testServer.baseUrl + "/api/publisher/scripts", registerPayload, 201);

            Map<String, Object> runPayload = new LinkedHashMap<String, Object>();
            runPayload.put("props", new LinkedHashMap<String, Object>());
            Map<String, Object> submitResult = postJson(
                testServer.baseUrl + "/api/client/scripts/task_index_capture/runs", runPayload, 202);
            String runId = (String) submitResult.get("runId");

            waitForRunStatus(testServer.baseUrl, runId, "COMPLETED", 10000L);

            Map<String, Object> clientRun = getJsonMap(
                testServer.baseUrl + "/api/client/runs/" + runId, 200);
            @SuppressWarnings("unchecked")
            Map<String, Object> published = (Map<String, Object>) clientRun.get("published");
            Assert.assertNotNull("published should exist", published);
            Assert.assertEquals("taskIndex=1 rule captured from the second task",
                "RIGHT", published.get("jobId"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void negativeCaptureGroupDoesNotWedgeTheRun() throws Exception {
        // Pre-1.23: matcher.group(-1) threw on every match, the completion flush re-threw from the
        // catch path, and the run never reached a terminal state (permanently RUNNING).
        TestServer testServer = createServer();
        try {
            Map<String, Object> registerPayload = new LinkedHashMap<String, Object>();
            registerPayload.put("scriptId", "neg_group");
            registerPayload.put("version", "1");
            registerPayload.put("content", "result = SHELL(\"echo 'jobid: 777'\")\n");
            registerPayload.put("activate", Boolean.TRUE);
            List<Map<String, Object>> rules = new ArrayList<Map<String, Object>>();
            Map<String, Object> rule = new LinkedHashMap<String, Object>();
            rule.put("stream", "stdout");
            rule.put("pattern", "jobid:\\s*\\S+");
            rule.put("captureGroup", Double.valueOf(-1));
            rule.put("publishKey", "jobId");
            rules.add(rule);
            registerPayload.put("outputRules", rules);
            postJson(testServer.baseUrl + "/api/publisher/scripts", registerPayload, 201);

            Map<String, Object> runPayload = new LinkedHashMap<String, Object>();
            runPayload.put("props", new LinkedHashMap<String, Object>());
            Map<String, Object> submitResult = postJson(
                testServer.baseUrl + "/api/client/scripts/neg_group/runs", runPayload, 202);
            String runId = (String) submitResult.get("runId");

            // The run MUST reach a terminal state (the wedge was: stuck RUNNING forever).
            waitForRunStatus(testServer.baseUrl, runId, "COMPLETED", 10000L);

            Map<String, Object> clientRun = getJsonMap(
                testServer.baseUrl + "/api/client/runs/" + runId, 200);
            @SuppressWarnings("unchecked")
            Map<String, Object> published = (Map<String, Object>) clientRun.get("published");
            Assert.assertNotNull("published should exist", published);
            Assert.assertEquals("negative group clamps to 0 = the full match",
                "jobid: 777", published.get("jobId"));
        } finally {
            testServer.close();
        }
    }

    @Test
    public void oversizedRequestBodyIsRejectedEarly() throws Exception {
        // Pre-auth heap-exhaustion guard: a declared Content-Length over the 10MB cap is rejected
        // from the header, before any body bytes are buffered. Raw socket so we control framing.
        TestServer testServer = createServer();
        try {
            java.net.URL url = new java.net.URL(testServer.baseUrl);
            java.net.Socket socket = new java.net.Socket(url.getHost(), url.getPort());
            try {
                socket.setSoTimeout(10000);
                java.io.OutputStream out = socket.getOutputStream();
                out.write(("POST /admin/login HTTP/1.1\r\n"
                        + "Host: " + url.getHost() + "\r\n"
                        + "Content-Type: application/x-www-form-urlencoded\r\n"
                        + "Content-Length: 20000000\r\n"
                        + "\r\n").getBytes("UTF-8"));
                out.flush();
                java.io.BufferedReader in = new java.io.BufferedReader(
                        new java.io.InputStreamReader(socket.getInputStream(), "UTF-8"));
                String statusLine = in.readLine();
                Assert.assertNotNull("server must answer without waiting for the 20MB body", statusLine);
                Assert.assertTrue("expected 400, got: " + statusLine, statusLine.contains("400"));
            } finally {
                socket.close();
            }
        } finally {
            testServer.close();
        }
    }

    @Test
    public void shutdownDoesNotStrandPendingRunsAsQueued() throws Exception {
        // Shutdown while a script has 1 RUNNING + 1 PENDING run: the active run finishes during
        // the executor drain and triggers dequeueNextRun, which used to promote the pending run
        // to QUEUED and submit it into the already-closed executor (RejectedExecutionException,
        // run stranded in a non-terminal QUEUED). It must stay PENDING, which startup recovery
        // reports honestly as SERVER_RESTARTED.
        TestServer testServer = createServer();
        String pendingRunId;
        String activeRunId;
        File dataDir = testServer.dataDir;
        try {
            Map<String, Object> registerPayload = new LinkedHashMap<String, Object>();
            registerPayload.put("scriptId", "shutdown_pending");
            registerPayload.put("version", "1");
            registerPayload.put("content", "result = SHELL(\"sleep 2\")\n");
            registerPayload.put("activate", Boolean.TRUE);
            postJson(testServer.baseUrl + "/api/publisher/scripts", registerPayload, 201);
            Map<String, Object> settings = new LinkedHashMap<String, Object>();
            settings.put("maxConcurrentRuns", Double.valueOf(1));
            assertStatus(testServer.baseUrl + "/api/publisher/scripts/shutdown_pending/settings", "PUT", settings, null, 200);

            Map<String, Object> runPayload = new LinkedHashMap<String, Object>();
            runPayload.put("props", new LinkedHashMap<String, Object>());
            activeRunId = (String) postJson(
                testServer.baseUrl + "/api/client/scripts/shutdown_pending/runs", runPayload, 202).get("runId");
            waitForRunStatus(testServer.baseUrl, activeRunId, "RUNNING", 10000L);
            Map<String, Object> second = postJson(
                testServer.baseUrl + "/api/client/scripts/shutdown_pending/runs", runPayload, 202);
            pendingRunId = (String) second.get("runId");
            Assert.assertEquals("second run parks behind the per-script limit",
                "PENDING", second.get("status"));
        } finally {
            // stop() awaits the executors: the active run completes (~2s) DURING the shutdown.
            testServer.close();
        }

        String activeJson = new String(Files.readAllBytes(
            new File(new File(dataDir, "runs"), activeRunId + ".json").toPath()), "UTF-8");
        Assert.assertTrue("active run finished during the drain, got: " + firstStatus(activeJson),
            activeJson.contains("\"status\": \"COMPLETED\""));
        String pendingJson = new String(Files.readAllBytes(
            new File(new File(dataDir, "runs"), pendingRunId + ".json").toPath()), "UTF-8");
        Assert.assertFalse("pending run must NOT be stranded as QUEUED",
            pendingJson.contains("\"status\": \"QUEUED\""));
        Assert.assertTrue("pending run stays PENDING for honest restart recovery, got: "
            + firstStatus(pendingJson), pendingJson.contains("\"status\": \"PENDING\""));
    }

    private static String firstStatus(String runJson) {
        int i = runJson.indexOf("\"status\"");
        return i >= 0 ? runJson.substring(i, Math.min(runJson.length(), i + 40)) : "(no status)";
    }

    @Test
    public void outputPublishShouldRejectInvalidRegex() throws Exception {
        TestServer testServer = createServer();
        try {
            Map<String, Object> payload = new LinkedHashMap<String, Object>();
            payload.put("scriptId", "bad_regex");
            payload.put("version", "1");
            payload.put("content", "PRINT(\"hello\")\n");
            payload.put("activate", Boolean.TRUE);
            List<Map<String, Object>> rules = new ArrayList<Map<String, Object>>();
            Map<String, Object> rule = new LinkedHashMap<String, Object>();
            rule.put("stream", "stdout");
            rule.put("pattern", "[invalid(");
            rule.put("publishKey", "test");
            rules.add(rule);
            payload.put("outputRules", rules);

            // Should return 400
            assertStatus(testServer.baseUrl + "/api/publisher/scripts", "POST", payload, null, 400);
        } finally {
            testServer.close();
        }
    }

    @Test
    public void outputPublishShouldOnlyWatchFirstTask() throws Exception {
        TestServer testServer = createServer();
        try {
            // First SHELL (sequential) outputs "no match here"
            // Second SHELL outputs "jobid: SECRET"
            // If only first task is watched → published should be empty
            // If all tasks are watched → published would contain SECRET
            Map<String, Object> registerPayload = new LinkedHashMap<String, Object>();
            registerPayload.put("scriptId", "first_only");
            registerPayload.put("version", "1");
            registerPayload.put("content",
                "r1 = SHELL(\"echo 'no match here'\")\n" +
                "r2 = SHELL(\"echo 'jobid: SECRET'\")\n");
            registerPayload.put("activate", Boolean.TRUE);
            List<Map<String, Object>> rules = new ArrayList<Map<String, Object>>();
            Map<String, Object> rule = new LinkedHashMap<String, Object>();
            rule.put("stream", "stdout");
            rule.put("pattern", "jobid:\\s*(\\S+)");
            rule.put("captureGroup", Double.valueOf(1));
            rule.put("publishKey", "jobId");
            rules.add(rule);
            registerPayload.put("outputRules", rules);
            postJson(testServer.baseUrl + "/api/publisher/scripts", registerPayload, 201);

            Map<String, Object> runPayload = new LinkedHashMap<String, Object>();
            runPayload.put("props", new LinkedHashMap<String, Object>());
            Map<String, Object> submitResult = postJson(
                testServer.baseUrl + "/api/client/scripts/first_only/runs", runPayload, 202);
            String runId = (String) submitResult.get("runId");

            waitForRunStatus(testServer.baseUrl, runId, "COMPLETED", 10000L);
            Thread.sleep(3000);

            Map<String, Object> clientRun = getJsonMap(
                testServer.baseUrl + "/api/client/runs/" + runId, 200);
            @SuppressWarnings("unchecked")
            Map<String, Object> published = (Map<String, Object>) clientRun.get("published");
            // First task outputs "no match here" — no jobid pattern match
            // Second task outputs "jobid: SECRET" but should NOT be watched
            // Therefore published should be null or not contain jobId
            if (published != null) {
                Assert.assertNull("jobId should not be published from second task", published.get("jobId"));
            }
        } finally {
            testServer.close();
        }
    }

    private boolean hasThreadName(List<Map<String, Object>> threads, String name) {
        for (Map<String, Object> thread : threads) {
            if (name.equals(thread.get("name"))) {
                return true;
            }
        }
        return false;
    }

    private boolean hasThreadResultKey(List<Map<String, Object>> threads, String resultKeyName) {
        for (Map<String, Object> thread : threads) {
            if (resultKeyName.equals(thread.get("resultKeyName"))) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void perScriptConcurrencyLimitShouldQueueExcessRuns() throws Exception {
        TestServer testServer = createServer();
        try {
            // Register script with maxConcurrentRuns=1
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("limited", "1",
                "SHELL(\"" + testServer.script("sleep2") + "\")\n",
                "limited test", Arrays.asList("test"), true);

            // Set maxConcurrentRuns=1 via settings API
            Map<String, Object> settings = new LinkedHashMap<String, Object>();
            settings.put("maxConcurrentRuns", Double.valueOf(1));
            settings.put("immediate", Boolean.FALSE);
            assertStatus(testServer.baseUrl + "/api/publisher/scripts/limited/settings", "PUT", settings, null, 200);

            // Submit 2 runs — first should run, second should be PENDING
            Map<String, Object> runPayload = new LinkedHashMap<String, Object>();
            runPayload.put("props", new LinkedHashMap<String, Object>());
            Map<String, Object> run1 = postJson(testServer.baseUrl + "/api/client/scripts/limited/runs", runPayload, 202);
            Map<String, Object> run2 = postJson(testServer.baseUrl + "/api/client/scripts/limited/runs", runPayload, 202);
            String runId1 = (String) run1.get("runId");
            String runId2 = (String) run2.get("runId");

            // Wait briefly for first run to start
            Thread.sleep(500);

            // Check statuses
            Map<String, Object> detail2 = getJsonMap(testServer.baseUrl + "/api/client/runs/" + runId2, 200);
            String status2 = (String) detail2.get("status");
            Assert.assertTrue("Second run should be PENDING or QUEUED, got " + status2,
                "PENDING".equals(status2) || "QUEUED".equals(status2));

            // Wait for both to complete
            waitForRunStatus(testServer.baseUrl, runId1, "COMPLETED", 10000L);
            waitForRunStatus(testServer.baseUrl, runId2, "COMPLETED", 10000L);
        } finally {
            testServer.close();
        }
    }

    @Test
    public void immediateShouldRespectMaxConcurrentRuns() throws Exception {
        TestServer testServer = createServer();
        try {
            // Register immediate script with maxConcurrentRuns=1
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("imm_limited", "1",
                "SHELL(\"" + testServer.script("sleep2") + "\")\n",
                "immediate limited test", Arrays.asList("test"), true);

            // Set immediate=true AND maxConcurrentRuns=1
            Map<String, Object> settings = new LinkedHashMap<String, Object>();
            settings.put("maxConcurrentRuns", Double.valueOf(1));
            settings.put("immediate", Boolean.TRUE);
            assertStatus(testServer.baseUrl + "/api/publisher/scripts/imm_limited/settings", "PUT", settings, null, 200);

            // Submit 2 runs
            Map<String, Object> runPayload = new LinkedHashMap<String, Object>();
            runPayload.put("props", new LinkedHashMap<String, Object>());
            Map<String, Object> run1 = postJson(testServer.baseUrl + "/api/client/scripts/imm_limited/runs", runPayload, 202);
            Map<String, Object> run2 = postJson(testServer.baseUrl + "/api/client/scripts/imm_limited/runs", runPayload, 202);
            String runId1 = (String) run1.get("runId");
            String runId2 = (String) run2.get("runId");

            // Wait briefly for first to start
            Thread.sleep(500);

            // Second should be PENDING even though immediate=true
            Map<String, Object> detail2 = getJsonMap(testServer.baseUrl + "/api/client/runs/" + runId2, 200);
            String status2 = (String) detail2.get("status");
            Assert.assertTrue("Immediate script should still be PENDING when over limit, got " + status2,
                "PENDING".equals(status2) || "QUEUED".equals(status2));

            // Both should complete eventually
            waitForRunStatus(testServer.baseUrl, runId1, "COMPLETED", 10000L);
            waitForRunStatus(testServer.baseUrl, runId2, "COMPLETED", 10000L);
        } finally {
            testServer.close();
        }
    }

    @Test
    public void drainShouldRejectNewRuns() throws Exception {
        TestServer testServer = createServer();
        try {
            // The drain thread ends by calling the JVM exit hook. Replace it with a recorder BEFORE
            // triggering drain — the production System.exit(0) kills this test fork, and Gradle treats
            // the clean exit as success, silently dropping every test scheduled after this one.
            final java.util.concurrent.CountDownLatch exited = new java.util.concurrent.CountDownLatch(1);
            final java.util.concurrent.atomic.AtomicInteger exitStatus = new java.util.concurrent.atomic.AtomicInteger(-1);
            testServer.server.getRunManager().setExitHandler(new RunManager.ExitHandler() {
                @Override
                public void exit(int status) {
                    exitStatus.set(status);
                    exited.countDown();
                }
            });

            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("drain_test", "1",
                "PRINT(\"hello\")\n",
                "drain test", Arrays.asList("test"), true);

            // Start drain
            postJson(testServer.baseUrl + "/api/admin/shutdown", new LinkedHashMap<String, Object>(), 200);

            // Verify drain status
            Map<String, Object> drainStatus = getJsonMap(testServer.baseUrl + "/api/admin/drain-status", 200);
            Assert.assertEquals("Should be draining", Boolean.TRUE, drainStatus.get("draining"));

            // New run should be rejected (409)
            Map<String, Object> runPayload = new LinkedHashMap<String, Object>();
            runPayload.put("props", new LinkedHashMap<String, Object>());
            assertStatus(testServer.baseUrl + "/api/client/scripts/drain_test/runs", "POST", runPayload, null, 409);

            // With nothing in flight the drain completes and requests JVM exit (status 0)
            Assert.assertTrue("drain thread should request JVM exit",
                exited.await(10, java.util.concurrent.TimeUnit.SECONDS));
            Assert.assertEquals(0, exitStatus.get());
        } finally {
            testServer.close();
        }
    }

    @Test
    public void scriptSoftDeleteAndRestore() throws Exception {
        TestServer testServer = createServer();
        try {
            // Register script
            TeeBoxClient client = new TeeBoxClient(testServer.baseUrl, null);
            client.registerScript("del_test", "1",
                "PRINT(\"hello\")\n",
                "delete test", Arrays.asList("test"), true);

            // Verify it exists
            getJsonMap(testServer.baseUrl + "/api/publisher/scripts/del_test", 200);

            // Soft-delete
            assertStatus(testServer.baseUrl + "/api/publisher/scripts/del_test", "DELETE", null, null, 200);

            // Script should not be in active list
            List<Map<String, Object>> scripts = getJsonList(testServer.baseUrl + "/api/publisher/scripts", 200);
            Assert.assertFalse("Deleted script should not appear in list", containsScript(scripts, "del_test"));

            // Run should fail (script is deleted)
            Map<String, Object> runPayload = new LinkedHashMap<String, Object>();
            runPayload.put("props", new LinkedHashMap<String, Object>());
            assertStatus(testServer.baseUrl + "/api/client/scripts/del_test/runs", "POST", runPayload, null, 400);

            // Restore
            postJson(testServer.baseUrl + "/api/publisher/scripts/del_test/restore", new LinkedHashMap<String, Object>(), 200);

            // Should be back in list
            scripts = getJsonList(testServer.baseUrl + "/api/publisher/scripts", 200);
            Assert.assertTrue("Restored script should appear in list", containsScript(scripts, "del_test"));
        } finally {
            testServer.close();
        }
    }

    private boolean containsScript(List<Map<String, Object>> scripts, String scriptId) {
        for (Map<String, Object> s : scripts) {
            if (scriptId.equals(s.get("scriptId"))) return true;
        }
        return false;
    }

    private boolean containsRun(List<Map<String, Object>> runs, String runId) {
        for (Map<String, Object> run : runs) {
            if (runId.equals(run.get("runId"))) {
                return true;
            }
        }
        return false;
    }

    private Map<String, Object> waitForRunWithTasks(String baseUrl, String runId, int taskCount, int minThreads, long timeoutMs) throws Exception {
        return waitForRunWithTasks(baseUrl, runId, taskCount, minThreads, timeoutMs, null);
    }

    private Map<String, Object> waitForRunWithTasks(String baseUrl, String runId, int taskCount, int minThreads, long timeoutMs, String bearerToken) throws Exception {
        long start = System.currentTimeMillis();
        while ((System.currentTimeMillis() - start) < timeoutMs) {
            Map<String, Object> detail = getJsonMap(baseUrl + "/api/admin/runs/" + runId, 200, bearerToken);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> tasks = (List<Map<String, Object>>) detail.get("tasks");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> threads = (List<Map<String, Object>>) detail.get("threads");
            if (tasks.size() >= taskCount && threads.size() >= minThreads) {
                return detail;
            }
            Thread.sleep(100L);
        }
        Assert.fail("Timed out waiting for run tasks: " + runId);
        return null;
    }

    private Map<String, Object> waitForRunStatus(String baseUrl, String runId, String status, long timeoutMs) throws Exception {
        return waitForRunStatus(baseUrl, runId, status, timeoutMs, null);
    }

    private Map<String, Object> waitForRunStatus(String baseUrl, String runId, String status, long timeoutMs, String bearerToken) throws Exception {
        long start = System.currentTimeMillis();
        while ((System.currentTimeMillis() - start) < timeoutMs) {
            Map<String, Object> detail = getJsonMap(baseUrl + "/api/admin/runs/" + runId, 200, bearerToken);
            @SuppressWarnings("unchecked")
            Map<String, Object> run = (Map<String, Object>) detail.get("run");
            if (status.equals(run.get("status"))) {
                return detail;
            }
            Thread.sleep(100L);
        }
        Assert.fail("Timed out waiting for run status " + status + ": " + runId);
        return null;
    }

    private Map<String, Object> waitForTaskStatus(String baseUrl, String taskId, String status, long timeoutMs) throws Exception {
        return waitForTaskStatus(baseUrl, taskId, status, timeoutMs, null);
    }

    private Map<String, Object> waitForTaskStatus(String baseUrl, String taskId, String status, long timeoutMs, String bearerToken) throws Exception {
        long start = System.currentTimeMillis();
        while ((System.currentTimeMillis() - start) < timeoutMs) {
            Map<String, Object> detail = getJsonMap(baseUrl + "/api/admin/tasks/" + taskId, 200, bearerToken);
            @SuppressWarnings("unchecked")
            Map<String, Object> task = (Map<String, Object>) detail.get("task");
            if (status.equals(task.get("status"))) {
                return detail;
            }
            Thread.sleep(100L);
        }
        Assert.fail("Timed out waiting for task status " + status + ": " + taskId);
        return null;
    }

    private Map<String, Object> waitForTaskTimeoutExceeded(String baseUrl, String taskId, long timeoutMs) throws Exception {
        long start = System.currentTimeMillis();
        while ((System.currentTimeMillis() - start) < timeoutMs) {
            Map<String, Object> detail = getJsonMap(baseUrl + "/api/admin/tasks/" + taskId, 200);
            @SuppressWarnings("unchecked")
            Map<String, Object> task = (Map<String, Object>) detail.get("task");
            if (Boolean.TRUE.equals(task.get("timeoutExceeded"))) {
                return detail;
            }
            Thread.sleep(100L);
        }
        Assert.fail("Timed out waiting for task timeoutExceeded: " + taskId);
        return null;
    }

    private Map<String, Object> waitForRunArchived(String baseUrl, String runId, long timeoutMs) throws Exception {
        long start = System.currentTimeMillis();
        while ((System.currentTimeMillis() - start) < timeoutMs) {
            Map<String, Object> detail = getJsonMap(baseUrl + "/api/admin/runs/" + runId, 200);
            @SuppressWarnings("unchecked")
            Map<String, Object> run = (Map<String, Object>) detail.get("run");
            if (Boolean.TRUE.equals(run.get("archived"))) {
                return detail;
            }
            Thread.sleep(100L);
        }
        Assert.fail("Timed out waiting for run archived: " + runId);
        return null;
    }

    private void waitForRunAbsentFromList(String baseUrl, String runId, long timeoutMs) throws Exception {
        long start = System.currentTimeMillis();
        while ((System.currentTimeMillis() - start) < timeoutMs) {
            List<Map<String, Object>> runs = getJsonList(baseUrl + "/api/admin/runs", 200);
            if (!containsRun(runs, runId)) {
                return;
            }
            Thread.sleep(100L);
        }
        Assert.fail("Timed out waiting for run purge: " + runId);
    }

    private TestServer createServer() throws Exception {
        return createServer(null);
    }

    private TestServer createServer(String apiToken) throws Exception {
        return createServer(apiToken, null, null, null);
    }

    private TestServer createServer(String apiToken,
                                    String clientApiToken,
                                    String publisherApiToken,
                                    String adminApiToken) throws Exception {
        File dataDir = Files.createTempDirectory("propertee-teebox-data").toFile();
        File scriptsDir = new File(dataDir, "test-scripts");
        scriptsDir.mkdirs();
        writeScript(scriptsDir, "sleep_echo", "sleep 2; echo \"$@\"");
        writeScript(scriptsDir, "sleep30", "sleep 30");
        writeScript(scriptsDir, "sleep2", "sleep 2");
        writeScript(scriptsDir, "sleep1", "sleep 1");
        writeScript(scriptsDir, "echo_args", "echo \"$@\"");

        TeeBoxConfig config = new TeeBoxConfig();
        config.bindAddress = "127.0.0.1";
        config.port = 0;
        config.dataDir = dataDir;
        config.maxConcurrentRuns = 2;
        config.apiToken = apiToken;
        config.clientApiToken = clientApiToken;
        config.publisherApiToken = publisherApiToken;
        config.adminApiToken = adminApiToken;

        TeeBoxServer server = new TeeBoxServer(config);
        server.start();
        return new TestServer(server, "http://127.0.0.1:" + server.getPort(), scriptsDir, dataDir);
    }

    private Map<String, Object> postJson(String url, Map<String, Object> payload, int expectedStatus) throws IOException {
        return postJson(url, payload, expectedStatus, null);
    }

    private Map<String, Object> postJson(String url, Map<String, Object> payload, int expectedStatus, String bearerToken) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        if (bearerToken != null) {
            conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
        }
        byte[] body = gson.toJson(payload).getBytes("UTF-8");
        OutputStream out = conn.getOutputStream();
        try {
            out.write(body);
        } finally {
            out.close();
        }
        int status = conn.getResponseCode();
        Assert.assertEquals(expectedStatus, status);
        return readJsonMap(conn);
    }

    /** POST a JSON body as written, for numbers Gson would not write (1e999). */
    private Map<String, Object> postRawJson(String url, String json, int expectedStatus) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        OutputStream out = conn.getOutputStream();
        try {
            out.write(json.getBytes("UTF-8"));
        } finally {
            out.close();
        }
        int status = conn.getResponseCode();
        Assert.assertEquals(expectedStatus, status);
        InputStream input = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        try {
            return gson.fromJson(readAll(input), mapType);
        } finally {
            input.close();
            conn.disconnect();
        }
    }

    /** POST with an empty body, assert a 302, and return the Location header. */
    private String postExpectingRedirect(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod("POST");
        int code = conn.getResponseCode();
        String location = conn.getHeaderField("Location");
        conn.disconnect();
        Assert.assertEquals(302, code);
        Assert.assertNotNull(location);
        return location;
    }

    private int postForm(String url, String formBody, String bearerToken) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        if (bearerToken != null) {
            conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
        }
        OutputStream out = conn.getOutputStream();
        try {
            out.write(formBody.getBytes("UTF-8"));
        } finally {
            out.close();
        }
        int code = conn.getResponseCode();
        conn.disconnect();
        return code;
    }

    private List<String> versionLabels(Map<String, Object> scriptDetail) {
        List<String> out = new ArrayList<String>();
        Object versions = scriptDetail.get("versions");
        if (versions instanceof List) {
            for (Object item : (List<?>) versions) {
                if (item instanceof Map) {
                    out.add(String.valueOf(((Map<?, ?>) item).get("version")));
                }
            }
        }
        return out;
    }

    private double resultValue(Map<String, Object> runResult, String key) {
        Map<?, ?> data = (Map<?, ?>) runResult.get("resultData");
        return ((Number) data.get(key)).doubleValue();
    }

    private Map<String, Object> getJsonMap(String url, int expectedStatus) throws IOException {
        return getJsonMap(url, expectedStatus, null);
    }

    private Map<String, Object> getJsonMap(String url, int expectedStatus, String bearerToken) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("GET");
        if (bearerToken != null) {
            conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
        }
        int status = conn.getResponseCode();
        Assert.assertEquals(expectedStatus, status);
        return readJsonMap(conn);
    }

    private List<Map<String, Object>> getJsonList(String url, int expectedStatus) throws IOException {
        return getJsonList(url, expectedStatus, null);
    }

    private List<Map<String, Object>> getJsonList(String url, int expectedStatus, String bearerToken) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("GET");
        if (bearerToken != null) {
            conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
        }
        int status = conn.getResponseCode();
        Assert.assertEquals(expectedStatus, status);
        return readJsonList(conn);
    }

    private void assertStatus(String url, String method, Map<String, Object> payload, String bearerToken, int expectedStatus) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        if (bearerToken != null) {
            conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
        }
        if (payload != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] body = gson.toJson(payload).getBytes("UTF-8");
            OutputStream out = conn.getOutputStream();
            try {
                out.write(body);
            } finally {
                out.close();
            }
        }
        int status = conn.getResponseCode();
        Assert.assertEquals(expectedStatus, status);
        InputStream input = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (input != null) {
            try {
                readAll(input);
            } finally {
                input.close();
            }
        }
        conn.disconnect();
    }

    private String getHtml(String url, int expectedStatus) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("GET");
        int status = conn.getResponseCode();
        Assert.assertEquals(expectedStatus, status);
        InputStream input = conn.getInputStream();
        try {
            return readAll(input);
        } finally {
            input.close();
            conn.disconnect();
        }
    }

    /** POST JSON expecting an error status; returns the error body. */
    private String postJsonError(String url, Map<String, Object> payload, int expectedStatus) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        OutputStream out = conn.getOutputStream();
        try {
            out.write(gson.toJson(payload).getBytes("UTF-8"));
        } finally {
            out.close();
        }
        Assert.assertEquals(expectedStatus, conn.getResponseCode());
        InputStream input = conn.getErrorStream();
        try {
            return input != null ? readAll(input) : "";
        } finally {
            if (input != null) {
                input.close();
            }
            conn.disconnect();
        }
    }

    private Map<String, Object> readJsonMap(HttpURLConnection conn) throws IOException {
        InputStream input = conn.getInputStream();
        try {
            String json = readAll(input);
            return gson.fromJson(json, mapType);
        } finally {
            input.close();
            conn.disconnect();
        }
    }

    private List<Map<String, Object>> readJsonList(HttpURLConnection conn) throws IOException {
        InputStream input = conn.getInputStream();
        try {
            String json = readAll(input);
            return gson.fromJson(json, listType);
        } finally {
            input.close();
            conn.disconnect();
        }
    }

    private String readAll(InputStream input) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int len;
        while ((len = input.read(buffer)) != -1) {
            baos.write(buffer, 0, len);
        }
        return baos.toString("UTF-8");
    }

    private static class TestServer {
        private final TeeBoxServer server;
        private final String baseUrl;
        private final File scriptsDir;
        private final File dataDir;

        private TestServer(TeeBoxServer server, String baseUrl, File scriptsDir, File dataDir) {
            this.server = server;
            this.baseUrl = baseUrl;
            this.scriptsDir = scriptsDir;
            this.dataDir = dataDir;
        }

        private String script(String name) {
            return new File(scriptsDir, name + ".sh").getAbsolutePath();
        }

        private void close() {
            server.stop();
        }
    }

    private static void writeScript(File dir, String name, String body) throws IOException {
        File script = new File(dir, name + ".sh");
        java.io.FileOutputStream out = new java.io.FileOutputStream(script);
        try {
            out.write(("#!/bin/sh\n" + body + "\n").getBytes("UTF-8"));
        } finally {
            out.close();
        }
        script.setExecutable(true);
    }

    private static void restoreProperty(String name, String value) {
        if (value == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, value);
        }
    }
}
