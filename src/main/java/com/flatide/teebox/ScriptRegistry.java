package com.flatide.teebox;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.flatide.propertee2.core.ScriptParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class ScriptRegistry {
    private final File registryDir;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    public ScriptRegistry(File dataDir) {
        this.registryDir = new File(dataDir, "script-registry");
        if (!registryDir.exists() && !registryDir.mkdirs()) {
            throw new IllegalStateException("Failed to create script registry directory: " + registryDir.getAbsolutePath());
        }
        // A registry directory that cannot be listed or searched reads as one with no scripts in
        // it (see DataDirectory): the registry is not made over it.
        new DataDirectory(registryDir, "script registry", "the scripts in it would be missing from"
                + " this server as if none were registered.").requireReadable();
    }

    public synchronized List<ScriptInfo> listScripts() {
        return listScripts(false);
    }

    public synchronized List<ScriptInfo> listScripts(boolean includeDeleted) {
        File[] dirs = registryDir.listFiles();
        List<ScriptInfo> scripts = new ArrayList<ScriptInfo>();
        if (dirs == null) {
            return scripts;
        }
        Arrays.sort(dirs, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareTo(b.getName());
            }
        });
        for (File dir : dirs) {
            if (!dir.isDirectory()) {
                continue;
            }
            ScriptInfo info = loadScript(dir.getName());
            if (info != null && (includeDeleted || info.deletedAt == 0)) {
                scripts.add(info);
            }
        }
        return scripts;
    }

    public synchronized ScriptInfo loadScript(String scriptId) {
        validateName("scriptId", scriptId);
        File metaFile = scriptMetaFile(scriptId);
        if (!metaFile.exists()) {
            return null;
        }
        InputStream input = null;
        try {
            input = new FileInputStream(metaFile);
            String json = readAll(input);
            ScriptInfo info = gson.fromJson(json, ScriptInfo.class);
            if (info == null) {
                return null;
            }
            if (info.duplicateRunPolicy == null) info.duplicateRunPolicy = DuplicateRunPolicy.REJECT;
            markActiveVersion(info);
            sortVersions(info);
            normalizeOutputRules(info);
            return info;
        } catch (IOException e) {
            return null;
        } finally {
            closeQuietly(input);
        }
    }

    public synchronized ScriptInfo registerVersion(String scriptId,
                                                   String version,
                                                   String content,
                                                   String description,
                                                   List<String> labels,
                                                   boolean activate) {
        return registerVersion(scriptId, version, content, description, labels, activate, null);
    }

    public synchronized ScriptInfo registerVersion(String scriptId,
                                                   String version,
                                                   String content,
                                                   String description,
                                                   List<String> labels,
                                                   boolean activate,
                                                   List<OutputPublishRule> outputRules) {
        return registerVersion(scriptId, version, content, description, labels, activate, outputRules, null);
    }

    /**
     * @param owner admin-UI username recorded as the script owner. Applied only when this call
     *              <i>creates</i> the script (its first version); adding a version to an existing
     *              script never changes ownership. null (e.g. API/publisher registration) leaves the
     *              owner unset — such scripts are admin-only in the UI.
     */
    public synchronized ScriptInfo registerVersion(String scriptId,
                                                   String version,
                                                   String content,
                                                   String description,
                                                   List<String> labels,
                                                   boolean activate,
                                                   List<OutputPublishRule> outputRules,
                                                   String owner) {
        return registerVersionDetailed(scriptId, version, content, description, labels, activate, outputRules, owner).script;
    }

    /** A registered version: the updated script plus the version identifier that was assigned. */
    public static class RegisteredVersion {
        public final ScriptInfo script;
        public final String version;

        RegisteredVersion(ScriptInfo script, String version) {
            this.script = script;
            this.version = version;
        }
    }

    /**
     * Like {@link #registerVersion(String, String, String, String, List, boolean, List, String)},
     * additionally reporting the version identifier actually assigned (explicit or auto-incremented).
     * A caller that must point at the new version afterwards (e.g. the admin UI's post-save
     * redirect) needs the identifier from here — inferring "newest" from the sorted versions list is
     * ambiguous when createdAt ties.
     */
    public synchronized RegisteredVersion registerVersionDetailed(String scriptId,
                                                   String version,
                                                   String content,
                                                   String description,
                                                   List<String> labels,
                                                   boolean activate,
                                                   List<OutputPublishRule> outputRules,
                                                   String owner) {
        // Compatibility overload for pre-alias callers. Version labels are intentionally ignored.
        return registerVersionDetailedWithAlias(scriptId, version, content, description, null,
            activate, outputRules, owner);
    }

    /** Register a version while optionally setting/clearing the script-level display alias. */
    public synchronized RegisteredVersion registerVersionDetailedWithAlias(String scriptId,
                                                   String version,
                                                   String content,
                                                   String description,
                                                   String alias,
                                                   boolean activate,
                                                   List<OutputPublishRule> outputRules,
                                                   String owner) {
        return registerVersionDetailedWithAlias(scriptId, version, content, description, alias,
                activate, outputRules, owner, null);
    }

    public synchronized RegisteredVersion registerVersionDetailedWithAlias(String scriptId,
                                                   String version, String content, String description,
                                                   String alias, boolean activate,
                                                   List<OutputPublishRule> outputRules, String owner,
                                                   ScriptInputSchema inputSchema) {
        validateName("scriptId", scriptId);
        if (content == null || content.trim().length() == 0) {
            throw new IllegalArgumentException("content is required");
        }
        validateScript(content);

        ScriptInfo info = loadScript(scriptId);
        long now = System.currentTimeMillis();
        // A version added to a pre-existing script (incl. an empty shell from createScript) never
        // auto-activates — activation is explicit. Only a script created together with its first
        // version in this same call still auto-activates (preserves the Publisher API's one-shot
        // register→runnable behavior).
        boolean scriptCreatedNow = (info == null);
        if (info == null) {
            info = new ScriptInfo();
            info.scriptId = scriptId;
            info.createdAt = now;
            info.owner = (owner != null && owner.trim().length() > 0) ? owner.trim() : null;
        }
        if (alias != null) {
            info.alias = sanitizeAlias(alias);
        }

        // Version is optional: blank/null => auto-assign the next never-used sequential integer.
        // Explicit labels are numeric-only too; v1/latest-style labels are no longer accepted.
        String resolvedVersion;
        if (version == null || version.trim().length() == 0) {
            resolvedVersion = nextAutoVersion(info);
        } else {
            resolvedVersion = version.trim();
            validateVersion(resolvedVersion);
        }
        if (findVersion(info, resolvedVersion) != null) {
            throw new IllegalArgumentException("Script version already exists: " + scriptId + "@" + resolvedVersion);
        }

        File scriptDir = scriptDir(scriptId);
        File versionsDir = new File(scriptDir, "versions");
        if (!versionsDir.exists()) {
            versionsDir.mkdirs();
        }

        File scriptFile = new File(versionsDir, resolvedVersion + ".tee");
        writeFile(scriptFile, content);

        ScriptVersionInfo versionInfo = new ScriptVersionInfo();
        versionInfo.version = resolvedVersion;
        versionInfo.description = description != null ? description : "";
        versionInfo.sha256 = sha256(content);
        versionInfo.createdAt = now;
        versionInfo.active = false;
        versionInfo.inputSchema = inputSchema != null ? inputSchema.copy() : null;
        if (outputRules != null && !outputRules.isEmpty()) {
            versionInfo.outputRules = new ArrayList<OutputPublishRule>();
            for (OutputPublishRule rule : outputRules) {
                versionInfo.outputRules.add(rule.copy());
            }
        }
        info.versions.add(versionInfo);
        info.lastAllocatedVersion = Math.max(info.lastAllocatedVersion, Integer.parseInt(resolvedVersion));
        if (activate || (scriptCreatedNow && (info.activeVersion == null || info.activeVersion.length() == 0))) {
            info.activeVersion = resolvedVersion;
        }
        info.updatedAt = now;
        markActiveVersion(info);
        sortVersions(info);
        saveScript(info);
        return new RegisteredVersion(info.copy(), resolvedVersion);
    }

    /**
     * Create an empty script "shell" — no versions, no active version — so the operator can register the
     * script first and add its code afterward (via the detail-page editor / {@link #registerVersion}).
     * @param owner admin-UI username recorded as the script owner (null = unset, admin-only in the UI).
     * @throws IllegalArgumentException if the scriptId is invalid or a script with that id already exists.
     */
    public synchronized ScriptInfo createScript(String scriptId, String owner) {
        return createScript(scriptId, owner, null);
    }

    public synchronized ScriptInfo createScript(String scriptId, String owner, String alias) {
        validateName("scriptId", scriptId);
        if (loadScript(scriptId) != null) {
            throw new IllegalArgumentException("Script already exists: " + scriptId);
        }
        long now = System.currentTimeMillis();
        ScriptInfo info = new ScriptInfo();
        info.scriptId = scriptId;
        info.createdAt = now;
        info.updatedAt = now;
        info.owner = (owner != null && owner.trim().length() > 0) ? owner.trim() : null;
        info.alias = alias != null ? sanitizeAlias(alias) : null;
        saveScript(info);
        return info.copy();
    }

    public synchronized ScriptInfo updateVersionContent(String scriptId, String version, String content, List<OutputPublishRule> outputRules) {
        return updateVersionContent(scriptId, version, content, outputRules, null);
    }

    /** @param description tri-state like {@code outputRules}: null = keep, "" = clear, text = replace. */
    public synchronized ScriptInfo updateVersionContent(String scriptId, String version, String content,
                                                        List<OutputPublishRule> outputRules, String description) {
        return updateVersionContent(scriptId, version, content, outputRules, description, false, null);
    }

    /** Omitted definition keeps the existing one; a supplied null clears it. */
    public synchronized ScriptInfo updateVersionContent(String scriptId, String version, String content,
                                                        List<OutputPublishRule> outputRules, String description,
                                                        boolean inputSchemaPresent, ScriptInputSchema inputSchema) {
        if (content == null || content.trim().length() == 0) {
            throw new IllegalArgumentException("content is required");
        }
        validateScript(content);
        validateVersion(version);
        ScriptInfo info = requireScript(scriptId);
        ScriptVersionInfo vi = findVersion(info, version);
        if (vi == null) {
            throw new IllegalArgumentException("Unknown script version: " + scriptId + "@" + version);
        }
        if (description != null) {
            vi.description = description.trim();
        }
        File scriptFile = new File(new File(scriptDir(scriptId), "versions"), version + ".tee");
        writeFile(scriptFile, content);
        vi.sha256 = sha256(content);
        if (inputSchemaPresent) vi.inputSchema = inputSchema != null ? inputSchema.copy() : null;
        // Update outputRules: null means no change, empty list means clear
        if (outputRules != null) {
            if (outputRules.isEmpty()) {
                vi.outputRules = null;
            } else {
                vi.outputRules = new ArrayList<OutputPublishRule>();
                for (OutputPublishRule rule : outputRules) {
                    vi.outputRules.add(rule.copy());
                }
            }
        }
        info.updatedAt = System.currentTimeMillis();
        saveScript(info);
        return info.copy();
    }

    public synchronized ScriptInfo activateVersion(String scriptId, String version) {
        validateVersion(version);
        ScriptInfo info = requireScript(scriptId);
        if (findVersion(info, version) == null) {
            throw new IllegalArgumentException("Unknown script version: " + scriptId + "@" + version);
        }
        info.activeVersion = version;
        info.updatedAt = System.currentTimeMillis();
        markActiveVersion(info);
        sortVersions(info);
        saveScript(info);
        return info.copy();
    }

    /** Null for an unknown/deleted script or version; an implicit version always means active. */
    public synchronized ScriptInputs getVersionInputs(String scriptId, String version) {
        ScriptInfo info = loadScript(scriptId);
        if (info == null || info.deletedAt > 0) return null;
        String selected = version == null || version.isBlank() ? info.activeVersion : version.trim();
        if (selected == null) throw new IllegalStateException("No active version for script: " + scriptId);
        validateVersion(selected);
        ScriptVersionInfo vi = findVersion(info, selected);
        return vi == null ? null : new ScriptInputs(info, vi);
    }

    public synchronized ScriptInputs updateVersionInputs(String scriptId, String version, ScriptInputSchema schema) {
        validateVersion(version);
        ScriptInfo info = loadScript(scriptId);
        if (info == null || info.deletedAt > 0) return null;
        ScriptVersionInfo vi = findVersion(info, version);
        if (vi == null) return null;
        vi.inputSchema = schema != null ? schema.copy() : null;
        info.updatedAt = System.currentTimeMillis();
        saveScript(info);
        return new ScriptInputs(info, vi);
    }

    /**
     * Hard-delete one version: its metadata entry and its {@code .tee} file. The active version is
     * protected — a client run of {@code scriptId} with no explicit version must never lose its
     * target out from under it; set another version active (or delete the whole script) first.
     * Unlike script delete there is no soft-delete/restore window: version curation is an explicit,
     * confirmed operator action and the remaining versions are untouched.
     */
    public synchronized ScriptInfo deleteVersion(String scriptId, String version) {
        ScriptInfo info = requireScript(scriptId);
        validateVersion(version);
        ScriptVersionInfo versionInfo = findVersion(info, version);
        if (versionInfo == null) {
            throw new IllegalArgumentException("Unknown script version: " + scriptId + "@" + version);
        }
        if (version.equals(info.activeVersion)) {
            throw new IllegalArgumentException("Cannot delete the active version: " + scriptId + "@" + version
                    + " (set another version active first)");
        }
        info.versions.remove(versionInfo);
        File scriptFile = scriptVersionFile(scriptId, version);
        if (scriptFile.isFile() && !scriptFile.delete()) {
            // Metadata is authoritative; an orphaned file is harmless and a re-registered
            // same-name version overwrites it.
            TeeBoxLog.warn("ScriptRegistry", "Could not delete version file: " + scriptFile.getAbsolutePath());
        }
        info.updatedAt = System.currentTimeMillis();
        saveScript(info);
        return info.copy();
    }

    /**
     * Copy a script wholesale to a new id: every version's metadata and {@code .tee} content, the
     * active-version choice, and the execution settings (concurrency limit, immediate). This is the
     * supported "rename" path — duplicate, point callers at the new id, then delete the old script
     * once traffic has moved. The source keeps serving (and keeps its run history) untouched, so
     * none of the rename hazards apply (no directory move, no in-flight-run races, no broken
     * caller contract). Run history does not follow the copy.
     */
    public synchronized ScriptInfo duplicateScript(String sourceId, String newId, String owner) {
        ScriptInfo source = requireScript(sourceId);
        if (source.deletedAt > 0) {
            throw new IllegalArgumentException("Script is deleted: " + sourceId);
        }
        validateName("scriptId", newId);
        if (loadScript(newId) != null) {
            throw new IllegalArgumentException("Script already exists: " + newId);
        }
        // Version files first, script.json last: an interrupted copy leaves no meta file, so the
        // target id stays invisible to loadScript (and reusable) rather than half-registered.
        File versionsDir = new File(scriptDir(newId), "versions");
        if (!versionsDir.exists() && !versionsDir.mkdirs()) {
            throw new IllegalStateException("Failed to create versions directory: " + versionsDir.getAbsolutePath());
        }
        for (ScriptVersionInfo version : source.versions) {
            String content = readVersionContent(sourceId, version.version);
            if (content == null) {
                throw new IllegalArgumentException("Script content missing for " + sourceId + "@" + version.version);
            }
            writeFile(new File(versionsDir, version.version + ".tee"), content);
        }
        long now = System.currentTimeMillis();
        ScriptInfo copy = source.copy();
        copy.scriptId = newId;
        copy.createdAt = now;
        copy.updatedAt = now;
        copy.deletedAt = 0;
        copy.owner = (owner != null && owner.trim().length() > 0) ? owner.trim() : null;
        saveScript(copy);
        return copy.copy();
    }

    public synchronized ResolvedScript resolve(String scriptId, String version) {
        ScriptInfo info = requireScript(scriptId);
        if (info.deletedAt > 0) {
            throw new IllegalArgumentException("Script is deleted: " + scriptId);
        }
        String resolvedVersion = version != null && version.trim().length() > 0 ? version.trim() : info.activeVersion;
        if (resolvedVersion == null || resolvedVersion.length() == 0) {
            throw new IllegalArgumentException("No active version for script: " + scriptId);
        }
        validateVersion(resolvedVersion);
        ScriptVersionInfo versionInfo = findVersion(info, resolvedVersion);
        if (versionInfo == null) {
            throw new IllegalArgumentException("Unknown script version: " + scriptId + "@" + resolvedVersion);
        }
        File scriptFile = scriptVersionFile(scriptId, resolvedVersion);
        if (!scriptFile.isFile()) {
            throw new IllegalArgumentException("Script content missing for " + scriptId + "@" + resolvedVersion);
        }
        ResolvedScript resolved = new ResolvedScript();
        resolved.script = info;
        resolved.scriptId = scriptId;
        resolved.version = resolvedVersion;
        resolved.file = scriptFile;
        resolved.displayPath = scriptId + "@" + resolvedVersion;
        resolved.source = readVersionContent(scriptId, resolvedVersion);
        if (resolved.source == null) {
            throw new IllegalArgumentException("Script content missing for " + resolved.displayPath);
        }
        // Hash the exact source snapshot returned by this synchronized resolution, so the pinned
        // run metadata cannot race a concurrent Save-in-place between resolve and read.
        resolved.sha256 = sha256(resolved.source);
        return resolved;
    }

    /**
     * Resolve the source context for a Version Source debug attempt. A newly-created script shell
     * has no version file yet, but the debugger executes the posted editor snapshot and only needs
     * a stable in-registry File identity; the synthetic file is never written.
     */
    public synchronized ResolvedScript resolveEditorDebug(String scriptId, String version) {
        if (version != null && version.trim().length() > 0 && !"<draft>".equals(version.trim())) {
            return resolve(scriptId, version);
        }
        ScriptInfo info = requireScript(scriptId);
        if (info.deletedAt > 0) {
            throw new IllegalArgumentException("Script is deleted: " + scriptId);
        }
        ResolvedScript resolved = new ResolvedScript();
        resolved.script = info;
        resolved.scriptId = scriptId;
        // '<'/'>' are outside the valid persisted version alphabet, so this identity can never
        // shadow a real version and remains unambiguous across Restart.
        resolved.version = "<draft>";
        resolved.file = new File(scriptDir(scriptId), ".editor-draft.tee");
        resolved.displayPath = scriptId + "@<draft>";
        return resolved;
    }

    public synchronized ScriptInfo updateScriptSettings(String scriptId, int maxConcurrentRuns, boolean immediate) {
        return updateScriptSettings(scriptId, maxConcurrentRuns, immediate, null);
    }

    /** {@code alias}: null = keep, empty = clear, non-empty = replace. */
    public synchronized ScriptInfo updateScriptSettings(String scriptId, int maxConcurrentRuns,
                                                        boolean immediate, String alias) {
        return updateScriptSettings(scriptId, maxConcurrentRuns, immediate, alias, null);
    }

    public synchronized ScriptInfo updateScriptSettings(String scriptId, Integer maxConcurrentRuns,
                                                        Boolean immediate, String alias,
                                                        DuplicateRunPolicy duplicateRunPolicy) {
        ScriptInfo info = requireScript(scriptId);
        if (maxConcurrentRuns != null) info.maxConcurrentRuns = maxConcurrentRuns;
        if (immediate != null) info.immediate = immediate;
        if (duplicateRunPolicy != null) info.duplicateRunPolicy = duplicateRunPolicy;
        if (alias != null) {
            info.alias = sanitizeAlias(alias);
        }
        info.updatedAt = System.currentTimeMillis();
        saveScript(info);
        return info.copy();
    }

    /** Change the admin-UI owner recorded on a script. The caller validates roster membership. */
    public synchronized ScriptInfo updateScriptOwner(String scriptId, String owner) {
        if (owner == null || owner.trim().length() == 0) {
            throw new IllegalArgumentException("owner is required");
        }
        ScriptInfo info = requireScript(scriptId);
        String normalizedOwner = owner.trim();
        if (normalizedOwner.equals(info.owner)) {
            return info.copy();
        }
        info.owner = normalizedOwner;
        info.updatedAt = System.currentTimeMillis();
        saveScript(info);
        return info.copy();
    }

    /** Soft-delete: mark script as deleted. Actual removal is deferred to purgeExpiredScripts. */
    public synchronized boolean deleteScript(String scriptId) {
        validateName("scriptId", scriptId);
        ScriptInfo info = loadScript(scriptId);
        if (info == null) return false;
        if (info.deletedAt > 0) return true; // already soft-deleted
        info.deletedAt = System.currentTimeMillis();
        info.updatedAt = info.deletedAt;
        saveScript(info);
        return true;
    }

    /** Restore a soft-deleted script. */
    public synchronized boolean restoreScript(String scriptId) {
        validateName("scriptId", scriptId);
        ScriptInfo info = loadScript(scriptId);
        if (info == null || info.deletedAt == 0) return false;
        info.deletedAt = 0;
        info.updatedAt = System.currentTimeMillis();
        saveScript(info);
        return true;
    }

    /** Permanently delete scripts whose deletedAt exceeds the retention period. */
    public synchronized List<String> purgeExpiredScripts(long retentionMs) {
        List<String> purged = new ArrayList<String>();
        long cutoff = System.currentTimeMillis() - retentionMs;
        File[] dirs = registryDir.listFiles();
        if (dirs == null) return purged;
        for (File dir : dirs) {
            if (!dir.isDirectory()) continue;
            ScriptInfo info = loadScript(dir.getName());
            if (info != null && info.deletedAt > 0 && info.deletedAt <= cutoff) {
                deleteRecursive(dir);
                purged.add(info.scriptId);
            }
        }
        return purged;
    }

    /** Immediate hard-delete (admin force). Bypasses soft-delete. */
    public synchronized boolean hardDeleteScript(String scriptId) {
        validateName("scriptId", scriptId);
        File dir = scriptDir(scriptId);
        if (!dir.exists()) return false;
        deleteRecursive(dir);
        return true;
    }

    /** With everything in it, and nothing through a link (see {@link FileTrees}). */
    private void deleteRecursive(File file) {
        FileTrees.delete(file);
    }

    private ScriptInfo requireScript(String scriptId) {
        validateName("scriptId", scriptId);
        ScriptInfo info = loadScript(scriptId);
        if (info == null) {
            throw new IllegalArgumentException("Unknown scriptId: " + scriptId);
        }
        return info;
    }

    private void saveScript(ScriptInfo info) {
        try {
            File dir = scriptDir(info.scriptId);
            if (!dir.exists()) {
                dir.mkdirs();
            }
            // Atomic (temp+rename): an in-place write truncates first, so a crash/full disk
            // mid-write would destroy the previous good script.json.
            AtomicFiles.write(scriptMetaFile(info.scriptId), gson.toJson(info));
        } catch (IOException e) {
            throw new RuntimeException("Failed to save script metadata for " + info.scriptId + ": " + e.getMessage(), e);
        }
    }

    /**
     * Check content without saving anything: the parser's errors, else the first violation of the
     * language's load-time rules — a misplaced {@code onerror} or {@code onstop}, a {@code break}
     * outside a loop, a {@code return} value on a later line — which every runtime refuses before
     * the script's first statement, so such a script could never run. Returns error strings
     * (empty = valid), in the editor pre-check's form, so the two never disagree.
     */
    public List<String> validateContent(String content) {
        List<String> errors = new ArrayList<String>();
        if (content == null || content.trim().length() == 0) {
            errors.add("content is required");
            return errors;
        }
        com.flatide.propertee2.parser.ProperTeeParser.RootContext tree = ScriptParser.parse(content, errors);
        if (tree != null && errors.isEmpty()) {
            com.flatide.propertee2.value.TeeError refused = com.flatide.propertee2.interp.LoadChecks.firstViolation(tree);
            if (refused != null) {
                errors.add("Line " + refused.line() + ":" + refused.column() + " - " + refused.getMessage());
            }
        }
        return errors;
    }

    private void validateScript(String content) {
        List<String> errors = validateContent(content);
        if (!errors.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < errors.size(); i++) {
                if (i > 0) {
                    sb.append("\n");
                }
                sb.append(errors.get(i));
            }
            throw new IllegalArgumentException(sb.toString());
        }
    }

    private void validateName(String fieldName, String value) {
        if (value == null || value.trim().length() == 0) {
            throw new IllegalArgumentException(fieldName + " is required");
        }
        String trimmed = value.trim();
        if (!trimmed.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException(fieldName + " contains unsupported characters: " + value);
        }
    }

    private String sanitizeAlias(String alias) {
        String trimmed = alias != null ? alias.trim() : "";
        if (trimmed.length() > 128) {
            throw new IllegalArgumentException("alias must be at most 128 characters");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isISOControl(trimmed.charAt(i))) {
                throw new IllegalArgumentException("alias contains control characters");
            }
        }
        return trimmed.length() > 0 ? trimmed : null;
    }

    private void markActiveVersion(ScriptInfo info) {
        if (info == null) {
            return;
        }
        for (ScriptVersionInfo version : info.versions) {
            version.active = info.activeVersion != null && info.activeVersion.equals(version.version);
        }
    }

    /** Migrate persisted rules: fold the deprecated pre-1.18 firstOnly flag into maxCaptures. */
    private void normalizeOutputRules(ScriptInfo info) {
        for (ScriptVersionInfo version : info.versions) {
            if (version.outputRules == null) continue;
            for (OutputPublishRule rule : version.outputRules) {
                rule.normalize();
            }
        }
    }

    private void sortVersions(ScriptInfo info) {
        Collections.sort(info.versions, new Comparator<ScriptVersionInfo>() {
            @Override
            public int compare(ScriptVersionInfo a, ScriptVersionInfo b) {
                if (a.createdAt == b.createdAt) {
                    return a.version.compareTo(b.version);
                }
                return a.createdAt < b.createdAt ? 1 : -1;
            }
        });
    }

    /**
     * Next sequential integer version identifier ("1", "2", ...). The persisted high-water mark
     * prevents a hard-deleted number from being reused. Existing numeric metadata is folded in on
     * read/upgrade so the first post-upgrade allocation continues safely.
     */
    private String nextAutoVersion(ScriptInfo info) {
        int max = info != null ? info.lastAllocatedVersion : 0;
        if (info != null) {
            for (ScriptVersionInfo v : info.versions) {
                if (v.version != null && v.version.matches("[1-9][0-9]*")) {
                    try {
                        int n = Integer.parseInt(v.version);
                        if (n > max) max = n;
                    } catch (NumberFormatException ignored) {
                        // A manually migrated value outside the language's integer range cannot
                        // participate in automatic allocation.
                    }
                }
            }
        }
        if (max == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("No numeric script versions remain available");
        }
        int candidate = max + 1;
        while (findVersion(info, String.valueOf(candidate)) != null) {
            candidate++;
        }
        return String.valueOf(candidate);
    }

    private void validateVersion(String version) {
        if (version == null || !version.matches("[1-9][0-9]*")) {
            throw new IllegalArgumentException("version must be a canonical positive integer");
        }
        try {
            Integer.parseInt(version);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("version is out of range: " + version);
        }
    }

    private ScriptVersionInfo findVersion(ScriptInfo info, String version) {
        if (info == null || version == null) {
            return null;
        }
        for (ScriptVersionInfo item : info.versions) {
            if (version.equals(item.version)) {
                return item;
            }
        }
        return null;
    }

    private File scriptDir(String scriptId) {
        return new File(registryDir, scriptId);
    }

    private File scriptMetaFile(String scriptId) {
        return new File(scriptDir(scriptId), "script.json");
    }

    public synchronized String readVersionContent(String scriptId, String version) {
        File file = scriptVersionFile(scriptId, version);
        if (!file.isFile()) {
            return null;
        }
        InputStream input = null;
        try {
            input = new FileInputStream(file);
            return readAll(input);
        } catch (IOException e) {
            return null;
        } finally {
            closeQuietly(input);
        }
    }

    private File scriptVersionFile(String scriptId, String version) {
        return new File(new File(scriptDir(scriptId), "versions"), version + ".tee");
    }

    private void writeFile(File file, String content) {
        // Atomic: the in-place Save overwrites a version's .tee in place — truncation on a
        // crash/full disk would lose the existing source.
        try {
            AtomicFiles.write(file, content);
        } catch (IOException e) {
            throw new RuntimeException("Failed to write file: " + file.getAbsolutePath(), e);
        }
    }

    // Decoded once, from all the bytes: decoding each 4 KB chunk on its own broke every
    // multi-byte character (Korean, for one) that straddled a chunk boundary into U+FFFD — in
    // the source a run executes, and in metadata that the next save then wrote back.
    private String readAll(InputStream input) throws IOException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int len;
        while ((len = input.read(buffer)) != -1) {
            bytes.write(buffer, 0, len);
        }
        return bytes.toString("UTF-8");
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < bytes.length; i++) {
                sb.append(String.format(Locale.ENGLISH, "%02x", Integer.valueOf(bytes[i] & 0xff)));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 not available", e);
        } catch (IOException e) {
            throw new RuntimeException("Failed to hash script", e);
        }
    }

    private void closeQuietly(InputStream input) {
        if (input != null) {
            try {
                input.close();
            } catch (IOException ignore) {
            }
        }
    }

    private void closeQuietly(Writer writer) {
        if (writer != null) {
            try {
                writer.close();
            } catch (IOException ignore) {
            }
        }
    }

    public static class ResolvedScript {
        ScriptInfo script;
        public String scriptId;
        public String version;
        public String displayPath;
        public String sha256;
        public String source;
        public File file;
    }
}
