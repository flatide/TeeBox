package com.flatide.teebox.client;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Embeddable, zero-dependency client for a ProperTee TeeBox server.
 *
 * <p>Single self-contained source file: copy it into any project (the {@code com/flatide/teebox/client/}
 * package path) and call it. Requires only the JDK ({@link HttpURLConnection} + a tiny built-in JSON
 * parser/writer) and is held to <b>Java 7 source level</b> (no lambdas/streams/{@code java.time}) so it
 * embeds into legacy hosts. No Gson/Jackson, no TeeBox server classes. Modern JDKs can no longer emit
 * bytecode 7 ({@code javac --release 7} was dropped in JDK 20), so the build verifies it at the
 * {@code --release 8} floor (Gradle task {@code compileStandaloneClient}); keep it Java-7-clean by hand.
 *
 * <p>Scope: register/update scripts, run them, and track runs. Designed for trusted internal networks,
 * so there is no auth by default. If tokens are configured, set a shared one via
 * {@link #setBearerToken(String)}, or per-namespace ones via {@link #setClientApiToken}/
 * {@link #setPublisherApiToken} when the operator splits {@code clientApiToken}/{@code publisherApiToken}.
 *
 * <h3>Usage</h3>
 * <pre>{@code
 * TeeBoxClient teebox = new TeeBoxClient("http://teebox-host:18080");
 *
 * // register + activate a script version
 * teebox.registerScript("calc_sum", "1", "return {\"sum\": a + b}\n", true);
 *
 * // later: publish a new version and make it active (= "update")
 * teebox.addScriptVersion("calc_sum", "2", "return {\"sum\": a + b, \"v\": 2}\n", true);
 *
 * // run it and block until it finishes (best for short / immediate scripts)
 * Map<String, Object> props = new LinkedHashMap<String, Object>();
 * props.put("a", 40); props.put("b", 2);
 * Map<String, Object> result = teebox.runAndWait("calc_sum", null, props, 30000L);
 * Object sum = ((Map<?, ?>) result.get("resultData")).get("sum"); // 42.0
 *
 * // or fire-and-track yourself
 * String runId = (String) teebox.submitRun("calc_sum", null, props).get("runId");
 * Map<String, Object> status = teebox.waitForRunTerminal(runId, 30000L);
 * }</pre>
 *
 * <p>The TeeBox server is asynchronous: {@link #submitRun} returns immediately with a {@code runId}.
 * Waiting here is client-side polling, so a timeout/dropped connection never aborts the run — re-poll
 * the same {@code runId} to resume tracking.
 *
 * <p>Configuration (timeouts, tokens) is plain mutable state: set it once at construction time before
 * sharing the instance. Once configured, concurrent requests are safe — each call opens its own
 * connection and keeps no per-request state — but invoking a setter concurrently with an in-flight
 * request is not synchronized.
 */
public class TeeBoxClient {

    private final String baseUrl;
    private int connectTimeoutMs = 5000;
    private int readTimeoutMs = 15000;
    private long pollIntervalMinMs = 50L;
    private long pollIntervalMaxMs = 1000L;
    private String sharedToken;
    private String clientApiToken;
    private String publisherApiToken;
    private String adminApiToken;

    public TeeBoxClient(String baseUrl) {
        if (baseUrl == null || baseUrl.trim().length() == 0) {
            throw new IllegalArgumentException("baseUrl is required");
        }
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        this.baseUrl = trimmed;
    }

    public TeeBoxClient setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
        return this;
    }

    public TeeBoxClient setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
        return this;
    }

    /**
     * Shared fallback bearer token for every namespace (internal networks usually leave TeeBox
     * unauthenticated, so this is optional). When the operator configures <b>distinct</b> per-namespace
     * tokens, set them via {@link #setClientApiToken}/{@link #setPublisherApiToken}; a namespace with no
     * specific token falls back to this shared one (mirrors the server's {@code apiToken} fallback).
     */
    public TeeBoxClient setBearerToken(String token) {
        this.sharedToken = token;
        return this;
    }

    /** Token for the {@code /api/client} namespace (run submit/track). Falls back to {@link #setBearerToken}. */
    public TeeBoxClient setClientApiToken(String token) {
        this.clientApiToken = token;
        return this;
    }

    /** Token for the {@code /api/publisher} namespace (register/version/activate/content). Falls back to {@link #setBearerToken}. */
    public TeeBoxClient setPublisherApiToken(String token) {
        this.publisherApiToken = token;
        return this;
    }

    /** Token for the {@code /api/admin} namespace. Falls back to {@link #setBearerToken}. */
    public TeeBoxClient setAdminApiToken(String token) {
        this.adminApiToken = token;
        return this;
    }

    /** Resolve the bearer token for a request path: per-namespace token, else the shared fallback. */
    private String tokenForPath(String path) {
        String token = null;
        if (path.startsWith("/api/client")) {
            token = clientApiToken;
        } else if (path.startsWith("/api/publisher")) {
            token = publisherApiToken;
        } else if (path.startsWith("/api/admin")) {
            token = adminApiToken;
        }
        if (token == null || token.length() == 0) {
            token = sharedToken;
        }
        return token;
    }

    // ===================== Scripts (register / update / inspect) =====================

    /** Public catalog (id, alias, activeVersion, hasInputSchema), using the client token. */
    public List<Object> listScriptCatalog() throws IOException {
        return asList(request("GET", "/api/client/scripts", null, 200));
    }

    /** Input definition of the active version. No source or admin settings are returned. */
    public Map<String, Object> getScriptInputs(String scriptId) throws IOException {
        return getScriptInputs(scriptId, null);
    }

    /** Input definition of a specific version (null = active), using the client token. */
    public Map<String, Object> getScriptInputs(String scriptId, String version) throws IOException {
        requireText("scriptId", scriptId);
        String path = "/api/client/scripts/" + enc(scriptId) + "/inputs";
        if (version != null && version.trim().length() > 0) path += "?version=" + enc(version.trim());
        return asMap(request("GET", path, null, 200));
    }

    /** Replace the descriptive input schema of an existing version; does not change run behavior. */
    public Map<String, Object> updateScriptInputs(String scriptId, String version,
                                                 Map<String, Object> inputSchema) throws IOException {
        requireText("scriptId", scriptId);
        requireText("version", version);
        if (inputSchema == null) throw new IllegalArgumentException("inputSchema is required; use deleteScriptInputs");
        return asMap(request("PUT", "/api/publisher/scripts/" + enc(scriptId) + "/versions/"
                + enc(version) + "/inputs", inputSchema, 200));
    }

    /** Remove a version's input definition; the version and source remain available. */
    public Map<String, Object> deleteScriptInputs(String scriptId, String version) throws IOException {
        requireText("scriptId", scriptId);
        requireText("version", version);
        return asMap(request("DELETE", "/api/publisher/scripts/" + enc(scriptId) + "/versions/"
                + enc(version) + "/inputs", null, 200));
    }

    public Map<String, Object> registerScriptWithInputs(String scriptId, String content,
            Map<String, Object> inputSchema, boolean activate) throws IOException {
        return registerScriptWithInputs(scriptId, null, content, null, null, inputSchema, activate, null);
    }

    /** Register source and input definition together. Null version auto-increments. */
    public Map<String, Object> registerScriptWithInputs(String scriptId, String version, String content,
            String description, String alias, Map<String, Object> inputSchema, boolean activate,
            List<Map<String, Object>> outputRules) throws IOException {
        requireText("scriptId", scriptId);
        return publishScriptWithInputs("/api/publisher/scripts", scriptId, version, content,
                description, alias, inputSchema, activate, outputRules);
    }

    public Map<String, Object> addScriptVersionWithInputs(String scriptId, String content,
            Map<String, Object> inputSchema, boolean activate) throws IOException {
        return addScriptVersionWithInputs(scriptId, null, content, null, null, inputSchema, activate, null);
    }

    /** Add source and its input definition together. Null version auto-increments. */
    public Map<String, Object> addScriptVersionWithInputs(String scriptId, String version, String content,
            String description, String alias, Map<String, Object> inputSchema, boolean activate,
            List<Map<String, Object>> outputRules) throws IOException {
        requireText("scriptId", scriptId);
        return publishScriptWithInputs("/api/publisher/scripts/" + enc(scriptId) + "/versions", scriptId,
                version, content, description, alias, inputSchema, activate, outputRules);
    }

    private Map<String, Object> publishScriptWithInputs(String path, String scriptId, String version,
            String content, String description, String alias, Map<String, Object> inputSchema,
            boolean activate, List<Map<String, Object>> outputRules) throws IOException {
        requireText("content", content);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("scriptId", scriptId);
        if (version != null) body.put("version", version);
        body.put("content", content);
        if (description != null) body.put("description", description);
        if (alias != null) body.put("alias", alias);
        if (inputSchema != null) body.put("inputSchema", inputSchema);
        if (outputRules != null) body.put("outputRules", outputRules);
        body.put("activate", Boolean.valueOf(activate));
        return asMap(request("POST", path, body, 201));
    }

    /** Register a script and its first version. Returns the script detail. (POST /api/publisher/scripts) */
    public Map<String, Object> registerScript(String scriptId, String version, String content, boolean activate)
            throws IOException {
        return registerScriptWithAlias(scriptId, version, content, null, null, activate);
    }

    /**
     * @deprecated Version labels are no longer stored. Use {@link #registerScriptWithAlias} for the
     *             script-level human-readable alias. This overload remains compatible and ignores
     *             {@code labels}.
     */
    @Deprecated
    public Map<String, Object> registerScript(String scriptId, String version, String content,
                                              String description, List<String> labels, boolean activate)
            throws IOException {
        return registerScriptWithAlias(scriptId, version, content, description, null, activate);
    }

    /** Register a version and optionally set the script-level human-readable alias. */
    public Map<String, Object> registerScriptWithAlias(String scriptId, String version, String content,
                                                       String description, String alias, boolean activate)
            throws IOException {
        requireText("scriptId", scriptId);
        requireText("version", version);
        requireText("content", content);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("scriptId", scriptId);
        body.put("version", version);
        body.put("content", content);
        if (description != null) {
            body.put("description", description);
        }
        if (alias != null) {
            body.put("alias", alias);
        }
        body.put("activate", Boolean.valueOf(activate));
        return asMap(request("POST", "/api/publisher/scripts", body, 201));
    }

    /**
     * Register a script and let the server auto-assign the next sequential integer version ("1", "2", ...).
     * The assigned version is in the returned script detail ({@code activeVersion} when {@code activate=true},
     * otherwise the newest entry of {@code versions}). (POST /api/publisher/scripts)
     */
    public Map<String, Object> registerScript(String scriptId, String content, boolean activate) throws IOException {
        requireText("scriptId", scriptId);
        requireText("content", content);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("scriptId", scriptId);
        body.put("content", content);
        body.put("activate", Boolean.valueOf(activate));
        return asMap(request("POST", "/api/publisher/scripts", body, 201));
    }

    /** Register an auto-versioned script with a script-level human-readable alias. */
    public Map<String, Object> registerScriptWithAlias(String scriptId, String content,
                                                       String alias, boolean activate) throws IOException {
        return registerScriptWithAlias(scriptId, content, alias, activate, null);
    }

    /** Register an auto-versioned script with both an alias and output-capture rules. */
    public Map<String, Object> registerScriptWithAlias(String scriptId, String content,
                                                       String alias, boolean activate,
                                                       List<Map<String, Object>> outputRules) throws IOException {
        requireText("scriptId", scriptId);
        requireText("content", content);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("scriptId", scriptId);
        body.put("content", content);
        if (alias != null) {
            body.put("alias", alias);
        }
        body.put("activate", Boolean.valueOf(activate));
        if (outputRules != null && !outputRules.isEmpty()) {
            body.put("outputRules", outputRules);
        }
        return asMap(request("POST", "/api/publisher/scripts", body, 201));
    }

    /**
     * Add a new version with an auto-assigned (next integer) version identifier — the "update" path without
     * managing version strings yourself. Set {@code activate=true} to make it active.
     * (POST /api/publisher/scripts/{id}/versions)
     */
    public Map<String, Object> addScriptVersion(String scriptId, String content, boolean activate) throws IOException {
        return addScriptVersionWithAlias(scriptId, content, null, activate, null);
    }

    /** Add an auto-versioned script version and optionally update the script-level alias. */
    public Map<String, Object> addScriptVersionWithAlias(String scriptId, String content,
                                                         String alias, boolean activate) throws IOException {
        return addScriptVersionWithAlias(scriptId, content, alias, activate, null);
    }

    /** Add an auto-versioned script version with an alias and output-capture rules. */
    public Map<String, Object> addScriptVersionWithAlias(String scriptId, String content,
                                                         String alias, boolean activate,
                                                         List<Map<String, Object>> outputRules) throws IOException {
        requireText("scriptId", scriptId);
        requireText("content", content);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("content", content);
        if (alias != null) {
            body.put("alias", alias);
        }
        body.put("activate", Boolean.valueOf(activate));
        if (outputRules != null && !outputRules.isEmpty()) {
            body.put("outputRules", outputRules);
        }
        return asMap(request("POST", "/api/publisher/scripts/" + enc(scriptId) + "/versions", body, 201));
    }

    /**
     * Build an output-capture rule (for {@code outputRules}) that publishes the first stdout match of
     * {@code pattern} (capture group 1) under {@code publishKey}, from the run's first task. Use this
     * to surface a long job's id early so callers can track it via {@link #waitForPublished}.
     */
    public static Map<String, Object> outputRule(String publishKey, String pattern) {
        return outputRule(publishKey, pattern, "stdout", 1, 0, 1);
    }

    /**
     * Build a fully-specified output-capture rule. {@code taskIndex} selects the watched task by
     * SHELL() execution order within the run (0 = the first task, 1 = the second, ...; order is
     * only deterministic for sequential SHELL calls). {@code maxCaptures} is how many matches to
     * capture: 1 = the first match only, 0 = unlimited (every match until the task terminates),
     * N = up to N. The run's {@code published} map carries {@code key} = latest value,
     * {@code key.values} = capture list, {@code key.count} = total captures, {@code key.detectedAt}
     * = last capture time. taskIndex/multi-capture need TeeBox &gt;= 1.18.0 (older servers ignore
     * taskIndex and capture only the first match).
     */
    public static Map<String, Object> outputRule(String publishKey, String pattern, String stream,
                                                 int captureGroup, int taskIndex, int maxCaptures) {
        Map<String, Object> rule = new LinkedHashMap<String, Object>();
        rule.put("stream", stream);
        rule.put("pattern", pattern);
        rule.put("captureGroup", Integer.valueOf(captureGroup));
        rule.put("publishKey", publishKey);
        rule.put("taskIndex", Integer.valueOf(taskIndex < 0 ? 0 : taskIndex));
        rule.put("maxCaptures", Integer.valueOf(maxCaptures < 0 ? 0 : maxCaptures));
        return rule;
    }

    /** Register a script (auto version) with output-capture {@code outputRules} (see {@link #outputRule}). */
    public Map<String, Object> registerScript(String scriptId, String content, boolean activate,
                                              List<Map<String, Object>> outputRules) throws IOException {
        return registerScriptWithAlias(scriptId, content, null, activate, outputRules);
    }

    /** Add a new version (auto version) with output-capture {@code outputRules} (see {@link #outputRule}). */
    public Map<String, Object> addScriptVersion(String scriptId, String content, boolean activate,
                                                List<Map<String, Object>> outputRules) throws IOException {
        return addScriptVersionWithAlias(scriptId, content, null, activate, outputRules);
    }

    /**
     * Add a new version to an existing script (the "update" path) with an explicit canonical
     * positive integer version identifier such as {@code "2"}.
     * Set {@code activate=true} to also make it the active version. Returns the script detail.
     * (POST /api/publisher/scripts/{id}/versions)
     */
    public Map<String, Object> addScriptVersion(String scriptId, String version, String content, boolean activate)
            throws IOException {
        return addScriptVersionWithAlias(scriptId, version, content, null, null, activate);
    }

    /** Add an explicit version and optionally update its description and the script-level alias. */
    public Map<String, Object> addScriptVersionWithAlias(String scriptId, String version, String content,
                                                         String description, String alias, boolean activate)
            throws IOException {
        requireText("scriptId", scriptId);
        requireText("version", version);
        requireText("content", content);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("version", version);
        body.put("content", content);
        if (description != null) {
            body.put("description", description);
        }
        if (alias != null) {
            body.put("alias", alias);
        }
        body.put("activate", Boolean.valueOf(activate));
        return asMap(request("POST", "/api/publisher/scripts/" + enc(scriptId) + "/versions", body, 201));
    }

    /** Make {@code version} the active version of {@code scriptId}. (POST /api/publisher/scripts/{id}/activate) */
    public Map<String, Object> activateScriptVersion(String scriptId, String version) throws IOException {
        requireText("scriptId", scriptId);
        requireText("version", version);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("version", version);
        return asMap(request("POST", "/api/publisher/scripts/" + enc(scriptId) + "/activate", body, 200));
    }

    /** Replace script execution settings and set the script-level alias; an empty alias clears it. */
    public Map<String, Object> updateScriptSettings(String scriptId, int maxConcurrentRuns,
                                                    boolean immediate, String alias) throws IOException {
        return updateScriptSettings(scriptId, maxConcurrentRuns, immediate, alias, null);
    }

    /** Also set duplicateRunPolicy ("reject" or "cancel"). A null policy preserves the setting. */
    public Map<String, Object> updateScriptSettings(String scriptId, int maxConcurrentRuns, boolean immediate,
                                                    String alias, String duplicateRunPolicy) throws IOException {
        requireText("scriptId", scriptId);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("maxConcurrentRuns", Integer.valueOf(Math.max(0, maxConcurrentRuns)));
        body.put("immediate", Boolean.valueOf(immediate));
        body.put("alias", alias != null ? alias : "");
        if (duplicateRunPolicy != null) body.put("duplicateRunPolicy", duplicateRunPolicy);
        return asMap(request("PUT", "/api/publisher/scripts/" + enc(scriptId) + "/settings", body, 200));
    }

    /** List all registered scripts. (GET /api/publisher/scripts) */
    public List<Object> listScripts() throws IOException {
        return asList(request("GET", "/api/publisher/scripts", null, 200));
    }

    /** Get one script's detail (versions, active version, settings). (GET /api/publisher/scripts/{id}) */
    public Map<String, Object> getScript(String scriptId) throws IOException {
        requireText("scriptId", scriptId);
        return asMap(request("GET", "/api/publisher/scripts/" + enc(scriptId), null, 200));
    }

    /**
     * Like {@link #getScript} but with the {@code versions} list reduced to only the active version
     * (the entry whose {@code active} is true, i.e. matching {@code activeVersion}). All other fields
     * (scriptId, activeVersion, settings, ...) are unchanged. If no version is active, {@code versions}
     * becomes empty. Client-side convenience over the same endpoint.
     */
    public Map<String, Object> getActiveScript(String scriptId) throws IOException {
        return keepActiveVersionOnly(getScript(scriptId));
    }

    /** Like {@link #listScripts} but each script keeps only its active version (see {@link #getActiveScript}). */
    public List<Object> listActiveScripts() throws IOException {
        List<Object> scripts = listScripts();
        for (int i = 0; i < scripts.size(); i++) {
            Object item = scripts.get(i);
            if (item instanceof Map) {
                keepActiveVersionOnly(asMapUnchecked(item));
            }
        }
        return scripts;
    }

    /** Reduce a script-detail map's {@code versions} list to only the active version (mutates in place). */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> keepActiveVersionOnly(Map<String, Object> script) {
        if (script == null) {
            return null;
        }
        Object versions = script.get("versions");
        if (versions instanceof List) {
            Object activeVersion = script.get("activeVersion");
            List<Object> active = new ArrayList<Object>();
            for (Object v : (List<Object>) versions) {
                if (v instanceof Map) {
                    Map<String, Object> ver = (Map<String, Object>) v;
                    Object isActive = ver.get("active");
                    boolean match = Boolean.TRUE.equals(isActive);
                    if (!match && activeVersion != null) {
                        match = String.valueOf(activeVersion).equals(String.valueOf(ver.get("version")));
                    }
                    if (match) {
                        active.add(v);
                    }
                }
            }
            script.put("versions", active);
        }
        return script;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMapUnchecked(Object value) {
        return (Map<String, Object>) value;
    }

    /** Fetch the active version's source content. (GET /api/publisher/scripts/{id}/content) */
    public String getScriptContent(String scriptId) throws IOException {
        return getScriptContent(scriptId, null);
    }

    /**
     * Fetch a version's source content. {@code version} may be {@code null} for the active version.
     * Returns the raw script text. (GET /api/publisher/scripts/{id}/content[?version=...])
     */
    public String getScriptContent(String scriptId, String version) throws IOException {
        requireText("scriptId", scriptId);
        String path = "/api/publisher/scripts/" + enc(scriptId) + "/content";
        if (version != null && version.trim().length() > 0) {
            path = path + "?version=" + enc(version.trim());
        }
        Map<String, Object> payload = asMap(request("GET", path, null, 200));
        Object content = payload.get("content");
        return content != null ? String.valueOf(content) : null;
    }

    // ===================== Runs (submit / track) =====================

    /**
     * Submit a run of {@code scriptId}. {@code version} may be {@code null} to use the active version;
     * {@code props} are the script inputs (may be {@code null}). Returns immediately with a run summary
     * containing {@code runId}. (POST /api/client/scripts/{id}/runs)
     */
    public Map<String, Object> submitRun(String scriptId, String version, Map<String, Object> props)
            throws IOException {
        return submitRun(scriptId, version, props, null);
    }

    public Map<String, Object> submitRun(String scriptId, Map<String, Object> props) throws IOException {
        return submitRun(scriptId, null, props, null);
    }

    /**
     * Submit a run, requesting a run-terminal webhook callback to {@code callbackUrl}. When the run
     * reaches a terminal state the server POSTs a JSON summary ({@code runId, scriptId, version,
     * status, endedAt, errorMessage, resultSummary, published}) to that URL and retries until a 2xx,
     * with an {@code X-TeeBox-Delivery: <runId>} header for idempotent receipt. The server must have
     * webhooks enabled and the URL host on its allowlist, or this returns HTTP 400. {@code callbackUrl}
     * may be {@code null} for no callback. (POST /api/client/scripts/{id}/runs)
     */
    public Map<String, Object> submitRun(String scriptId, String version, Map<String, Object> props,
                                         String callbackUrl) throws IOException {
        return submitRun(scriptId, version, props, callbackUrl, null);
    }

    /**
     * Full submit form: optional webhook callback plus an optional submitter id. {@code userId} (may be
     * {@code null} = anonymous) is sent as the {@code X-TeeBox-User} request header; the server records
     * it on the run for display/audit — shown on the admin Runs pages and returned as
     * {@code submittedBy} in run status/summary responses. It is NOT an auth credential.
     */
    public Map<String, Object> submitRun(String scriptId, String version, Map<String, Object> props,
                                         String callbackUrl, String userId) throws IOException {
        return submitRun(scriptId, version, props, callbackUrl, userId, null);
    }

    /**
     * Supply the last accepted runId for the same job in X-TeeBox-Previous-Run-Id. A null or
     * unknown id starts an independent run. A conflicting submit throws {@link PreviousRunConflictException}.
     */
    public Map<String, Object> submitRun(String scriptId, String version, Map<String, Object> props,
                                         String callbackUrl, String userId, String previousRunId) throws IOException {
        requireText("scriptId", scriptId);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        if (version != null && version.trim().length() > 0) {
            body.put("version", version);
        }
        body.put("props", props != null ? props : new LinkedHashMap<String, Object>());
        if (callbackUrl != null && callbackUrl.trim().length() > 0) {
            Map<String, Object> callback = new LinkedHashMap<String, Object>();
            callback.put("url", callbackUrl.trim());
            body.put("callback", callback);
        }
        return asMap(request("POST", "/api/client/scripts/" + enc(scriptId) + "/runs", body, 202, userId, previousRunId));
    }

    /** HTTP 409 from a guarded submission. A successor id identifies the already accepted run. */
    public static final class PreviousRunConflictException extends IOException {
        private static final long serialVersionUID = 1L;
        private final String previousRunStatus;
        private final String successorRunId;

        private PreviousRunConflictException(String message, String previousRunStatus, String successorRunId) {
            super(message);
            this.previousRunStatus = previousRunStatus;
            this.successorRunId = successorRunId;
        }

        public String getPreviousRunStatus() { return previousRunStatus; }
        public String getSuccessorRunId() { return successorRunId; }

        private static IOException fromResponse(String message, String previousRunId, String body) {
            try {
                Map<String, Object> fields = asMap(Json.parse(body));
                Object status = fields.get("previousRunStatus");
                Object successor = fields.get("successorRunId");
                if (previousRunId.equals(fields.get("previousRunId")) && status instanceof String
                        && (successor == null || successor instanceof String)) {
                    return new PreviousRunConflictException(message, (String) status, (String) successor);
                }
            } catch (IOException | IllegalArgumentException ignored) {
                // A non-JSON conflict (for example from a proxy) still carries its HTTP status.
            }
            return new IOException(message);
        }
    }

    /** Full run summary. (GET /api/client/runs/{runId}) */
    public Map<String, Object> getRun(String runId) throws IOException {
        requireText("runId", runId);
        return asMap(request("GET", "/api/client/runs/" + enc(runId), null, 200));
    }

    /** Run status only. (GET /api/client/runs/{runId}/status) */
    public Map<String, Object> getRunStatus(String runId) throws IOException {
        requireText("runId", runId);
        return asMap(request("GET", "/api/client/runs/" + enc(runId) + "/status", null, 200));
    }

    /**
     * Request cancellation of a run. Returns the 202 payload
     * ({@code {runId, status, cancelRequested:true}}); cancelling a RUNNING run is asynchronous —
     * poll ({@link #waitForRunTerminal}) until the run reaches {@code CANCELLED} (or
     * {@code COMPLETED}, if the run finished first). Unknown run → 404, already-terminal → 409,
     * both surfaced as {@link IOException}. (POST /api/client/runs/{runId}/cancel)
     */
    public Map<String, Object> cancelRun(String runId) throws IOException {
        requireText("runId", runId);
        return asMap(request("POST", "/api/client/runs/" + enc(runId) + "/cancel",
            new LinkedHashMap<String, Object>(), 202));
    }

    /** Run result data (available once terminal). (GET /api/client/runs/{runId}/result) */
    public Map<String, Object> getRunResult(String runId) throws IOException {
        requireText("runId", runId);
        return asMap(request("GET", "/api/client/runs/" + enc(runId) + "/result", null, 200));
    }

    /**
     * The run's <b>Result envelope</b> — the whole run viewed as a ProperTee Result
     * ({@code {status, ok, value}}, like a {@code multi} collection entry; the run is "thread #0").
     * Every outcome has the same shape, so callers are always one check away from the value:
     *
     * <pre>
     *   Map&lt;String, Object&gt; env = client.getRunEnvelope(runId);
     *   if (Boolean.TRUE.equals(env.get("ok"))) { use(env.get("value")); }      // script's return value
     *   else { handle(env.get("value")); }   // error message, or {} while still running
     * </pre>
     *
     * {@code status} is {@code "done"} (completed), {@code "error"} (failed / server restarted), or
     * {@code "running"} (not terminal yet). A script that deliberately returns a ProperTee Result
     * nests it inside {@code value} — TeeBox never inspects the shape. Convenience over
     * {@link #getRunResult}'s {@code "result"} field.
     */
    public Map<String, Object> getRunEnvelope(String runId) throws IOException {
        return asMap(getRunResult(runId).get("result"));
    }

    /**
     * Stream a run's result body to {@code out} when the script returned a stream descriptor
     * (e.g. {@code return STREAM_FILE(path)}). The server streams the referenced file directly — the
     * large payload is never materialized in the script engine, the JSON response, or here. Use this
     * for large results (e.g. a multi-MB JSON file); {@link #getRunResult} buffers and parses instead.
     * The caller owns {@code out} (this does not close it). Returns the number of bytes written.
     * (GET /api/client/runs/{runId}/result-stream)
     */
    public long streamRunResult(String runId, OutputStream out) throws IOException {
        requireText("runId", runId);
        if (out == null) {
            throw new IllegalArgumentException("out is required");
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(
            baseUrl + "/api/client/runs/" + enc(runId) + "/result-stream").openConnection();
        try {
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            String token = tokenForPath("/api/client/runs");
            if (token != null && token.length() > 0) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                String body = readBody(conn, code);
                throw new IOException("TeeBox GET result-stream " + runId + " -> HTTP " + code
                    + (body.length() > 0 ? ": " + body : ""));
            }
            InputStream in = conn.getInputStream();
            long total = 0;
            try {
                byte[] buffer = new byte[65536];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    total += read;
                }
            } finally {
                in.close();
            }
            return total;
        } finally {
            conn.disconnect();
        }
    }

    /** Per-status task counts for a run. (GET /api/client/runs/{runId}/tasks-summary) */
    public Map<String, Object> getRunTasksSummary(String runId) throws IOException {
        requireText("runId", runId);
        return asMap(request("GET", "/api/client/runs/" + enc(runId) + "/tasks-summary", null, 200));
    }

    /** List runs of a script. (GET /api/client/scripts/{id}/runs) */
    public List<Object> listScriptRuns(String scriptId) throws IOException {
        requireText("scriptId", scriptId);
        return asList(request("GET", "/api/client/scripts/" + enc(scriptId) + "/runs", null, 200));
    }

    /**
     * Captured output of a run. The script's own {@code PRINT(...)} output and the output of any
     * external {@code SHELL(...)} task it spawned are captured separately, so the response carries
     * both as a {@code {runId, scriptId, version, status, stream, lines, lineCount, taskLines,
     * taskLineCount, taskCount, tasks}} map:
     * <ul>
     *   <li>{@code lines} / {@code lineCount} &mdash; the <b>script</b> {@code PRINT} output (the most
     *       recent {@code RunRegistry.MAX_LOG_LINES}; a server-side ring buffer, so very long output is
     *       truncated to the tail). {@link #getRunStdoutLines} returns just these.</li>
     *   <li>{@code taskLines} / {@code taskLineCount} &mdash; the merged <b>task</b> ({@code SHELL})
     *       output of the run, in spawn order. Most scripts run a single {@code SHELL}, so this is
     *       simply that task's stdout. Each task is tailed to its last 200 lines by default (like the
     *       script ring buffer); pass {@code maxTaskLines} to change it ({@code <= 0} = no line cap).
     *       {@code taskLinesTruncated} is {@code true} when the cap dropped earlier lines.
     *       {@link #getRunTaskStdoutLines} returns just these.</li>
     *   <li>{@code taskCount} / {@code tasks} &mdash; a per-task breakdown ({@code taskId, command,
     *       status, exitCode, lineCount}) to attribute lines when more than one task ran.</li>
     * </ul>
     * Available while the run is RUNNING and after it ends. (GET /api/client/runs/{runId}/stdout)
     */
    public Map<String, Object> getRunStdout(String runId) throws IOException {
        requireText("runId", runId);
        return asMap(request("GET", "/api/client/runs/" + enc(runId) + "/stdout", null, 200));
    }

    /** {@link #getRunStdout(String)} but caps each task's output to the last {@code maxTaskLines}
     *  lines ({@code <= 0} = no line cap, byte-bounded only). (GET /api/client/runs/{runId}/stdout?taskLines=N) */
    public Map<String, Object> getRunStdout(String runId, int maxTaskLines) throws IOException {
        requireText("runId", runId);
        return asMap(request("GET", "/api/client/runs/" + enc(runId) + "/stdout?taskLines=" + maxTaskLines, null, 200));
    }

    /** Captured stderr of a run (script + task), same shape as {@link #getRunStdout}. (GET /api/client/runs/{runId}/stderr) */
    public Map<String, Object> getRunStderr(String runId) throws IOException {
        requireText("runId", runId);
        return asMap(request("GET", "/api/client/runs/" + enc(runId) + "/stderr", null, 200));
    }

    /** {@link #getRunStderr(String)} but caps each task's output to the last {@code maxTaskLines} lines. */
    public Map<String, Object> getRunStderr(String runId, int maxTaskLines) throws IOException {
        requireText("runId", runId);
        return asMap(request("GET", "/api/client/runs/" + enc(runId) + "/stderr?taskLines=" + maxTaskLines, null, 200));
    }

    /** Convenience: just the captured <b>script</b> stdout lines of a run (see {@link #getRunStdout}). */
    public List<String> getRunStdoutLines(String runId) throws IOException {
        return extractLines(getRunStdout(runId), "lines");
    }

    /** Convenience: just the captured <b>script</b> stderr lines of a run (see {@link #getRunStderr}). */
    public List<String> getRunStderrLines(String runId) throws IOException {
        return extractLines(getRunStderr(runId), "lines");
    }

    /**
     * Convenience: just the merged <b>task</b> ({@code SHELL}) stdout lines of a run (see
     * {@link #getRunStdout}). For the common one-SHELL-per-script case this is that command's stdout,
     * fetched by {@code runId} alone (tailed to the server default of 200 lines).
     */
    public List<String> getRunTaskStdoutLines(String runId) throws IOException {
        return extractLines(getRunStdout(runId), "taskLines");
    }

    /** {@link #getRunTaskStdoutLines(String)} but caps each task's output to the last {@code maxTaskLines} lines. */
    public List<String> getRunTaskStdoutLines(String runId, int maxTaskLines) throws IOException {
        return extractLines(getRunStdout(runId, maxTaskLines), "taskLines");
    }

    /** Convenience: just the merged <b>task</b> ({@code SHELL}) stderr lines of a run (see {@link #getRunStderr}). */
    public List<String> getRunTaskStderrLines(String runId) throws IOException {
        return extractLines(getRunStderr(runId), "taskLines");
    }

    /** {@link #getRunTaskStderrLines(String)} but caps each task's output to the last {@code maxTaskLines} lines. */
    public List<String> getRunTaskStderrLines(String runId, int maxTaskLines) throws IOException {
        return extractLines(getRunStderr(runId, maxTaskLines), "taskLines");
    }

    private static List<String> extractLines(Map<String, Object> output, String key) {
        List<String> result = new ArrayList<String>();
        Object lines = output != null ? output.get(key) : null;
        if (lines instanceof List) {
            for (Object line : (List<?>) lines) {
                result.add(line != null ? String.valueOf(line) : "");
            }
        }
        return result;
    }

    /**
     * Block (client-side polling, 50ms&rarr;1s backoff) until the run reaches a terminal state
     * ({@code COMPLETED} / {@code FAILED} / {@code CANCELLED} / {@code SERVER_RESTARTED}) and return its status payload,
     * or throw {@link IOException} if {@code timeoutMs} elapses first. The run keeps executing
     * server-side regardless — the timeout message carries the {@code runId} so you can re-poll.
     */
    public Map<String, Object> waitForRunTerminal(String runId, long timeoutMs)
            throws IOException, InterruptedException {
        requireText("runId", runId);
        long start = System.currentTimeMillis();
        long pollMs = pollIntervalMinMs;
        while ((System.currentTimeMillis() - start) < timeoutMs) {
            Map<String, Object> status = getRunStatus(runId);
            Object value = status.get("status");
            if (isTerminalStatus(value != null ? String.valueOf(value) : null)) {
                return status;
            }
            Thread.sleep(pollMs);
            pollMs = Math.min(pollMs * 2L, pollIntervalMaxMs);
        }
        throw new IOException("Timed out waiting for run " + runId + " after " + timeoutMs + "ms");
    }

    /**
     * Convenience "synchronous run": submit, block until terminal, and return the run's result payload
     * (see {@link #getRunResult}). Throws {@link IOException} if the run ends non-{@code COMPLETED}
     * (carrying the server {@code errorMessage}) or if the wait times out. Best for short / immediate
     * scripts; for long-running jobs prefer {@link #submitRun} + your own polling.
     */
    public Map<String, Object> runAndWait(String scriptId, String version, Map<String, Object> props, long timeoutMs)
            throws IOException, InterruptedException {
        return runAndWait(scriptId, version, props, timeoutMs, null);
    }

    /**
     * {@link #runAndWait(String, String, Map, long)} with an optional submitter id ({@code userId} may
     * be {@code null}), sent as the {@code X-TeeBox-User} header and recorded on the run (see
     * {@link #submitRun(String, String, Map, String, String)}).
     */
    public Map<String, Object> runAndWait(String scriptId, String version, Map<String, Object> props,
                                          long timeoutMs, String userId)
            throws IOException, InterruptedException {
        return runAndWait(scriptId, version, props, timeoutMs, userId, null);
    }

    /** Wait for a submission guarded by the previous runId of this job. */
    public Map<String, Object> runAndWait(String scriptId, String version, Map<String, Object> props,
                                          long timeoutMs, String userId, String previousRunId)
            throws IOException, InterruptedException {
        Map<String, Object> submitted = submitRun(scriptId, version, props, null, userId, previousRunId);
        Object runIdValue = submitted.get("runId");
        if (runIdValue == null) {
            throw new IOException("Submit response did not include a runId");
        }
        String runId = String.valueOf(runIdValue);
        Map<String, Object> status = waitForRunTerminal(runId, timeoutMs);
        String terminal = status.get("status") != null ? String.valueOf(status.get("status")) : null;
        if (!"COMPLETED".equals(terminal)) {
            Object error = status.get("errorMessage");
            throw new IOException("Run " + runId + " ended " + terminal + (error != null ? ": " + error : ""));
        }
        return getRunResult(runId);
    }

    /**
     * Thrown by {@link #runAndStream} for any failure <b>after</b> the run was submitted (timeout,
     * non-{@code COMPLETED} terminal, or a non-stream / unavailable result). Carries the {@code runId}
     * so the caller can re-fetch via {@link #streamRunResult} (the run keeps executing server-side)
     * without parsing the message. {@link #getRunId()} may be null only if the submit itself failed.
     */
    public static class RunStreamException extends IOException {
        private final String runId;
        public RunStreamException(String runId, String message) {
            super(message);
            this.runId = runId;
        }
        public RunStreamException(String runId, String message, Throwable cause) {
            super(message);
            if (cause != null) initCause(cause);
            this.runId = runId;
        }
        public String getRunId() {
            return runId;
        }
    }

    /**
     * Convenience for file-streaming scripts (those returning {@code STREAM_FILE(path)}): submit, block
     * until terminal (client-side polling), then stream the result body to {@code out} via
     * {@link #streamRunResult}. The large payload is never materialized in the engine, the JSON
     * response, or here. Returns the number of bytes streamed. Any failure <b>after</b> submit (the run
     * ends non-{@code COMPLETED}, the wait times out, the result is not a stream (HTTP 409), or the
     * wait is interrupted) is thrown as {@link RunStreamException} — so {@link RunStreamException#getRunId()}
     * always yields the submitted run, which keeps executing server-side and can be re-fetched via
     * {@link #streamRunResult}. (On interruption the thread's interrupt flag is restored and the cause
     * is an {@link InterruptedException}.) The caller owns {@code out} (this does not close it).
     */
    public long runAndStream(String scriptId, String version, Map<String, Object> props,
                             OutputStream out, long timeoutMs) throws IOException {
        return runAndStream(scriptId, version, props, out, timeoutMs, null);
    }

    /**
     * {@link #runAndStream(String, String, Map, OutputStream, long)} with an optional submitter id
     * ({@code userId} may be {@code null}), sent as the {@code X-TeeBox-User} header and recorded on
     * the run (see {@link #submitRun(String, String, Map, String, String)}).
     */
    public long runAndStream(String scriptId, String version, Map<String, Object> props,
                             OutputStream out, long timeoutMs, String userId) throws IOException {
        return runAndStream(scriptId, version, props, out, timeoutMs, userId, null);
    }

    /** Stream the result of a submission guarded by the previous runId of this job. */
    public long runAndStream(String scriptId, String version, Map<String, Object> props,
                             OutputStream out, long timeoutMs, String userId, String previousRunId) throws IOException {
        if (out == null) {
            throw new IllegalArgumentException("out is required");
        }
        Map<String, Object> submitted = submitRun(scriptId, version, props, null, userId, previousRunId);
        Object runIdValue = submitted.get("runId");
        if (runIdValue == null) {
            throw new IOException("Submit response did not include a runId");
        }
        String runId = String.valueOf(runIdValue);
        try {
            Map<String, Object> status = waitForRunTerminal(runId, timeoutMs);
            String terminal = status.get("status") != null ? String.valueOf(status.get("status")) : null;
            if (!"COMPLETED".equals(terminal)) {
                Object error = status.get("errorMessage");
                throw new RunStreamException(runId,
                    "Run " + runId + " ended " + terminal + (error != null ? ": " + error : ""));
            }
            return streamRunResult(runId, out);
        } catch (RunStreamException e) {
            throw e;
        } catch (IOException e) {
            // wait timeout or stream failure (e.g. 409 not-a-stream) — attach the runId
            throw new RunStreamException(runId, e.getMessage(), e);
        } catch (InterruptedException e) {
            // restore the interrupt flag, but still surface the runId so the run is recoverable
            Thread.currentThread().interrupt();
            throw new RunStreamException(runId, "Interrupted while waiting for run " + runId, e);
        }
    }

    /**
     * Block until the run publishes a value under {@code key} (via an {@code outputRules} capture) and
     * return it, polling {@link #getRun} (whose summary carries the {@code published} map). Useful for
     * surfacing a long job's id mid-run. Throws {@link IOException} if the run terminates without ever
     * publishing {@code key}, or if {@code timeoutMs} elapses. Returning early does NOT stop the run.
     */
    public Object waitForPublished(String runId, String key, long timeoutMs)
            throws IOException, InterruptedException {
        requireText("runId", runId);
        requireText("key", key);
        long start = System.currentTimeMillis();
        long pollMs = pollIntervalMinMs;
        while ((System.currentTimeMillis() - start) < timeoutMs) {
            Map<String, Object> run = getRun(runId);
            Object published = run.get("published");
            if (published instanceof Map) {
                Object value = ((Map<?, ?>) published).get(key);
                if (value != null) {
                    return value;
                }
            }
            String status = run.get("status") != null ? String.valueOf(run.get("status")) : null;
            if (isTerminalStatus(status)) {
                throw new IOException("Run " + runId + " ended " + status + " without publishing '" + key + "'");
            }
            Thread.sleep(pollMs);
            pollMs = Math.min(pollMs * 2L, pollIntervalMaxMs);
        }
        throw new IOException("Timed out waiting for published key '" + key + "' on run " + runId
            + " after " + timeoutMs + "ms");
    }

    /**
     * Block until a continuous capture under {@code key} has published at least {@code minCount}
     * values (the {@code published} map's {@code key.count}), and return the current
     * {@code key.values} list. Companion to {@link #continuousOutputRule}. Throws {@link IOException}
     * if the run terminates before reaching {@code minCount}, or on timeout. Requires TeeBox &gt;= 1.17.0.
     */
    public List<Object> waitForPublishedCount(String runId, String key, int minCount, long timeoutMs)
            throws IOException, InterruptedException {
        requireText("runId", runId);
        requireText("key", key);
        long start = System.currentTimeMillis();
        long pollMs = pollIntervalMinMs;
        while ((System.currentTimeMillis() - start) < timeoutMs) {
            Map<String, Object> run = getRun(runId);
            Object published = run.get("published");
            if (published instanceof Map) {
                Map<?, ?> map = (Map<?, ?>) published;
                Object count = map.get(key + ".count");
                if (count instanceof Number && ((Number) count).longValue() >= minCount) {
                    Object values = map.get(key + ".values");
                    if (values instanceof List) {
                        List<Object> out = new ArrayList<Object>();
                        for (Object v : (List<?>) values) {
                            out.add(v);
                        }
                        return out;
                    }
                }
            }
            String status = run.get("status") != null ? String.valueOf(run.get("status")) : null;
            if (isTerminalStatus(status)) {
                throw new IOException("Run " + runId + " ended " + status + " before '" + key
                    + "' reached " + minCount + " captures");
            }
            Thread.sleep(pollMs);
            pollMs = Math.min(pollMs * 2L, pollIntervalMaxMs);
        }
        throw new IOException("Timed out waiting for " + minCount + " captures of '" + key + "' on run "
            + runId + " after " + timeoutMs + "ms");
    }

    private static boolean isTerminalStatus(String status) {
        return "COMPLETED".equals(status) || "FAILED".equals(status)
            || "CANCELLED".equals(status) || "SERVER_RESTARTED".equals(status);
    }

    // ===================== HTTP plumbing =====================

    private Object request(String method, String path, Object body, int expectedStatus) throws IOException {
        return request(method, path, body, expectedStatus, null, null);
    }

    private Object request(String method, String path, Object body, int expectedStatus,
                           String userId, String previousRunId) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(baseUrl + path).openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("Accept", "application/json");
            if (userId != null && userId.trim().length() > 0) {
                conn.setRequestProperty("X-TeeBox-User", userId.trim());
            }
            if (previousRunId != null) {
                requireText("previousRunId", previousRunId);
                conn.setRequestProperty("X-TeeBox-Previous-Run-Id", previousRunId.trim());
            }
            String token = tokenForPath(path);
            if (token != null && token.length() > 0) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] payload = Json.write(body).getBytes("UTF-8");
                OutputStream out = conn.getOutputStream();
                try {
                    out.write(payload);
                } finally {
                    out.close();
                }
            }
            int code = conn.getResponseCode();
            String responseBody = readBody(conn, code);
            if (code != expectedStatus) {
                String message = "TeeBox " + method + " " + path + " -> HTTP " + code
                    + (responseBody.length() > 0 ? ": " + responseBody : "");
                if (code == 409 && previousRunId != null) {
                    throw PreviousRunConflictException.fromResponse(message, previousRunId.trim(), responseBody);
                }
                throw new IOException(message);
            }
            return responseBody.length() == 0 ? null : Json.parse(responseBody);
        } finally {
            conn.disconnect();
        }
    }

    private static String readBody(HttpURLConnection conn, int code) throws IOException {
        InputStream in = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
        if (in == null) {
            return "";
        }
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
            return new String(buffer.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }

    private static String enc(String segment) {
        try {
            return URLEncoder.encode(segment, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException("UTF-8 unavailable", e);
        }
    }

    private static void requireText(String name, String value) {
        if (value == null || value.trim().length() == 0) {
            throw new IllegalArgumentException(name + " is required");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) throws IOException {
        if (value == null) {
            return new LinkedHashMap<String, Object>();
        }
        if (value instanceof Map) {
            return (Map<String, Object>) value;
        }
        throw new IOException("Expected a JSON object but got " + value.getClass().getSimpleName());
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object value) throws IOException {
        if (value == null) {
            return new ArrayList<Object>();
        }
        if (value instanceof List) {
            return (List<Object>) value;
        }
        throw new IOException("Expected a JSON array but got " + value.getClass().getSimpleName());
    }

    // ===================== Minimal JSON (RFC 8259 subset, zero-dependency) =====================

    /**
     * Tiny JSON codec. {@link #parse} returns {@code Map<String,Object>} / {@code List<Object>} /
     * {@code String} / {@code Double} / {@code Boolean} / {@code null}; {@link #write} accepts the same
     * plus any {@link Number} and {@link Boolean}. Sufficient for TeeBox payloads; not a general library.
     */
    public static final class Json {

        private Json() {
        }

        public static Object parse(String text) {
            if (text == null) {
                return null;
            }
            Parser parser = new Parser(text);
            parser.skipWhitespace();
            Object value = parser.parseValue();
            parser.skipWhitespace();
            if (!parser.atEnd()) {
                throw new IllegalArgumentException("Trailing content in JSON at index " + parser.index());
            }
            return value;
        }

        public static String write(Object value) {
            StringBuilder sb = new StringBuilder();
            writeValue(sb, value);
            return sb.toString();
        }

        private static void writeValue(StringBuilder sb, Object value) {
            if (value == null) {
                sb.append("null");
            } else if (value instanceof String) {
                writeString(sb, (String) value);
            } else if (value instanceof Boolean) {
                sb.append(((Boolean) value).booleanValue() ? "true" : "false");
            } else if (value instanceof Double || value instanceof Float) {
                double d = ((Number) value).doubleValue();
                if (Double.isNaN(d) || Double.isInfinite(d)) {
                    sb.append("null");
                } else {
                    sb.append(value.toString());
                }
            } else if (value instanceof Number) {
                sb.append(value.toString());
            } else if (value instanceof Map) {
                writeObject(sb, (Map<?, ?>) value);
            } else if (value instanceof Iterable) {
                writeArray(sb, (Iterable<?>) value);
            } else {
                // Fallback: serialize unknown types as their string form.
                writeString(sb, value.toString());
            }
        }

        private static void writeObject(StringBuilder sb, Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                writeString(sb, String.valueOf(entry.getKey()));
                sb.append(':');
                writeValue(sb, entry.getValue());
            }
            sb.append('}');
        }

        private static void writeArray(StringBuilder sb, Iterable<?> list) {
            sb.append('[');
            boolean first = true;
            for (Object item : list) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                writeValue(sb, item);
            }
            sb.append(']');
        }

        private static void writeString(StringBuilder sb, String text) {
            sb.append('"');
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                switch (c) {
                    case '"':  sb.append("\\\""); break;
                    case '\\': sb.append("\\\\"); break;
                    case '\n': sb.append("\\n"); break;
                    case '\r': sb.append("\\r"); break;
                    case '\t': sb.append("\\t"); break;
                    case '\b': sb.append("\\b"); break;
                    case '\f': sb.append("\\f"); break;
                    default:
                        if (c < 0x20) {
                            sb.append("\\u");
                            String hex = Integer.toHexString(c);
                            for (int p = hex.length(); p < 4; p++) {
                                sb.append('0');
                            }
                            sb.append(hex);
                        } else {
                            sb.append(c);
                        }
                }
            }
            sb.append('"');
        }

        private static final class Parser {
            private final String s;
            private final int len;
            private int i;

            Parser(String s) {
                this.s = s;
                this.len = s.length();
            }

            int index() {
                return i;
            }

            boolean atEnd() {
                return i >= len;
            }

            void skipWhitespace() {
                while (i < len) {
                    char c = s.charAt(i);
                    if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                        i++;
                    } else {
                        break;
                    }
                }
            }

            Object parseValue() {
                skipWhitespace();
                if (i >= len) {
                    throw err("Unexpected end of JSON");
                }
                char c = s.charAt(i);
                switch (c) {
                    case '{': return parseObject();
                    case '[': return parseArray();
                    case '"': return parseString();
                    case 't': case 'f': return parseBoolean();
                    case 'n': return parseNull();
                    default:  return parseNumber();
                }
            }

            private Map<String, Object> parseObject() {
                expect('{');
                Map<String, Object> map = new LinkedHashMap<String, Object>();
                skipWhitespace();
                if (peek() == '}') {
                    i++;
                    return map;
                }
                while (true) {
                    skipWhitespace();
                    if (peek() != '"') {
                        throw err("Expected string key");
                    }
                    String key = parseString();
                    skipWhitespace();
                    expect(':');
                    Object value = parseValue();
                    map.put(key, value);
                    skipWhitespace();
                    char c = next();
                    if (c == ',') {
                        continue;
                    }
                    if (c == '}') {
                        break;
                    }
                    throw err("Expected ',' or '}' but got '" + c + "'");
                }
                return map;
            }

            private List<Object> parseArray() {
                expect('[');
                List<Object> list = new ArrayList<Object>();
                skipWhitespace();
                if (peek() == ']') {
                    i++;
                    return list;
                }
                while (true) {
                    Object value = parseValue();
                    list.add(value);
                    skipWhitespace();
                    char c = next();
                    if (c == ',') {
                        continue;
                    }
                    if (c == ']') {
                        break;
                    }
                    throw err("Expected ',' or ']' but got '" + c + "'");
                }
                return list;
            }

            private String parseString() {
                expect('"');
                StringBuilder sb = new StringBuilder();
                while (true) {
                    char c = next();
                    if (c == '"') {
                        break;
                    }
                    if (c == '\\') {
                        char e = next();
                        switch (e) {
                            case '"':  sb.append('"'); break;
                            case '\\': sb.append('\\'); break;
                            case '/':  sb.append('/'); break;
                            case 'b':  sb.append('\b'); break;
                            case 'f':  sb.append('\f'); break;
                            case 'n':  sb.append('\n'); break;
                            case 'r':  sb.append('\r'); break;
                            case 't':  sb.append('\t'); break;
                            case 'u':  sb.append((char) parseHex4()); break;
                            default:   throw err("Invalid escape '\\" + e + "'");
                        }
                    } else {
                        sb.append(c);
                    }
                }
                return sb.toString();
            }

            private int parseHex4() {
                if (i + 4 > len) {
                    throw err("Invalid \\u escape");
                }
                int value = 0;
                for (int k = 0; k < 4; k++) {
                    char c = s.charAt(i++);
                    value <<= 4;
                    if (c >= '0' && c <= '9') {
                        value += c - '0';
                    } else if (c >= 'a' && c <= 'f') {
                        value += 10 + (c - 'a');
                    } else if (c >= 'A' && c <= 'F') {
                        value += 10 + (c - 'A');
                    } else {
                        throw err("Invalid hex digit '" + c + "'");
                    }
                }
                return value;
            }

            private Boolean parseBoolean() {
                if (s.startsWith("true", i)) {
                    i += 4;
                    return Boolean.TRUE;
                }
                if (s.startsWith("false", i)) {
                    i += 5;
                    return Boolean.FALSE;
                }
                throw err("Invalid literal at index " + i);
            }

            private Object parseNull() {
                if (s.startsWith("null", i)) {
                    i += 4;
                    return null;
                }
                throw err("Invalid literal at index " + i);
            }

            private Double parseNumber() {
                int start = i;
                if (i < len && s.charAt(i) == '-') {
                    i++;
                }
                while (i < len && isNumberChar(s.charAt(i))) {
                    i++;
                }
                if (i == start) {
                    throw err("Invalid number at index " + start);
                }
                try {
                    return Double.valueOf(s.substring(start, i));
                } catch (NumberFormatException e) {
                    throw err("Invalid number '" + s.substring(start, i) + "'");
                }
            }

            private static boolean isNumberChar(char c) {
                return (c >= '0' && c <= '9') || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-';
            }

            private char peek() {
                if (i >= len) {
                    throw err("Unexpected end of JSON");
                }
                return s.charAt(i);
            }

            private char next() {
                if (i >= len) {
                    throw err("Unexpected end of JSON");
                }
                return s.charAt(i++);
            }

            private void expect(char c) {
                char actual = next();
                if (actual != c) {
                    throw err("Expected '" + c + "' but got '" + actual + "'");
                }
            }

            private IllegalArgumentException err(String message) {
                return new IllegalArgumentException(message);
            }
        }
    }
}
