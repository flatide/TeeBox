package com.flatide.tests;

import com.flatide.teebox.TeeBoxServer;
import com.flatide.teebox.TeeBoxConfig;
import com.flatide.teebox.RunInfo;
import com.flatide.teebox.RunStatus;

import org.junit.Assert;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpCookie;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.file.Files;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Integration coverage for multi-user admin-UI authentication + per-script ownership.
 * Roster is provisioned by writing users.json before the server starts.
 */
public class TeeBoxMultiUserUiTest {

    private static final String SCRIPT_BODY = "return {\"v\": 1}\n";

    @Test
    public void inputDefinitionsRespectOwnershipAndMonitorVisibility() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-inputs-ownership").toFile();
        writeRoster(dataDir, "[{\"username\":\"admin\",\"role\":\"admin\"},"
                + "{\"username\":\"alice\",\"role\":\"user\"},{\"username\":\"bob\",\"role\":\"user\"},"
                + "{\"username\":\"monitor\",\"role\":\"monitor\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String alice = login(base, "alice", "alice-pw");
            String bob = login(base, "bob", "bob-pw");
            String monitor = login(base, "monitor", "monitor-pw");
            String admin = login(base, "admin", "admin-pw");
            String schema = "{\"type\":\"object\",\"properties\":{\"file\":{\"type\":\"string\",\"description\":\"Input file\"}}}";
            assertRedirect("register owned input definition", postForm(base, "/admin/scripts/register",
                    "scriptId=defined&content=" + enc(SCRIPT_BODY) + "&inputSchemaJson=" + enc(schema), alice));
            Assert.assertTrue(getBody(base, "/admin/scripts/defined/inputs?version=1", monitor).contains("Input file"));
            String readOnly = getBody(base, "/admin/scripts/defined", monitor);
            Assert.assertTrue(readOnly.contains("Inputs (1)"));
            Assert.assertFalse(readOnly.contains("data-inputs-save"));
            assertForbidden("other user changes definition", postForm(base, "/admin/scripts/inputs/defined",
                    "version=1&inputSchemaJson=", bob));
            assertForbidden("monitor changes definition", postForm(base, "/admin/scripts/inputs/defined",
                    "version=1&inputSchemaJson=", monitor));
            assertForbidden("monitor registers a version with inputs", postForm(base, "/admin/scripts/register",
                    "scriptId=defined&content=" + enc(SCRIPT_BODY) + "&inputSchemaJson={}", monitor));
            assertRedirect("owner updates definition", postForm(base, "/admin/scripts/inputs/defined",
                    "version=1&inputSchemaJson={}", alice));
            assertRedirect("admin removes definition", postForm(base, "/admin/scripts/inputs/defined",
                    "version=1&inputSchemaJson=", admin));
            Assert.assertFalse(server.getRunManager().getScriptInputs("defined", "1").hasInputSchema);
        } finally {
            server.stop();
        }
    }

    @Test
    public void ownershipGovernsAdminUiActions() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-multiuser").toFile();
        writeRoster(dataDir, "[{\"username\":\"admin\",\"role\":\"admin\"},"
                + "{\"username\":\"alice\",\"role\":\"user\"},"
                + "{\"username\":\"bob\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            // --- alice: first login registers her password, then owns what she registers ---
            String alice = login(base, "alice", "alice-pw");
            Assert.assertNotNull("alice first login should succeed", alice);

            // Wrong password now rejected (password was set on first login).
            Assert.assertNull("second login with wrong password rejected", login(base, "alice", "nope"));

            assertRedirect("alice registers her script", postForm(base, "/admin/scripts/register",
                    "scriptId=alice_script&content=" + enc(SCRIPT_BODY) + "&activate=on", alice));
            assertRedirect("alice runs her script", postForm(base, "/admin/submit",
                    "scriptId=alice_script&propsJson=" + enc("{}") + "&maxIterations=1000", alice));
            assertRedirect("alice edits her script source", postForm(base, "/admin/scripts/update-source",
                    "scriptId=alice_script&version=1&content=" + enc(SCRIPT_BODY), alice));
            Assert.assertTrue("regular owner should receive the debugger action for owned source",
                    getBody(base, "/admin/scripts/alice_script?version=1", alice)
                        .contains("/admin/scripts/alice_script/debug"));

            // --- bob: cannot touch alice's script ---
            String bob = login(base, "bob", "bob-pw");
            Assert.assertNotNull("bob first login should succeed", bob);

            assertForbidden("bob edits alice's script", postForm(base, "/admin/scripts/update-source",
                    "scriptId=alice_script&version=1&content=" + enc(SCRIPT_BODY), bob));
            assertForbidden("bob activates alice's script", postForm(base, "/admin/scripts/activate/alice_script",
                    "version=1", bob));
            assertForbidden("bob deletes alice's script", postForm(base, "/admin/scripts/delete/alice_script",
                    "", bob));
            assertForbidden("bob runs alice's script", postForm(base, "/admin/submit",
                    "scriptId=alice_script&propsJson=" + enc("{}") + "&maxIterations=1000", bob));

            // bob owns what he registers.
            assertRedirect("bob registers his script", postForm(base, "/admin/scripts/register",
                    "scriptId=bob_script&content=" + enc(SCRIPT_BODY) + "&activate=on", bob));
            assertRedirect("bob edits his own script", postForm(base, "/admin/scripts/update-source",
                    "scriptId=bob_script&version=1&content=" + enc(SCRIPT_BODY), bob));

            // bob is not an admin: server control is denied.
            assertForbidden("bob attempts shutdown", postForm(base, "/admin/shutdown", "", bob));

            // --- admin: may act on any script ---
            String admin = login(base, "admin", "admin-pw");
            Assert.assertNotNull("admin first login should succeed", admin);
            Assert.assertTrue("admin script editor has no Debug action",
                    getBody(base, "/admin/scripts/alice_script?version=1", admin)
                        .contains("formaction='/admin/scripts/alice_script/debug'"));
            assertRedirect("admin edits alice's script", postForm(base, "/admin/scripts/update-source",
                    "scriptId=alice_script&version=1&content=" + enc(SCRIPT_BODY), admin));
            assertRedirect("admin deletes alice's script", postForm(base, "/admin/scripts/delete/alice_script",
                    "", admin));

            // --- unauthenticated POST is redirected to login, not executed ---
            int anon = postForm(base, "/admin/scripts/delete/bob_script", "", null);
            Assert.assertTrue("anonymous mutating POST should redirect to login, got " + anon,
                    anon >= 300 && anon < 400);
        } finally {
            server.stop();
        }
    }

    @Test
    public void adminCanTransferScriptOwnershipFromScriptPage() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-owner-transfer").toFile();
        writeRoster(dataDir, "[{\"username\":\"admin\",\"role\":\"admin\"},"
                + "{\"username\":\"alice\",\"role\":\"user\"},"
                + "{\"username\":\"bob\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String alice = login(base, "alice", "alice-pw");
            String bob = login(base, "bob", "bob-pw");
            String admin = login(base, "admin", "admin-pw");

            assertRedirect("alice registers her script", postForm(base, "/admin/scripts/register",
                    "scriptId=transfer_script&content=" + enc(SCRIPT_BODY) + "&activate=on", alice));

            String alicePage = getBody(base, "/admin/scripts/transfer_script?version=1", alice);
            Assert.assertFalse("regular owner must not see the ownership-transfer form",
                    alicePage.contains("/admin/scripts/owner/transfer_script"));

            String adminPage = getBody(base, "/admin/scripts/transfer_script?version=1", admin);
            Assert.assertTrue("admin should see the ownership-transfer form",
                    adminPage.contains("action='/admin/scripts/owner/transfer_script'"));
            Assert.assertTrue("current owner should be selected",
                    adminPage.contains("<option value=\"alice\" selected>alice (user)</option>"));
            Assert.assertTrue("registered target user should be selectable",
                    adminPage.contains("<option value=\"bob\">bob (user)</option>"));

            assertForbidden("regular owner cannot transfer ownership", postForm(base,
                    "/admin/scripts/owner/transfer_script", "owner=bob", alice));

            String[] unknown = postFormWithBody(base, "/admin/scripts/owner/transfer_script",
                    "owner=missing_user", admin);
            Assert.assertEquals("unknown owner should be rejected", "400", unknown[0]);
            Assert.assertTrue("unknown-owner error should identify the target",
                    unknown[1].contains("Unknown owner: missing_user"));

            assertRedirect("admin transfers ownership to bob", postForm(base,
                    "/admin/scripts/owner/transfer_script", "owner=bob", admin));
            Assert.assertEquals("bob", server.getRunManager().getScript("transfer_script").owner);

            String transferredPage = getBody(base, "/admin/scripts/transfer_script?version=1", admin);
            Assert.assertTrue("new owner should be selected after transfer",
                    transferredPage.contains("<option value=\"bob\" selected>bob (user)</option>"));

            assertForbidden("previous owner loses write access immediately", postForm(base,
                    "/admin/scripts/update-source",
                    "scriptId=transfer_script&version=1&content=" + enc(SCRIPT_BODY), alice));
            assertRedirect("new owner gains write access immediately", postForm(base,
                    "/admin/scripts/update-source",
                    "scriptId=transfer_script&version=1&content=" + enc(SCRIPT_BODY), bob));

            server.stop();
            server = startServer(dataDir);
            base = "http://127.0.0.1:" + server.getPort();
            Assert.assertEquals("owner transfer should survive restart", "bob",
                    server.getRunManager().getScript("transfer_script").owner);
            String bobAfterRestart = login(base, "bob", "bob-pw");
            assertRedirect("persisted owner can still edit after restart", postForm(base,
                    "/admin/scripts/update-source",
                    "scriptId=transfer_script&version=1&content=" + enc(SCRIPT_BODY), bobAfterRestart));
        } finally {
            server.stop();
        }
    }

    @Test
    public void userCanDebugOnlyOwnedScriptAndOwnUiRun() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-user-debug").toFile();
        writeRoster(dataDir, "[{\"username\":\"admin\",\"role\":\"admin\"},"
                + "{\"username\":\"alice\",\"role\":\"user\"},"
                + "{\"username\":\"bob\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String alice = login(base, "alice", "alice-pw");
            String bob = login(base, "bob", "bob-pw");
            String admin = login(base, "admin", "admin-pw");

            assertRedirect("alice registers her debug source", postForm(base,
                    "/admin/scripts/register", "scriptId=alice_debug&content="
                    + enc(SCRIPT_BODY) + "&activate=on", alice));
            String sourcePage = getBody(base, "/admin/scripts/alice_debug?version=1", alice);
            Assert.assertTrue("owner sees Version Source Debug action",
                    sourcePage.contains("formaction='/admin/scripts/alice_debug/debug'"));
            Assert.assertFalse("another user must not see the source Debug action",
                    getBody(base, "/admin/scripts/alice_debug?version=1", bob)
                        .contains("formaction='/admin/scripts/alice_debug/debug'"));
            assertForbidden("another user cannot forge source Debug POST", postForm(base,
                    "/admin/scripts/alice_debug/debug",
                    "debugVersion=1&content=" + enc(SCRIPT_BODY) + "&propsJson=" + enc("{}"), bob));

            String runLocation = postFormLocation(base, "/admin/submit",
                    "scriptId=alice_debug&propsJson=" + enc("{}") + "&maxIterations=1000", alice);
            String runId = runLocation.substring(runLocation.lastIndexOf('/') + 1);
            awaitTerminal(server, runId);
            Assert.assertTrue("owner sees Debug Re-run on their terminal UI Run",
                    getBody(base, "/admin/runs/" + runId, alice).contains("Debug Re-run"));
            assertForbidden("another user cannot debug alice's Run", postForm(base,
                    "/admin/runs/" + runId + "/debug", "", bob));

            String debugLocation = postFormLocation(base, "/admin/runs/" + runId + "/debug", "", alice);
            String debugSessionId = debugLocation.substring(debugLocation.lastIndexOf('/') + 1);
            Assert.assertEquals("owner can enter the debug console", 200,
                    get(base, "/admin/debug/" + debugSessionId, alice));
            Assert.assertNull("debugger polling does not renew the session",
                    responseCookie(base, debugLocation + "/state", alice, null, 200));
            assertForbidden("another user cannot inspect alice's debug console",
                    get(base, "/admin/debug/" + debugSessionId, bob));
            Assert.assertTrue("owner's Debug list contains their session",
                    getBody(base, "/admin/debug", alice).contains(debugSessionId));
            Assert.assertFalse("another user's Debug list hides alice's session",
                    getBody(base, "/admin/debug", bob).contains(debugSessionId));
            Assert.assertEquals("admin retains access to every debug session", 200,
                    get(base, "/admin/debug/" + debugSessionId, admin));

            String scriptDebugLocation = postFormLocation(base,
                    "/admin/scripts/alice_debug/debug",
                    "debugVersion=1&content=" + enc(SCRIPT_BODY) + "&propsJson=" + enc("{}"), alice);
            Assert.assertTrue("owner can start transient Version Source debugging",
                    scriptDebugLocation.startsWith("/admin/debug/"));

            String apiSubmit = postFormWithBody(base, "/api/client/scripts/alice_debug/runs",
                    "{\"props\": {}}", null)[1];
            int idStart = apiSubmit.indexOf("run-");
            String apiRunId = apiSubmit.substring(idStart, apiSubmit.indexOf('"', idStart));
            awaitTerminal(server, apiRunId);
            assertForbidden("API-origin Run remains admin-only even on alice's script",
                    postForm(base, "/admin/runs/" + apiRunId + "/debug", "", alice));
        } finally {
            server.stop();
        }
    }

    @Test
    public void monitorCanReadScriptsAndNormalRunsButCannotMutateOrViewDebug() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-monitor-role").toFile();
        writeRoster(dataDir, "[{\"username\":\"admin\",\"role\":\"admin\"},"
                + "{\"username\":\"watcher\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String watcher = login(base, "watcher", "watcher-pw");
            String admin = login(base, "admin", "admin-pw");
            assertRedirect("watcher creates source before becoming monitor", postForm(base,
                    "/admin/scripts/register", "scriptId=watched_script&content="
                    + enc(SCRIPT_BODY) + "&activate=on", watcher));
            String runLocation = postFormLocation(base, "/admin/submit",
                    "scriptId=watched_script&propsJson=" + enc("{}") + "&maxIterations=1000", watcher);
            String runId = runLocation.substring(runLocation.lastIndexOf('/') + 1);
            awaitTerminal(server, runId);

            assertRedirect("admin changes watcher to monitor", postForm(base,
                    "/admin/users/role", "username=watcher&role=monitor", admin));
            assertRedirect("role change invalidates the old session", get(base, "/admin", watcher));
            watcher = login(base, "watcher", "watcher-pw");
            Assert.assertNotNull(watcher);

            Assert.assertEquals("monitor can list scripts", 200, get(base, "/admin/scripts", watcher));
            String scriptPage = getBody(base, "/admin/scripts/watched_script?version=1", watcher);
            Assert.assertTrue("monitor can read script source", scriptPage.contains("return"));
            Assert.assertFalse("monitor has no script Debug action",
                    scriptPage.contains("/admin/scripts/watched_script/debug"));
            Assert.assertEquals("monitor can list normal Runs", 200, get(base, "/admin/runs", watcher));
            Assert.assertEquals("monitor can read a normal Run", 200,
                    get(base, "/admin/runs/" + runId, watcher));
            Assert.assertFalse("monitor Runs page has no Debug origin control",
                    getBody(base, "/admin/runs", watcher).contains("value='debug'"));

            assertForbidden("monitor cannot edit even a formerly owned script", postForm(base,
                    "/admin/scripts/update-source",
                    "scriptId=watched_script&version=1&content=" + enc(SCRIPT_BODY), watcher));
            assertForbidden("monitor cannot execute a script", postForm(base, "/admin/submit",
                    "scriptId=watched_script&propsJson=" + enc("{}") + "&maxIterations=1000", watcher));
            assertForbidden("monitor cannot debug a script", postForm(base,
                    "/admin/scripts/watched_script/debug",
                    "debugVersion=1&content=" + enc(SCRIPT_BODY) + "&propsJson=" + enc("{}"), watcher));
            assertForbidden("monitor cannot debug a Run", postForm(base,
                    "/admin/runs/" + runId + "/debug", "", watcher));

            String debugLocation = postFormLocation(base, "/admin/runs/" + runId + "/debug", "", admin);
            String debugSessionId = debugLocation.substring(debugLocation.lastIndexOf('/') + 1);
            String debugRunId = server.getDebugSessionManager().find(debugSessionId).runId;
            assertForbidden("monitor cannot open the Debug list", get(base, "/admin/debug", watcher));
            assertForbidden("monitor cannot open a debug session",
                    get(base, "/admin/debug/" + debugSessionId, watcher));
            assertForbidden("monitor cannot open a debug-origin Run",
                    get(base, "/admin/runs/" + debugRunId, watcher));
            Assert.assertFalse("forged Debug origin filter returns no debug Runs",
                    getBody(base, "/admin/fragments/all-runs?origin=debug", watcher)
                        .contains(debugRunId));
        } finally {
            server.stop();
        }
    }

    @Test
    public void unauthenticatedAdminGetIsGatedBehindLogin() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-multiuser-getgate").toFile();
        writeRoster(dataDir, "[{\"username\":\"alice\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            // alice logs in and registers a script whose source must not leak to anonymous GET.
            String alice = login(base, "alice", "alice-pw");
            Assert.assertNotNull(alice);
            assertRedirect("alice registers", postForm(base, "/admin/scripts/register",
                    "scriptId=secret_script&content=" + enc(SCRIPT_BODY) + "&activate=on", alice));

            // The login page itself stays reachable without auth.
            Assert.assertEquals("login page GET open", 200, get(base, "/admin/login", null));

            // Every other /admin GET redirects to login for an unauthenticated client (no content leak).
            assertRedirect("anon GET dashboard", get(base, "/admin", null));
            assertRedirect("anon GET scripts list", get(base, "/admin/scripts", null));
            assertRedirect("anon GET script detail (source)", get(base, "/admin/scripts/secret_script", null));
            assertRedirect("anon GET runs", get(base, "/admin/runs", null));

            // A logged-in user can still read.
            Assert.assertEquals("authed GET script detail", 200, get(base, "/admin/scripts/secret_script", alice));
        } finally {
            server.stop();
        }
    }

    @Test
    public void adminSessionCookieRenewsOnlyOnActivity() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-session-renewal").toFile();
        writeRoster(dataDir, "[{\"username\":\"alice\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String touch = "/admin/session/touch";
            Assert.assertFalse(getBody(base, "/admin/login", null).contains(touch));
            Assert.assertNull(responseCookie(base, "/admin", null, null, 302));
            String issued = responseCookie(base, "/admin/login", null, "user=alice&password=alice-pw", 302);
            Assert.assertNotNull(issued);
            HttpCookie session = HttpCookie.parse(issued).get(0);
            Assert.assertEquals("teebox-session-0", session.getName()); // test server config.port
            Assert.assertFalse(session.getValue().isEmpty());
            Assert.assertTrue(session.isHttpOnly());
            Assert.assertEquals("/admin", session.getPath());
            Assert.assertEquals(28800L, session.getMaxAge());
            String cookie = session.getName() + "=" + session.getValue();

            Assert.assertEquals(issued, responseCookie(base, "/admin", cookie, null, 200));
            Assert.assertTrue(getBody(base, "/admin", cookie).contains(touch));
            Assert.assertEquals(issued, responseCookie(base, touch, cookie, "", 204));
            Assert.assertNull(responseCookie(base, "/admin/fragments/nav-counts", cookie, null, 200));
            Assert.assertNull(responseCookie(base, "/admin/debug?auto=1", cookie, null, 200));

            HttpCookie cleared = HttpCookie.parse(responseCookie(base, "/admin/logout", cookie, "", 302)).get(0);
            Assert.assertEquals(session.getName(), cleared.getName());
            Assert.assertEquals(session.getPath(), cleared.getPath());
            Assert.assertEquals(0L, cleared.getMaxAge());
            Assert.assertNull(responseCookie(base, touch, cookie, "", 302));
            Assert.assertNull(responseCookie(base, "/admin/fragments/nav-counts", cookie, null, 302));
        } finally {
            server.stop();
        }
    }

    @Test
    public void scriptEditorIsInjectedIntoAdminScriptPages() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-multiuser-editor").toFile();
        writeRoster(dataDir, "[{\"username\":\"alice\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String alice = login(base, "alice", "alice-pw");
            Assert.assertNotNull(alice);
            assertRedirect("alice registers", postForm(base, "/admin/scripts/register",
                    "scriptId=ed_script&content=" + enc("return {\"ok\": true}\n") + "&activate=on", alice));

            // The script detail page (edit-source) must carry the ported code editor: an upgradable
            // textarea, the syntax-highlight CSS, the verbatim highlighter JS, and the builtin panel data.
            String html = getBody(base, "/admin/scripts/ed_script", alice);
            Assert.assertTrue("textarea marked for upgrade", html.contains("data-pt-editor"));
            Assert.assertTrue("editor CSS inlined (syntax token class)", html.contains(".syn-fn"));
            Assert.assertTrue("editor JS inlined (verbatim highlighter)", html.contains("function highlightSyntax"));
            Assert.assertTrue("builtin panel data inlined", html.contains("BUILTIN_DOCS"));

            // The highlighter + panel must track the language's builtin catalog: the spec v0.10.0
            // Results builtins (FAIL/UNWRAP/OK/ERR/IS_RESULT) and the TeeBox host builtins
            // (SHELL_HOST/STREAM_FILE/THUMBNAIL) are both highlighted and documented in the panel.
            Assert.assertTrue("Results builtins in the highlighter regex",
                    html.contains("FAIL|UNWRAP|OK|ERR|IS_RESULT"));
            Assert.assertTrue("TeeBox host builtins in the highlighter regex",
                    html.contains("STREAM_FILE|THUMBNAIL"));
            Assert.assertTrue("Results category in the panel docs", html.contains("cat: 'Results'"));
            Assert.assertTrue("UNWRAP documented in the panel", html.contains("name: 'UNWRAP'"));
            Assert.assertTrue("TeeBox Host category in the panel docs", html.contains("cat: 'TeeBox Host'"));
            Assert.assertTrue("STREAM_FILE documented in the panel", html.contains("name: 'STREAM_FILE'"));
            // Spec v0.24.0 WORDS (engine 0.32.0) is highlighted and documented like the rest.
            Assert.assertTrue("WORDS in the highlighter regex", html.contains("|SPLIT|WORDS|JOIN|"));
            Assert.assertTrue("WORDS documented in the panel", html.contains("name: 'WORDS'"));
            // Spec v0.25.0 (engine 0.33.0): the TO_NUMBER entry documents the decimal-numeral rule.
            Assert.assertTrue("TO_NUMBER panel entry at spec v0.25.0",
                    html.contains("desc: 'Convert a decimal numeral to a number (spec v0.25.0)"));
            // Spec v0.26.0 FILE_LINES (engine 0.35.0) is highlighted and documented like the rest, and
            // READ_FILE's entry points at it for large files.
            Assert.assertTrue("FILE_LINES in the highlighter regex", html.contains("|READ_LINES|FILE_LINES|"));
            Assert.assertTrue("FILE_LINES documented in the panel", html.contains("name: 'FILE_LINES'"));
            Assert.assertTrue("READ_FILE panel entry points at FILE_LINES",
                    html.contains("for large files use FILE_LINES (spec v0.26.0)"));
            // Spec v0.27.0 (engine 0.36.0): LIST_DIR takes a name pattern, and LIST_DIR_NAMES is
            // highlighted and documented like the rest.
            Assert.assertTrue("LIST_DIR_NAMES in the highlighter regex", html.contains("|LIST_DIR|LIST_DIR_NAMES|"));
            Assert.assertTrue("LIST_DIR panel entry at spec v0.46.0", html.contains("sig: 'LIST_DIR(path, [pattern], [options])'"));
            Assert.assertTrue("LIST_DIR_NAMES documented in the panel", html.contains("name: 'LIST_DIR_NAMES'"));
            // Spec v0.28.0 (engine 0.37.0): LIST_DIR_NAMES returns each entry's name and type.
            Assert.assertTrue("LIST_DIR_NAMES panel entry at spec v0.28.0",
                    html.contains("' .value = an array of {name, type}, sorted by name; type is \"file\", \"dir\" or \"link\".'"));
            // Spec v0.29.0 (engine 0.38.0): REGEX_FIND returns a match object; REGEX_FIND_ALL every match.
            Assert.assertTrue("REGEX_FIND panel entry at spec v0.29.0",
                    html.contains("returns: 'A match object {match, position, groups, named}: "));
            Assert.assertTrue("REGEX_FIND_ALL documented in the panel", html.contains("name: 'REGEX_FIND_ALL'"));
            Assert.assertTrue("REGEX_FIND_ALL sample output", html.contains("output: '1 42\\n8 7'"));
            // Spec v0.30.0 (engine 0.39.0): rounding to digits, TRUNC, FORMAT and PRINTF.
            Assert.assertTrue("ROUND panel entry at spec v0.30.0", html.contains("sig: 'ROUND(n, [digits])'"));
            Assert.assertTrue("TRUNC documented in the panel", html.contains("name: 'TRUNC'"));
            Assert.assertTrue("FORMAT documented in the panel", html.contains("name: 'FORMAT'"));
            Assert.assertTrue("PRINTF documented in the panel", html.contains("name: 'PRINTF'"));
            // Spec v0.31.0 (engine 0.40.0): number patterns, TEXT and ALIGN_*.
            Assert.assertTrue("PRINTF sample output", html.contains("output: 'Total: 1,234.50 won (45.6%)'"));
            Assert.assertTrue("TEXT documented in the panel", html.contains("sig: 'TEXT(n, pattern)'"));
            Assert.assertTrue("ALIGN_LEFT documented in the panel", html.contains("sig: 'ALIGN_LEFT(value, width)'"));
            Assert.assertTrue("ALIGN_RIGHT documented in the panel", html.contains("sig: 'ALIGN_RIGHT(value, width)'"));
            Assert.assertTrue("ALIGN_CENTER documented in the panel", html.contains("sig: 'ALIGN_CENTER(value, width)'"));
            Assert.assertTrue("ALIGN_LEFT counts Hangul as two columns", html.contains("output: '[ab   ] [사과  ]'"));
            // Spec v0.36.0 (engine 0.45.0): numbers are finite, so JSON can write every value
            // (spec v0.32.0's Infinity/NaN notes are gone), and SUM, MAX and MIN take arrays.
            Assert.assertTrue("JSON_FORMAT panel entry at spec v0.36.0", html.contains(
                    "fails: 'None: every value can be written, since numbers are finite (spec v0.36.0).'"));
            Assert.assertFalse("no Infinity notes left in the panel", html.contains("holds Infinity, -Infinity or NaN"));
            Assert.assertTrue("MIN panel entry at spec v0.36.0", html.contains(
                    "so MIN(prices) is the lowest price (spec v0.36.0).'"));
            // Spec v0.38.0 (engine 0.50.0): HAS_KEY follows keys, and GET reads what may not be there.
            Assert.assertTrue("HAS_KEY panel entry at spec v0.38.0", html.contains("sig: 'HAS_KEY(obj, key, ...)'"));
            Assert.assertTrue("HAS_KEY sample output", html.contains("output: 'true false'"));
            Assert.assertTrue("GET documented in the panel", html.contains("sig: 'GET(obj, key, ...)'"));
            Assert.assertTrue("GET sample output", html.contains("output: '0 { \"c\": 1 }'"));
            Assert.assertTrue("GET highlighted as a built-in", html.contains("|HAS_KEY|GET|KEYS|"));
            // Spec v0.39.0 (engine 0.51.0): STOP_THREAD and KILL_THREAD end threads of a multi block.
            // Spec v0.40.0 (engine 0.52.0): one key or an array of keys, and a reason.
            Assert.assertTrue("STOP_THREAD documented in the panel", html.contains("sig: 'STOP_THREAD(keys, [reason])'"));
            Assert.assertTrue("STOP_THREAD sample output", html.contains("output: 'count: enough\\nstopped 3'"));
            Assert.assertTrue("KILL_THREAD documented in the panel", html.contains("sig: 'KILL_THREAD(keys, [reason])'"));
            Assert.assertTrue("KILL_THREAD sample output", html.contains("output: 'stopped not needed'"));
            Assert.assertTrue("STOP_THREAD/KILL_THREAD highlighted as built-ins", html.contains("|TIME|STOP_THREAD|KILL_THREAD|"));
            Assert.assertTrue("SLEEP panel entry at spec v0.36.0", html.contains(
                    "fails: 'Runtime error if ms is not a number or is negative (spec v0.36.0).'"));
            // Spec v0.33.0 (engine 0.42.0): integers run to ±9,007,199,254,740,991.
            Assert.assertTrue("RANDOM panel entry at spec v0.33.0", html.contains(
                    "a bound is not an integer within ±9,007,199,254,740,991, or min > max.'"));
            Assert.assertTrue("MILTIME is an integer", html.contains("returns: 'An integer (epoch milliseconds).'"));
            // Spec v0.34.0 (engine 0.43.0): positions must be integers in range.
            Assert.assertTrue("SUBSTRING panel entry at spec v0.34.0", html.contains(
                    "start is not an integer of 1 or more, or length is not an integer of 0 or more (spec v0.34.0).'"));
            Assert.assertTrue("SLICE panel entry at spec v0.34.0", html.contains(
                    "start is not an integer of 1 or more, or count is not an integer of 0 or more (spec v0.34.0).'"));
            // Spec v0.35.0 (engine 0.44.0): JSON_PARSE refuses numbers too large to represent.
            Assert.assertTrue("JSON_PARSE panel entry at spec v0.35.0", html.contains(
                    "or holds a number too large to represent such as 1e999 (spec v0.35.0); that does NOT stop the script.'"));
            Assert.assertTrue("READ_JSON_FILE panel entry at spec v0.35.0", html.contains(
                    "or it holds a number too large to represent such as 1e999 (spec v0.35.0); that does NOT stop the script.'"));
            // A path or a text that is not a string stops the script in these.
            for (String name : List.of("SHELL_CTX", "JSON_PARSE", "FILE_EXISTS", "FILE_INFO", "READ_JSON_FILE", "WRITE_FILE",
                    "WRITE_JSON_FILE", "WRITE_LINES", "APPEND_FILE", "MKDIR", "DELETE_FILE")) {
                Assert.assertTrue(name + " panel entry says what stops the script", Pattern.compile(
                        "name: '" + name + "',.* fails: 'Runtime error if ").matcher(html).find());
            }
            // Each sample's output is shown under it as TeeBox prints it (the engine's own messages,
            // not the playground's), marked when it varies per run or depends on the server.
            Assert.assertTrue("sample outputs rendered in the panel", html.contains("pt-fn-output"));
            Assert.assertTrue("SUM sample output", html.contains("sample: 'PRINT(SUM(1, 2, 3), SUM([1, 2, 3]))', output: '6 6'"));
            Assert.assertTrue("FAIL sample output is the engine's message", html.contains(
                    "output: 'Runtime Error at line 3:5: config parse failed: Invalid JSON: expected object key at position 1'"));
            Assert.assertTrue("outputs that vary per run are marked", html.contains("outputNote: 'varies'"));

            // The builtin panel is hidden by default and toggled by the ƒ button pinned to the
            // editor's top-right (TeeBox addition); the choice persists via localStorage.
            Assert.assertTrue("panel toggle wiring shipped (JS + CSS)", html.contains("pt-fn-toggle"));
            Assert.assertTrue("panel visibility persisted per browser", html.contains("teebox-fn-panel"));
            Assert.assertTrue("panel toggle function present", html.contains("function wirePanelToggle"));

            // The editor pre-check runs client-side via the inlined propertee-js bundle
            // (checkScript), seeded with the Java-runtime-enumerated known-name set so the client
            // and server lints can never disagree; the server validate endpoint stays the fallback.
            Assert.assertTrue("propertee-js bundle inlined (checkScript chain)",
                    html.contains("lintUnknownFunctions"));
            // Keep the copied browser bundle at the same import-capable grammar level as the Java
            // runtime. A pre-import bundle silently tokenized import/as as identifiers and then
            // rejected zero-argument qualified calls such as alias::init() at the closing ')'.
            Assert.assertTrue("embedded checker recognizes the import keyword",
                    html.contains("ProperTeeLexer.K_IMPORT ="));
            Assert.assertTrue("embedded parser recognizes qualified module calls",
                    html.contains("localctx.moduleAlias = this.match(ProperTeeParser.ID)"));
            Assert.assertTrue("embedded visitor dispatches qualified module calls",
                    html.contains("if (ctx.moduleAlias)"));
            // ...and at the same builtin catalog level (spec v0.24.0).
            Assert.assertTrue("embedded visitor carries the spec v0.24.0 WORDS builtin",
                    html.contains("'WORDS': (str) =>"));
            Assert.assertTrue("embedded visitor carries the spec v0.25.0 TO_NUMBER rule",
                    html.contains("if (!DECIMAL_NUMERAL.test(text))"));
            // Spec v0.26.0: the bundle knows FILE_LINES as a builtin (a stub there — the browser has no
            // files — but a known name, so the client-side lint does not flag it).
            Assert.assertTrue("embedded visitor carries the spec v0.26.0 FILE_LINES builtin",
                    html.contains("this.functions['FILE_LINES'] = () => {"));
            Assert.assertTrue("embedded visitor knows the spec v0.27.0 LIST_DIR_NAMES builtin",
                    html.contains("'LIST_DIR', 'LIST_DIR_NAMES', 'DELETE_FILE'"));
            Assert.assertTrue("client-first check wired", html.contains("ptClientCheck"));
            int knownStart = html.indexOf("var PT_KNOWN=[");
            Assert.assertTrue("runtime known-name set rendered", knownStart >= 0);
            String knownList = html.substring(knownStart, html.indexOf("];", knownStart));
            Assert.assertTrue("TeeBox host builtins in the injected known set",
                    knownList.contains("'STREAM_FILE'") && knownList.contains("'THUMBNAIL'"));
            Assert.assertTrue("engine builtins in the injected known set", knownList.contains("'SHELL'"));
            // Every function a run can call is highlighted and has an entry in the panel, and no other.
            String known = String.join(" ", names("'([A-Z_]+)'", knownList));
            Assert.assertTrue("SHELL_HOST in the injected known set", known.contains(" SHELL_HOST "));
            String highlighted = String.join("|", names("builtins \\+?= '([A-Z_|]+)'", html));
            Assert.assertEquals("functions highlighted", known,
                    String.join(" ", names("([A-Z_]+)", highlighted)));
            Assert.assertEquals("functions documented", known,
                    String.join(" ", names("\\{ name: '([A-Z_]+)', sig: ", html)));
            Assert.assertTrue("engine 0.32.0 WORDS in the injected known set", knownList.contains("'WORDS'"));
            Assert.assertTrue("engine 0.35.0 FILE_LINES in the injected known set",
                    knownList.contains("'FILE_LINES'"));
            Assert.assertTrue("engine 0.36.0 LIST_DIR_NAMES in the injected known set",
                    knownList.contains("'LIST_DIR_NAMES'"));


            // The Active Version Source card is now the single edit + add-version surface: the separate
            // "Add New Version" card is gone, and it carries both a "Save" (overwrite active) and a
            // "Save as new version" button that overrides the form action to the register endpoint.
            Assert.assertTrue("save-as-new-version button present", html.contains("Save as new version"));
            Assert.assertTrue("new-version button targets the register endpoint",
                    html.contains("formaction='/admin/scripts/register'"));
            Assert.assertFalse("the standalone Add New Version card is removed", html.contains("Add New Version"));
            Assert.assertTrue("editor is given more rows", html.contains("rows='24'"));

            // The heavy editor JS is only on editor pages — the dashboard stays lean.
            String dashboard = getBody(base, "/admin", alice);
            Assert.assertFalse("editor JS should not bloat non-editor pages",
                    dashboard.contains("function highlightSyntax"));
            Assert.assertFalse("the propertee-js bundle should not bloat non-editor pages",
                    dashboard.contains("lintUnknownFunctions"));
        } finally {
            server.stop();
        }
    }

    @Test
    public void activeSourceSaveAsNewVersionAddsVersionWithoutChangingActive() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-multiuser-addver").toFile();
        writeRoster(dataDir, "[{\"username\":\"alice\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String alice = login(base, "alice", "alice-pw");
            Assert.assertNotNull(alice);
            // First version registers and auto-activates.
            assertRedirect("alice registers v1", postForm(base, "/admin/scripts/register",
                    "scriptId=av_script&content=" + enc("PRINT(\"one\")\n") + "&activate=on", alice));
            String before = getBody(base, "/admin/scripts/av_script", alice);
            Assert.assertTrue("one version to start", before.contains("Versions (1)"));

            // "Save as new version" = POST the editor content to the register endpoint with a blank
            // version (auto next #) and no activate: a new version is added, the active one is unchanged.
            assertRedirect("alice saves as a new version", postForm(base, "/admin/scripts/register",
                    "scriptId=av_script&content=" + enc("PRINT(\"two\")\n") + "&description=" + enc("second"), alice));
            String after = getBody(base, "/admin/scripts/av_script", alice);
            Assert.assertTrue("a second version was added", after.contains("Versions (2)"));
            Assert.assertTrue("the active version is unchanged (still 1)", after.contains("active (1)"));

            // "Save" = POST to update-source overwrites the active version in place (no new version).
            assertRedirect("alice overwrites the active version", postForm(base, "/admin/scripts/update-source",
                    "scriptId=av_script&version=1&content=" + enc("PRINT(\"one-edited\")\n"), alice));
            String edited = getBody(base, "/admin/scripts/av_script", alice);
            Assert.assertTrue("still two versions after an in-place save", edited.contains("Versions (2)"));
            Assert.assertTrue("active source reflects the in-place edit", edited.contains("one-edited"));
        } finally {
            server.stop();
        }
    }

    @Test
    public void inactiveVersionIsSelectableAndEditableFromVersionsList() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-multiuser-editver").toFile();
        writeRoster(dataDir, "[{\"username\":\"alice\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String alice = login(base, "alice", "alice-pw");
            Assert.assertNotNull(alice);
            // v1 (active), then a v2 that is NOT activated.
            assertRedirect("register v1", postForm(base, "/admin/scripts/register",
                    "scriptId=ev_script&content=" + enc("PRINT(\"one\")\n") + "&activate=on", alice));
            assertRedirect("add v2 (not active)", postForm(base, "/admin/scripts/register",
                    "scriptId=ev_script&content=" + enc("PRINT(\"two\")\n"), alice));

            // Default page: edits the active version (1); the versions list offers an Edit link to v2.
            String def = getBody(base, "/admin/scripts/ev_script", alice);
            Assert.assertTrue("default targets the active version", def.contains("Version Source (1)"));
            Assert.assertTrue("default Save overwrites v1", def.contains("Overwrite version 1 in place"));
            Assert.assertTrue("versions list links to edit v2", def.contains("?version=2"));

            // Selecting v2 (the inactive version) opens it in the editor and Save overwrites v2.
            String v2 = getBody(base, "/admin/scripts/ev_script?version=2", alice);
            Assert.assertTrue("selected version shown", v2.contains("Version Source (2)"));
            Assert.assertTrue("selected version marked inactive", v2.contains("inactive"));
            Assert.assertTrue("v2 content is loaded", v2.contains("PRINT(&quot;two&quot;)"));
            Assert.assertTrue("Save overwrites v2, not the active one", v2.contains("Overwrite version 2 in place"));

            // Overwrite the inactive v2 in place; v1 stays active, v2 reflects the edit.
            assertRedirect("edit the inactive v2", postForm(base, "/admin/scripts/update-source",
                    "scriptId=ev_script&version=2&content=" + enc("PRINT(\"two-edited\")\n"), alice));
            String v2b = getBody(base, "/admin/scripts/ev_script?version=2", alice);
            Assert.assertTrue("v2 shows the edit", v2b.contains("PRINT(&quot;two-edited&quot;)"));
            Assert.assertTrue("the active version is still 1", v2b.contains("active (1)"));
            String v1 = getBody(base, "/admin/scripts/ev_script?version=1", alice);
            Assert.assertTrue("v1 is untouched by the v2 edit", v1.contains("PRINT(&quot;one&quot;)"));
        } finally {
            server.stop();
        }
    }

    @Test
    public void firstRegistrationCreatesInactiveShellThenCodeIsAddedSeparately() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-multiuser-shell").toFile();
        writeRoster(dataDir, "[{\"username\":\"alice\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String alice = login(base, "alice", "alice-pw");
            Assert.assertNotNull(alice);

            // First registration is metadata-only: no content => an empty script shell (no version).
            assertRedirect("register empty shell", postForm(base, "/admin/scripts/register",
                    "scriptId=shell_script&alias=" + enc("Shell Display Name"), alice));
            String shell = getBody(base, "/admin/scripts/shell_script", alice);
            Assert.assertTrue("shell keeps its script-level alias", shell.contains("Shell Display Name"));
            Assert.assertTrue("shell has no versions", shell.contains("Versions (0)"));
            Assert.assertTrue("shell shows the empty-source editor", shell.contains("New Version Source"));
            Assert.assertTrue("shell prompts to add code", shell.contains("no versions yet"));
            Assert.assertTrue("shell can save-as-new-version", shell.contains("Save as new version"));
            Assert.assertFalse("shell has nothing to overwrite (no Save button)", shell.contains("Overwrite version"));

            // Content-less register against an EXISTING script is an error (not another shell),
            // and the error names the real mistake — the duplicate id, not missing content.
            String[] reRegister = postFormWithBody(base, "/admin/scripts/register", "scriptId=shell_script", alice);
            Assert.assertEquals("re-register with no content is rejected", "400", reRegister[0]);
            Assert.assertTrue("error says the script already exists",
                    reRegister[1].contains("Script already exists: shell_script"));
            Assert.assertFalse("error must not blame missing content",
                    reRegister[1].contains("Script content is required"));

            // Add the code from the detail page. The first version must NOT auto-activate.
            assertRedirect("add first version", postForm(base, "/admin/scripts/register",
                    "scriptId=shell_script&content=" + enc("PRINT(\"hi\")\n"), alice));
            String withV1 = getBody(base, "/admin/scripts/shell_script?version=1", alice);
            Assert.assertTrue("adding a version does not clear the alias",
                    withV1.contains("Shell Display Name"));
            Assert.assertTrue("now has one version", withV1.contains("Versions (1)"));
            Assert.assertTrue("editing version 1", withV1.contains("Version Source (1)"));
            Assert.assertTrue("version 1 is inactive", withV1.contains("inactive"));
            Assert.assertTrue("warns there is no active version", withV1.contains("No active version yet"));

            // Explicit activation makes it runnable.
            assertRedirect("activate version 1", postForm(base, "/admin/scripts/activate/shell_script",
                    "version=1", alice));
            String active = getBody(base, "/admin/scripts/shell_script?version=1", alice);
            Assert.assertTrue("version 1 is now active", active.contains("ACTIVE"));
            Assert.assertFalse("no-active warning is gone", active.contains("No active version yet"));
        } finally {
            server.stop();
        }
    }

    /**
     * The reported "version contents got swapped" bug: after "Save as new version" the redirect
     * dropped {@code ?version=}, the detail page fell back to the ACTIVE (old) version — silently
     * putting the OLD content back into the editor — and the next in-place Save (whose button
     * targets the displayed version) overwrote the old version with content meant for the new one
     * (destroying the old version's source). The redirect must land on the version just saved,
     * and the editor/Save button must target it.
     */
    @Test
    public void saveAsNewVersionLandsOnTheNewVersionNotTheOldActive() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-save-as-new").toFile();
        writeRoster(dataDir, "[{\"username\":\"alice\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String alice = login(base, "alice", "alice-pw");
            Assert.assertNotNull(alice);

            // v1 = A, active (one-shot register).
            assertRedirect("register v1", postForm(base, "/admin/scripts/register",
                    "scriptId=swap_bug&content=" + enc("return {\"which\": \"A\"}\n") + "&activate=on", alice));

            // The user types B and clicks "Save as new version" (blank version => auto "2", NOT active).
            String location = postFormLocation(base, "/admin/scripts/register",
                    "scriptId=swap_bug&content=" + enc("return {\"which\": \"B\"}\n"), alice);
            Assert.assertEquals("redirect lands on the version just saved",
                    "/admin/scripts/swap_bug?version=2", location);

            // The redirected page keeps editing the NEW version: its content, and a Save button
            // that targets it — not the old active version.
            String page = getBody(base, location, alice);
            Assert.assertTrue("editor shows the new version", page.contains("Version Source (2)"));
            Assert.assertTrue("editor holds the new content", page.contains("&quot;B&quot;"));
            Assert.assertTrue("Save overwrites the new version",
                    page.contains("title='Overwrite version 2 in place'"));
            Assert.assertTrue("the Save button names its overwrite target",
                    page.contains(">Save (2)</button>"));

            // The follow-up edit therefore goes to v2; v1 keeps its original content.
            assertRedirect("edit continues on v2", postForm(base, "/admin/scripts/update-source",
                    "scriptId=swap_bug&version=2&content=" + enc("return {\"which\": \"B2\"}\n"), alice));
            String v1 = getBody(base, "/api/publisher/scripts/swap_bug/content?version=1", null);
            String v2 = getBody(base, "/api/publisher/scripts/swap_bug/content?version=2", null);
            Assert.assertTrue("old version untouched: " + v1, v1.contains("\\\"A\\\""));
            Assert.assertTrue("new version carries the edit: " + v2, v2.contains("\\\"B2\\\""));
        } finally {
            server.stop();
        }
    }

    // ---- helpers ----

    /** GET returning the response body (authed). */
    @Test
    public void userManagementIsAdminOnlyAndDrivesTheFullLifecycle() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-usermgmt").toFile();
        writeRoster(dataDir, "[{\"username\":\"admin\",\"role\":\"admin\"},"
                + "{\"username\":\"alice\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            // --- regular user: no menu, no page, no actions ---
            String alice = login(base, "alice", "alice-pw");
            Assert.assertNotNull(alice);
            Assert.assertFalse("regular user must not see the Users menu",
                    getBody(base, "/admin", alice).contains("href='/admin/users'"));
            assertForbidden("regular user GET /admin/users", get(base, "/admin/users", alice));
            assertForbidden("regular user POST add", postForm(base, "/admin/users/add",
                    "username=mallory&role=admin", alice));

            // --- admin: menu + page ---
            String admin = login(base, "admin", "admin-pw");
            Assert.assertNotNull(admin);
            Assert.assertTrue("admin sees the Users menu",
                    getBody(base, "/admin", admin).contains("href='/admin/users'"));
            String page = getBody(base, "/admin/users", admin);
            Assert.assertTrue("users page lists alice", page.contains("alice"));
            Assert.assertTrue("users page offers the monitor role",
                    page.contains("<option value='monitor'"));

            // --- add: new user can log in (password set on first login) ---
            assertRedirect("admin adds bob", postForm(base, "/admin/users/add",
                    "username=bob&role=user", admin));
            Assert.assertTrue("users page lists bob",
                    getBody(base, "/admin/users", admin).contains("bob"));
            String bob = login(base, "bob", "bob-pw");
            Assert.assertNotNull("added user logs in (first login)", bob);

            // Validation errors land back on the page as ?error=
            String dup = postFormLocation(base, "/admin/users/add", "username=bob&role=user", admin);
            Assert.assertTrue("duplicate add -> error callout, got " + dup,
                    dup != null && dup.startsWith("/admin/users?error="));
            String badName = postFormLocation(base, "/admin/users/add", "username=" + enc("no spaces!") + "&role=user", admin);
            Assert.assertTrue("invalid username -> error callout, got " + badName,
                    badName != null && badName.startsWith("/admin/users?error="));

            // --- last-admin guard: sole admin can be neither deleted nor demoted ---
            String delGuard = postFormLocation(base, "/admin/users/delete", "username=admin", admin);
            Assert.assertTrue("deleting the last admin is rejected, got " + delGuard,
                    delGuard != null && delGuard.startsWith("/admin/users?error="));
            String demoteGuard = postFormLocation(base, "/admin/users/role", "username=admin&role=user", admin);
            Assert.assertTrue("demoting the last admin is rejected, got " + demoteGuard,
                    demoteGuard != null && demoteGuard.startsWith("/admin/users?error="));
            Assert.assertEquals("admin session still valid after rejected self-demote",
                    200, get(base, "/admin/users", admin));

            // --- role change: promotion invalidates live sessions, takes effect on re-login ---
            assertRedirect("admin promotes bob", postForm(base, "/admin/users/role",
                    "username=bob&role=admin", admin));
            assertRedirect("bob's old session is dead after role change", get(base, "/admin", bob));
            bob = login(base, "bob", "bob-pw");
            Assert.assertNotNull("bob re-login after promotion", bob);
            Assert.assertEquals("bob is now an admin (can open user management)",
                    200, get(base, "/admin/users", bob));

            // --- password reset: credential dropped, next login sets a new one ---
            assertRedirect("admin resets alice's password", postForm(base, "/admin/users/reset-password",
                    "username=alice", admin));
            assertRedirect("alice's old session is dead after reset", get(base, "/admin", alice));
            Assert.assertNotNull("alice logs in with a NEW password (first-login again)",
                    login(base, "alice", "brand-new-pw"));

            // --- delete: roster entry + credential gone, sessions dead ---
            assertRedirect("admin deletes alice", postForm(base, "/admin/users/delete",
                    "username=alice", admin));
            Assert.assertNull("deleted user cannot log in", login(base, "alice", "brand-new-pw"));
            Assert.assertFalse("users page no longer lists alice",
                    getBody(base, "/admin/users", admin).contains("alice"));

            // --- self-delete is allowed when another admin remains ---
            assertRedirect("admin deletes their own account (bob is admin)",
                    postForm(base, "/admin/users/delete", "username=admin", admin));
            assertRedirect("admin's session is dead after self-delete", get(base, "/admin", admin));
            Assert.assertNull("deleted admin cannot log in", login(base, "admin", "admin-pw"));
            String finalPage = getBody(base, "/admin/users", bob);
            Assert.assertTrue("bob (sole remaining admin) still manages users", finalPage.contains("bob"));
            Assert.assertFalse(finalPage.contains("admin ("));
        } finally {
            server.stop();
        }
    }

    @Test
    public void initialAndTempPasswordsCloseTheFirstLoginWindow() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-temppw").toFile();
        writeRoster(dataDir, "[{\"username\":\"admin\",\"role\":\"admin\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String admin = login(base, "admin", "admin-pw");
            Assert.assertNotNull(admin);

            // Add with an initial password: the account is NOT claimable by first login.
            assertRedirect("add bob with initial password", postForm(base, "/admin/users/add",
                    "username=bob&role=user&password=" + enc("bob-initial"), admin));
            Assert.assertNull("a different password must not claim the account",
                    login(base, "bob", "attacker-pw"));
            String bob = login(base, "bob", "bob-initial");
            Assert.assertNotNull("the admin-chosen initial password logs in", bob);

            // Reset WITH a temp password: old fails, temp works, no claimable window.
            assertRedirect("reset bob with temp password", postForm(base, "/admin/users/reset-password",
                    "username=bob&password=" + enc("bob-temp"), admin));
            Assert.assertNull("old password rejected after reset", login(base, "bob", "bob-initial"));
            Assert.assertNull("arbitrary password must not claim after temp reset",
                    login(base, "bob", "attacker-pw"));
            Assert.assertNotNull("temp password logs in", login(base, "bob", "bob-temp"));

            // Reset BLANK: legacy first-login flow returns (documented, operator's choice).
            assertRedirect("blank reset", postForm(base, "/admin/users/reset-password",
                    "username=bob", admin));
            Assert.assertNotNull("first login provisions again after blank reset",
                    login(base, "bob", "fresh-pw"));
        } finally {
            server.stop();
        }
    }

    @Test
    public void selfServicePasswordChangeRoute() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-selfpw").toFile();
        writeRoster(dataDir, "[{\"username\":\"alice\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String alice = login(base, "alice", "old-pw");
            String aliceOther = login(base, "alice", "old-pw");   // a second live session
            Assert.assertNotNull(alice);
            Assert.assertNotNull(aliceOther);

            Assert.assertEquals("password page reachable for a regular user",
                    200, get(base, "/admin/password", alice));
            Assert.assertTrue("nav offers the password link",
                    getBody(base, "/admin", alice).contains("href='/admin/password'"));

            String[] wrongCurrent = postFormWithBody(base, "/admin/password",
                    "currentPassword=nope&newPassword=x1&confirmPassword=x1", alice);
            Assert.assertEquals("200", wrongCurrent[0]);
            Assert.assertTrue(wrongCurrent[1].contains("Current password is incorrect"));

            String[] mismatch = postFormWithBody(base, "/admin/password",
                    "currentPassword=" + enc("old-pw") + "&newPassword=x1&confirmPassword=x2", alice);
            Assert.assertEquals("200", mismatch[0]);
            Assert.assertTrue(mismatch[1].contains("do not match"));

            assertRedirect("valid change", postForm(base, "/admin/password",
                    "currentPassword=" + enc("old-pw") + "&newPassword=" + enc("new-pw")
                    + "&confirmPassword=" + enc("new-pw"), alice));
            Assert.assertNull("old password rejected", login(base, "alice", "old-pw"));
            Assert.assertNotNull("new password accepted", login(base, "alice", "new-pw"));
            Assert.assertEquals("the changing session stays alive", 200, get(base, "/admin", alice));
            assertRedirect("the user's OTHER session is logged out", get(base, "/admin", aliceOther));
        } finally {
            server.stop();
        }
    }

    @Test
    public void corruptCredentialsRefuseAllLogins() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-corruptcreds").toFile();
        writeRoster(dataDir, "[{\"username\":\"alice\",\"role\":\"user\"}]");
        File usersDir = new File(dataDir, "users");
        Writer w = new OutputStreamWriter(new FileOutputStream(new File(usersDir, "credentials.json")), "UTF-8");
        try {
            w.write("{ not json ]");
        } finally {
            w.close();
        }
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            // Fail-closed: before this, a corrupt credentials file silently emptied the credential
            // store and every account fell back into the claimable first-login state.
            Assert.assertNull("login must be refused while credentials.json is corrupt",
                    login(base, "alice", "any-password"));
        } finally {
            server.stop();
        }
    }

    @Test
    public void handEditedRosterChangesApplyToLiveSessions() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-handedit").toFile();
        writeRoster(dataDir, "[{\"username\":\"admin\",\"role\":\"admin\"},"
                + "{\"username\":\"alice\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String admin = login(base, "admin", "admin-pw");
            Assert.assertEquals("admin session opens user management", 200, get(base, "/admin/users", admin));

            // Hand-demote the admin in users.json (documented operator path — no UI involved).
            // Deliberately the SAME byte length as the original roster (admin demoted -1 char,
            // alice promoted +1 char) and written within the same timestamp tick: an mtime/length
            // cache would miss this revocation — the cache must compare content.
            writeRoster(dataDir, "[{\"username\":\"admin\",\"role\":\"user\"},"
                    + "{\"username\":\"alice\",\"role\":\"admin\"}]");
            assertForbidden("demoted-by-hand admin loses admin powers on the next request",
                    get(base, "/admin/users", admin));
            Assert.assertEquals("but stays logged in as a regular user", 200, get(base, "/admin", admin));

            // Hand-REMOVE the user entirely: the session dies on the next request.
            writeRoster(dataDir, "[{\"username\":\"alice\",\"role\":\"admin\"}]");
            assertRedirect("removed-by-hand user's session is gone", get(base, "/admin", admin));
        } finally {
            server.stop();
        }
    }

    @Test
    public void concurrentViewersNeverSeeEachOthersIdentity() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-viewer-race").toFile();
        writeRoster(dataDir, "[{\"username\":\"aaa_alice\",\"role\":\"user\"},"
                + "{\"username\":\"zzz_bob\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        final String base = "http://127.0.0.1:" + server.getPort();
        try {
            final String alice = login(base, "aaa_alice", "a-pw");
            final String bob = login(base, "zzz_bob", "b-pw");
            Assert.assertNotNull(alice);
            Assert.assertNotNull(bob);

            // The renderer used to keep the viewer identity in singleton fields; under the server's
            // concurrent pool, one user's page could render with the other's name/role. Hammer the
            // dashboard from both sessions in parallel and assert no cross-contamination (with no
            // scripts/runs, the only username on the page is the viewer's own, in the nav).
            final java.util.concurrent.atomic.AtomicReference<String> failure =
                    new java.util.concurrent.atomic.AtomicReference<String>();
            Thread ta = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        for (int i = 0; i < 30 && failure.get() == null; i++) {
                            String body = getBody(base, "/admin", alice);
                            if (!body.contains("aaa_alice") || body.contains("zzz_bob")) {
                                failure.compareAndSet(null, "alice's page rendered with bob's identity");
                            }
                        }
                    } catch (IOException e) {
                        failure.compareAndSet(null, "alice request failed: " + e.getMessage());
                    }
                }
            });
            Thread tb = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        for (int i = 0; i < 30 && failure.get() == null; i++) {
                            String body = getBody(base, "/admin", bob);
                            if (!body.contains("zzz_bob") || body.contains("aaa_alice")) {
                                failure.compareAndSet(null, "bob's page rendered with alice's identity");
                            }
                        }
                    } catch (IOException e) {
                        failure.compareAndSet(null, "bob request failed: " + e.getMessage());
                    }
                }
            });
            ta.start();
            tb.start();
            ta.join(30000);
            tb.join(30000);
            Assert.assertNull(String.valueOf(failure.get()), failure.get());
        } finally {
            server.stop();
        }
    }

    @Test
    public void runKillFollowsUiSubmitterNotScriptOwner() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-runperm").toFile();
        writeRoster(dataDir, "[{\"username\":\"admin\",\"role\":\"admin\"},"
                + "{\"username\":\"alice\",\"role\":\"user\"},"
                + "{\"username\":\"bob\",\"role\":\"user\"}]");
        TeeBoxServer server = startServer(dataDir);
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String alice = login(base, "alice", "alice-pw");
            String bob = login(base, "bob", "bob-pw");
            String admin = login(base, "admin", "admin-pw");

            assertRedirect("alice registers her script", postForm(base, "/admin/scripts/register",
                    "scriptId=alice_kill&content=" + enc("result = SHELL(\"sleep 3\")\n") + "&activate=on", alice));

            // --- UI submit by alice: origin=ui, submitter=alice ---
            String location = postFormLocation(base, "/admin/submit",
                    "scriptId=alice_kill&propsJson=" + enc("{}") + "&maxIterations=1000", alice);
            Assert.assertNotNull(location);
            String uiRunId = location.substring(location.lastIndexOf('/') + 1);
            String uiRunJson = getBody(base, "/api/admin/runs/" + uiRunId, null);
            Assert.assertTrue("UI submit records origin=ui, got: " + uiRunJson,
                    uiRunJson.replace(" ", "").contains("\"origin\":\"ui\""));

            // Submitter may kill their own UI run; another regular user may not.
            assertForbidden("bob cannot kill alice's UI run", postForm(base,
                    "/admin/runs/" + uiRunId + "/kill-tasks", "", bob));
            assertForbidden("bob cannot cancel alice's UI run", postForm(base,
                    "/admin/runs/" + uiRunId + "/cancel", "", bob));
            assertForbidden("bob cannot stop a thread of alice's UI run", postForm(base,
                    "/admin/runs/" + uiRunId + "/threads/1/stop", "", bob));
            assertForbidden("bob cannot kill a thread of alice's UI run", postForm(base,
                    "/admin/runs/" + uiRunId + "/threads/1/kill", "", bob));
            assertRedirect("alice kills her own UI run", postForm(base,
                    "/admin/runs/" + uiRunId + "/kill-tasks", "", alice));

            // --- API submit on alice's OWN script: origin=api => admin-only in the UI ---
            String apiSubmit = postFormWithBody(base, "/api/client/scripts/alice_kill/runs",
                    "{\"props\": {}}", null)[1];
            int idStart = apiSubmit.indexOf("run-");
            String apiRunId = apiSubmit.substring(idStart, apiSubmit.indexOf('"', idStart));
            String apiRunJson = getBody(base, "/api/admin/runs/" + apiRunId, null);
            Assert.assertTrue("API submit records origin=api, got: " + apiRunJson,
                    apiRunJson.replace(" ", "").contains("\"origin\":\"api\""));

            assertForbidden("alice cannot kill the API run even on her own script",
                    postForm(base, "/admin/runs/" + apiRunId + "/kill-tasks", "", alice));
            assertForbidden("alice cannot cancel the API run either",
                    postForm(base, "/admin/runs/" + apiRunId + "/cancel", "", alice));
            assertForbidden("alice cannot stop a thread of the API run either",
                    postForm(base, "/admin/runs/" + apiRunId + "/threads/1/stop", "", alice));
            assertRedirect("admin kills the API run", postForm(base,
                    "/admin/runs/" + apiRunId + "/kill-tasks", "", admin));

            // Runs list shows the origin tags next to the submitter.
            String list = getBody(base, "/admin/fragments/all-runs?limit=20", admin);
            Assert.assertTrue("runs list shows the ui tag", list.contains(">ui</span>"));
            Assert.assertTrue("runs list shows the api tag", list.contains(">api</span>"));
            String uiOnly = getBody(base, "/admin/fragments/all-runs?origin=ui", admin);
            Assert.assertTrue(uiOnly.contains(uiRunId));
            Assert.assertFalse(uiOnly.contains(apiRunId));
            String apiOnly = getBody(base, "/admin/fragments/all-runs?origin=api", admin);
            Assert.assertTrue(apiOnly.contains(apiRunId));
            Assert.assertFalse(apiOnly.contains(uiRunId));
            String apiAndUi = getBody(base,
                    "/admin/fragments/all-runs?origin=api%2Cui", admin);
            Assert.assertTrue(apiAndUi.contains(apiRunId));
            Assert.assertTrue(apiAndUi.contains(uiRunId));
            String noOrigins = getBody(base,
                    "/admin/fragments/all-runs?origin=none", admin);
            Assert.assertFalse(noOrigins.contains(apiRunId));
            Assert.assertFalse(noOrigins.contains(uiRunId));
            String apiAndUiJson = getBody(base,
                    "/api/admin/runs?origin=api%2Cui", null);
            Assert.assertTrue(apiAndUiJson.contains(apiRunId));
            Assert.assertTrue(apiAndUiJson.contains(uiRunId));

            String runsPage = getBody(base, "/admin/runs", admin);
            Assert.assertTrue("Runs defaults to API", runsPage.contains(apiRunId));
            Assert.assertFalse("Runs default must exclude UI runs", runsPage.contains(uiRunId));
        } finally {
            server.stop();
        }
    }

    @Test
    public void openModeHasNoUserManagement() throws Exception {
        File dataDir = Files.createTempDirectory("teebox-usermgmt-open").toFile();
        TeeBoxServer server = startServer(dataDir);   // no roster: UI fully open
        String base = "http://127.0.0.1:" + server.getPort();
        try {
            String page = getBody(base, "/admin", null);
            Assert.assertFalse("open mode shows no Users menu", page.contains("href='/admin/users'"));
            Assert.assertFalse(page.contains("/admin/session/touch"));
            Assert.assertNull(responseCookie(base, "/admin", null, null, 200));
            Assert.assertEquals("open mode GET /admin/users is unavailable",
                    409, get(base, "/admin/users", null));
            Assert.assertEquals("open mode POST add is unavailable",
                    409, postForm(base, "/admin/users/add", "username=x&role=admin", null));
        } finally {
            server.stop();
        }
    }

    /** Return the raw Set-Cookie header before any redirect. A null form means GET. */
    private String responseCookie(String base, String path, String cookie, String form, int expected) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(base + path).openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            if (cookie != null) {
                conn.setRequestProperty("Cookie", cookie);
            }
            if (form != null) {
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(form.getBytes("UTF-8"));
                }
            }
            Assert.assertEquals(path, expected, conn.getResponseCode());
            return conn.getHeaderField("Set-Cookie");
        } finally {
            conn.disconnect();
        }
    }

    private String getBody(String base, String path, String cookie) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(base + path).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod("GET");
        if (cookie != null) {
            conn.setRequestProperty("Cookie", cookie);   // full name=value pair (name is instance-specific)
        }
        int code = conn.getResponseCode();
        java.io.InputStream in = code < 400 ? conn.getInputStream() : conn.getErrorStream();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            in.close();
        }
        conn.disconnect();
        return out.toString("UTF-8");
    }

    /** GET with an optional session cookie; no redirect following. Returns the status code. */
    private int get(String base, String path, String cookie) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(base + path).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod("GET");
        if (cookie != null) {
            conn.setRequestProperty("Cookie", cookie);   // full name=value pair (name is instance-specific)
        }
        int code = conn.getResponseCode();
        conn.disconnect();
        return code;
    }

    private TeeBoxServer startServer(File dataDir) throws Exception {
        TeeBoxConfig config = new TeeBoxConfig();
        config.bindAddress = "127.0.0.1";
        config.port = 0;
        config.dataDir = dataDir;
        config.maxConcurrentRuns = 4;
        TeeBoxServer server = new TeeBoxServer(config);
        server.start();
        return server;
    }

    private void writeRoster(File dataDir, String json) throws IOException {
        File usersDir = new File(dataDir, "users");
        usersDir.mkdirs();
        Writer w = new OutputStreamWriter(new FileOutputStream(new File(usersDir, "users.json")), "UTF-8");
        try {
            w.write(json);
        } finally {
            w.close();
        }
    }

    /** POST the login form and return the full session cookie pair ("name=value"), or null on failure. */
    private String login(String base, String user, String pass) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(base + "/admin/login").openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        byte[] body = ("user=" + enc(user) + "&password=" + enc(pass)).getBytes("UTF-8");
        OutputStream out = conn.getOutputStream();
        try {
            out.write(body);
        } finally {
            out.close();
        }
        conn.getResponseCode();
        String cookie = extractSessionCookie(conn);
        conn.disconnect();
        return cookie;
    }

    private String extractSessionCookie(HttpURLConnection conn) {
        // com.sun.net.httpserver normalizes header names (e.g. "Set-cookie"), so match case-insensitively.
        // The cookie name is instance-specific ("teebox-session-<id>"), so capture the whole
        // "name=value" pair and send it back verbatim rather than assuming a fixed name.
        for (java.util.Map.Entry<String, List<String>> e : conn.getHeaderFields().entrySet()) {
            String key = e.getKey();
            if (key == null || !"set-cookie".equalsIgnoreCase(key)) {
                continue;
            }
            for (String c : e.getValue()) {
                if (c == null || !c.startsWith("teebox-session-")) {
                    continue;
                }
                String pair = c;
                int semi = pair.indexOf(';');
                if (semi >= 0) {
                    pair = pair.substring(0, semi);
                }
                int eq = pair.indexOf('=');
                // A cleared cookie ("...=; Max-Age=0") has no value — treat as no session.
                if (eq >= 0 && eq < pair.length() - 1) {
                    return pair;
                }
            }
        }
        return null;
    }

    /** POST returning {status, responseBody} (reads the error stream on 4xx/5xx). */
    private String[] postFormWithBody(String base, String path, String body, String cookie) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(base + path).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        if (cookie != null) {
            conn.setRequestProperty("Cookie", cookie);   // full name=value pair (name is instance-specific)
        }
        OutputStream out = conn.getOutputStream();
        try {
            out.write(body.getBytes("UTF-8"));
        } finally {
            out.close();
        }
        int code = conn.getResponseCode();
        java.io.InputStream in = code < 400 ? conn.getInputStream() : conn.getErrorStream();
        java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
        if (in != null) {
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) != -1) {
                buf.write(chunk, 0, n);
            }
            in.close();
        }
        conn.disconnect();
        return new String[] {String.valueOf(code), buf.toString("UTF-8")};
    }

    /** POST asserting a 3xx response and returning its Location header. */
    private String postFormLocation(String base, String path, String body, String cookie) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(base + path).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        if (cookie != null) {
            conn.setRequestProperty("Cookie", cookie);   // full name=value pair (name is instance-specific)
        }
        OutputStream out = conn.getOutputStream();
        try {
            out.write(body.getBytes("UTF-8"));
        } finally {
            out.close();
        }
        int code = conn.getResponseCode();
        Assert.assertTrue("expected 3xx redirect, got " + code, code >= 300 && code < 400);
        String location = conn.getHeaderField("Location");
        conn.disconnect();
        return location;
    }

    private int postForm(String base, String path, String body, String cookie) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(base + path).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        if (cookie != null) {
            conn.setRequestProperty("Cookie", cookie);   // full name=value pair (name is instance-specific)
        }
        OutputStream out = conn.getOutputStream();
        try {
            out.write(body.getBytes("UTF-8"));
        } finally {
            out.close();
        }
        int code = conn.getResponseCode();
        conn.disconnect();
        return code;
    }

    private void awaitTerminal(TeeBoxServer server, String runId) throws Exception {
        long deadline = System.currentTimeMillis() + 10000L;
        while (System.currentTimeMillis() < deadline) {
            RunInfo run = server.getRunManager().getRun(runId);
            if (run != null && run.status != RunStatus.QUEUED
                    && run.status != RunStatus.PENDING && run.status != RunStatus.RUNNING) {
                return;
            }
            Thread.sleep(20L);
        }
        RunInfo run = server.getRunManager().getRun(runId);
        Assert.fail("Run did not become terminal: " + runId + " status="
                + (run != null ? run.status : null));
    }

    private void assertRedirect(String what, int code) {
        Assert.assertTrue(what + ": expected 3xx redirect, got " + code, code >= 300 && code < 400);
    }

    private void assertForbidden(String what, int code) {
        Assert.assertEquals(what + ": expected 403", HttpURLConnection.HTTP_FORBIDDEN, code);
    }

    /** What group 1 of {@code regex} matched in {@code text}, sorted, each once. */
    private static TreeSet<String> names(String regex, String text) {
        TreeSet<String> found = new TreeSet<>();
        for (Matcher m = Pattern.compile(regex).matcher(text); m.find(); ) found.add(m.group(1));
        return found;
    }

    private static String enc(String s) throws IOException {
        return URLEncoder.encode(s, "UTF-8");
    }
}
