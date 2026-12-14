package com.flatide.teebox;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

public class TeeBoxConfig {
    static final long DEFAULT_RETENTION_MS = 24L * 60L * 60L * 1000L;
    static final long DEFAULT_ARCHIVE_RETENTION_MS = 7L * DEFAULT_RETENTION_MS;

    public String bindAddress = "127.0.0.1";
    public int port = 18080;
    public File dataDir;
    public int maxConcurrentRuns = 64;
    public String apiToken;
    public String clientApiToken;
    public String publisherApiToken;
    public String adminApiToken;
    public String adminUser;
    public String adminPassword;
    /** Allowed roots for STREAM_FILE results (File.pathSeparator list). Empty ⇒ default to [dataDir]. */
    public String streamRoots;
    /** Explicit selection only. Each worker has a dedicated credential for its own queue. */
    public Set<String> shellHosts = Set.of();
    public Map<String, String> shellWorkerTokens = Map.of();
    public long shellWorkerTimeoutMs = 30_000L;
    /** Enable the run-terminal webhook delivery subsystem (opt-in). */
    public boolean webhookEnabled = false;
    /** Comma-separated host[:port] allowlist for webhook callback URLs (required when enabled). */
    public String webhookUrlAllowlist;
    /** Per-POST connect/read timeout (ms) for webhook delivery. */
    public int webhookTimeoutMs = 10000;
    /** Server-default run execution timeout (ms, measured from RUNNING; duration syntax accepted,
     *  e.g. "30m"). 0 = off. A per-run {@code timeoutMs} request field overrides it. */
    public long runTimeoutMs = 0;
    /** Retained script-output ring size per run (stdout and stderr each). 0 = default (200). */
    public int runOutputMaxLines = 0;
    /** Age since completion before archival; negative disables archival. */
    public long runRetentionMs = DEFAULT_RETENTION_MS;
    /** Total age since completion before purge, not an additional archive window. */
    public long runArchiveRetentionMs = DEFAULT_ARCHIVE_RETENTION_MS;
    /** Archive/purge sweep interval; must be positive. Changes require a restart. */
    public long maintenanceIntervalMs = 60L * 1000L;
    /** Age since soft deletion before script purge; negative disables purge. */
    public long scriptRetentionMs = DEFAULT_ARCHIVE_RETENTION_MS;
    /** Uses the propertee.task.* namespace, independently of Run retention. */
    public long taskRetentionMs = DEFAULT_RETENTION_MS;
    public long taskArchiveRetentionMs = DEFAULT_ARCHIVE_RETENTION_MS;
    /** Max concurrent interactive debug sessions (each holds a dedicated debug-executor thread
     *  for its whole lifetime — keep this small). */
    public int debugMaxSessions = DebugSessionManager.DEFAULT_MAX_SESSIONS;
    /** Idle timeout for a debug session (no API activity; status polling counts as activity;
     *  duration syntax accepted, e.g. "30m"). Abandoned sessions are killed by maintenance. */
    public long debugIdleTimeoutMs = DebugSessionManager.DEFAULT_IDLE_TIMEOUT_MS;
    /** Distinguishes this instance's admin session cookie from other TeeBox instances on the same
     *  host (browsers scope cookies by host+path, NOT port — two instances on the same host would
     *  otherwise share one {@code teebox-session} cookie and log each other out). Blank ⇒ the bound
     *  port is used, which already differs per instance. Sanitized to [A-Za-z0-9_-]. */
    public String instanceId;
    public static TeeBoxConfig fromArgs(String[] args) {
        File configFile = resolveConfigFile(args);
        Properties fileProps = loadProperties(configFile);
        return fromSources(fileProps);
    }

    public static TeeBoxConfig fromSystemProperties() {
        return fromSources(new Properties());
    }

    private static TeeBoxConfig fromSources(Properties fileProps) {
        TeeBoxConfig config = new TeeBoxConfig();
        String bind = getSetting("bind", fileProps);
        if (bind != null && bind.trim().length() > 0) {
            config.bindAddress = bind.trim();
        }
        String port = getSetting("port", fileProps);
        if (port != null && port.trim().length() > 0) {
            config.port = Integer.parseInt(port.trim());
        }
        String dataDir = getSetting("dataDir", fileProps);
        if (dataDir == null || dataDir.trim().length() == 0) {
            throw new IllegalArgumentException("TeeBox setting propertee.teebox.dataDir is required");
        }
        String maxRuns = getSetting("maxRuns", fileProps);
        if (maxRuns != null && maxRuns.trim().length() > 0) {
            config.maxConcurrentRuns = Integer.parseInt(maxRuns.trim());
        }
        String apiToken = getSetting("apiToken", fileProps);
        if (apiToken != null && apiToken.trim().length() > 0) {
            config.apiToken = apiToken.trim();
        }
        String clientApiToken = getSetting("clientApiToken", fileProps);
        if (clientApiToken != null && clientApiToken.trim().length() > 0) {
            config.clientApiToken = clientApiToken.trim();
        }
        String publisherApiToken = getSetting("publisherApiToken", fileProps);
        if (publisherApiToken != null && publisherApiToken.trim().length() > 0) {
            config.publisherApiToken = publisherApiToken.trim();
        }
        String adminApiToken = getSetting("adminApiToken", fileProps);
        if (adminApiToken != null && adminApiToken.trim().length() > 0) {
            config.adminApiToken = adminApiToken.trim();
        }
        config.dataDir = canonicalFile(new File(dataDir.trim()));
        String adminUser = getSetting("adminUser", fileProps);
        if (adminUser != null && adminUser.trim().length() > 0) {
            config.adminUser = adminUser.trim();
        }
        String adminPassword = getSetting("adminPassword", fileProps);
        if (adminPassword != null && adminPassword.trim().length() > 0) {
            config.adminPassword = adminPassword.trim();
        }
        String streamRoots = getSetting("streamRoots", fileProps);
        if (streamRoots != null && streamRoots.trim().length() > 0) {
            config.streamRoots = streamRoots.trim();
        }
        config.shellHosts = RemoteShell.parseHosts(getSetting("shellHosts", fileProps));
        Map<String, String> tokens = new HashMap<>();
        for (String host : config.shellHosts) {
            String token = getSetting("shellWorkerToken." + host, fileProps);
            if (token == null || token.isBlank() || tokens.containsValue(token.trim())) {
                throw new IllegalArgumentException("A distinct propertee.teebox.shellWorkerToken." + host + " is required");
            }
            tokens.put(host, token.trim());
        }
        config.shellWorkerTokens = Map.copyOf(tokens);
        config.shellWorkerTimeoutMs = positiveDurationSetting("propertee.teebox.shellWorkerTimeoutMs",
                fileProps, config.shellWorkerTimeoutMs);
        String webhookEnabled = getSetting("webhookEnabled", fileProps);
        if (webhookEnabled != null) {
            config.webhookEnabled = Boolean.parseBoolean(webhookEnabled.trim());
        }
        String webhookUrlAllowlist = getSetting("webhookUrlAllowlist", fileProps);
        if (webhookUrlAllowlist != null && webhookUrlAllowlist.trim().length() > 0) {
            config.webhookUrlAllowlist = webhookUrlAllowlist.trim();
        }
        String webhookTimeoutMs = getSetting("webhookTimeoutMs", fileProps);
        if (webhookTimeoutMs != null && webhookTimeoutMs.trim().length() > 0) {
            config.webhookTimeoutMs = Integer.parseInt(webhookTimeoutMs.trim());
        }
        config.runTimeoutMs = durationSetting("propertee.teebox.runTimeoutMs", fileProps, config.runTimeoutMs);
        String runOutputMaxLines = getSetting("runOutputMaxLines", fileProps);
        if (runOutputMaxLines != null && runOutputMaxLines.trim().length() > 0) {
            config.runOutputMaxLines = Integer.parseInt(runOutputMaxLines.trim());
        }
        config.runRetentionMs = durationSetting("propertee.teebox.runRetentionMs", fileProps, config.runRetentionMs);
        config.runArchiveRetentionMs = durationSetting("propertee.teebox.runArchiveRetentionMs", fileProps, config.runArchiveRetentionMs);
        config.maintenanceIntervalMs = positiveDurationSetting("propertee.teebox.maintenanceIntervalMs", fileProps, config.maintenanceIntervalMs);
        config.scriptRetentionMs = durationSetting("propertee.teebox.scriptRetentionMs", fileProps, config.scriptRetentionMs);
        config.taskRetentionMs = durationSetting("propertee.task.retentionMs", fileProps, config.taskRetentionMs);
        config.taskArchiveRetentionMs = durationSetting("propertee.task.archiveRetentionMs", fileProps, config.taskArchiveRetentionMs);
        String debugMaxSessions = getSetting("debugMaxSessions", fileProps);
        if (debugMaxSessions != null && debugMaxSessions.trim().length() > 0) {
            config.debugMaxSessions = Integer.parseInt(debugMaxSessions.trim());
        }
        config.debugIdleTimeoutMs = durationSetting("propertee.teebox.debugIdleTimeoutMs", fileProps, config.debugIdleTimeoutMs);
        String instanceId = getSetting("instanceId", fileProps);
        if (instanceId != null && instanceId.trim().length() > 0) {
            config.instanceId = instanceId.trim();
        }
        return config;
    }

    /**
     * The admin session cookie name for this instance: {@code teebox-session-<id>}, where the id is
     * the sanitized {@link #instanceId} when set, otherwise the bound port. Making it instance-
     * specific keeps two TeeBox instances on the same host from clobbering each other's login cookie
     * (cookies are scoped by host+path, not port).
     */
    public String sessionCookieName() {
        String raw = instanceId != null && instanceId.trim().length() > 0
                ? instanceId.trim() : Integer.toString(port);
        String safe = raw.replaceAll("[^A-Za-z0-9_-]", "-");
        if (safe.isEmpty()) safe = Integer.toString(port);
        return "teebox-session-" + safe;
    }

    public String tokenForClientApi() {
        return firstNonBlank(clientApiToken, apiToken);
    }

    public String tokenForPublisherApi() {
        return firstNonBlank(publisherApiToken, apiToken);
    }

    public String tokenForAdminApi() {
        return firstNonBlank(adminApiToken, apiToken);
    }

    private static String getSetting(String suffix, Properties fileProps) {
        return getSettingByKey("propertee.teebox." + suffix, fileProps);
    }

    private static String getSettingByKey(String key, Properties fileProps) {
        String sysValue = System.getProperty(key);
        if (sysValue != null && sysValue.trim().length() > 0) {
            return sysValue;
        }
        String fileValue = fileProps.getProperty(key);
        if (fileValue != null && fileValue.trim().length() > 0) {
            return fileValue;
        }
        return null;
    }

    /** A duration setting (-D over file over {@code defaultValue}); any long is accepted. */
    private static long durationSetting(String key, Properties fileProps, long defaultValue) {
        return parseDurationSetting(key, getSettingByKey(key, fileProps), defaultValue, false);
    }

    /** Like {@link #durationSetting} but the resolved value must be greater than zero. */
    private static long positiveDurationSetting(String key, Properties fileProps, long defaultValue) {
        return parseDurationSetting(key, getSettingByKey(key, fileProps), defaultValue, true);
    }

    /** Preserve -D overrides for programmatic/legacy constructors too, without global writes. */
    static long durationProperty(String key, long configuredValue) {
        return parseDurationSetting(key, System.getProperty(key), configuredValue, false);
    }

    /** Like {@link #durationProperty} but the resolved value must be greater than zero. */
    static long positiveDurationProperty(String key, long configuredValue) {
        return parseDurationSetting(key, System.getProperty(key), configuredValue, true);
    }

    private static long parseDurationSetting(String key, String raw, long defaultValue, boolean mustBePositive) {
        long value = defaultValue;
        if (raw != null && !raw.isBlank()) {
            try {
                value = DurationParser.parseMillis(raw);
            } catch (RuntimeException e) {
                // Falling back to a short default here could destroy retained history.
                throw new IllegalArgumentException("Invalid duration for " + key + ": " + raw, e);
            }
        }
        if (mustBePositive && value <= 0) {
            throw new IllegalArgumentException(key + " must be greater than zero");
        }
        return value;
    }

    private static File resolveConfigFile(String[] args) {
        String configured = System.getProperty("propertee.teebox.config");
        if (configured != null && configured.trim().length() > 0) {
            return canonicalFile(new File(configured.trim()));
        }
        if (args == null) {
            return null;
        }
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("--config".equals(arg) || "-c".equals(arg)) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException(arg + " requires a file path");
                }
                return canonicalFile(new File(args[i + 1]));
            }
            if (arg != null && arg.startsWith("--config=")) {
                return canonicalFile(new File(arg.substring("--config=".length())));
            }
        }
        return null;
    }

    private static Properties loadProperties(File file) {
        Properties props = new Properties();
        if (file == null) {
            return props;
        }
        if (!file.exists() || !file.isFile()) {
            throw new IllegalArgumentException("TeeBox server config file not found: " + file.getPath());
        }
        InputStream input = null;
        try {
            input = new FileInputStream(file);
            props.load(input);
            return props;
        } catch (IOException e) {
            throw new IllegalArgumentException("Failed to read TeeBox server config: " + file.getPath(), e);
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException e) {
                    // ignore
                }
            }
        }
    }

    private static File canonicalFile(File file) {
        try {
            return file.getCanonicalFile();
        } catch (IOException e) {
            throw new IllegalArgumentException("Failed to resolve path: " + file.getPath(), e);
        }
    }

    private static String firstNonBlank(String primary, String fallback) {
        if (primary != null && primary.trim().length() > 0) {
            return primary.trim();
        }
        if (fallback != null && fallback.trim().length() > 0) {
            return fallback.trim();
        }
        return null;
    }
}
