# TeeBox Operations Guide

## 1. Deployment

### Build

```bash
cd propertee-teebox && ./gradlew teeBoxZip
# → build/distributions/propertee-teebox-dist.zip
```

`./gradlew check` runs the JUnit suite and the admin UI script tests (`jsTest`, Node 18+). When
`node` is not on PATH, `jsTest` is skipped with a warning.

### Install

```bash
unzip propertee-teebox-dist.zip -d /opt/teebox
```

The default GitHub distribution zip does not include a Java runtime. On the deployment server, download a Linux x86_64 Java 25 runtime archive separately and extract it under `/opt/teebox/runtime/` so that `runtime/bin/java` exists.

Directory layout:
```
/opt/teebox/
  bin/run-teebox.sh     # launcher script
  conf/teebox.properties # configuration file
  lib/propertee-teebox.jar
  runtime/bin/java      # separately installed Java 25 runtime
```

### Configuration

`conf/teebox.properties`:
```properties
propertee.teebox.bind=127.0.0.1
propertee.teebox.port=18080
propertee.teebox.dataDir=/var/lib/teebox
propertee.teebox.maxRuns=64
```

| Property | Default | Description |
|----------|---------|-------------|
| `bind` | `127.0.0.1` | Bind address |
| `port` | `18080` | Listening port |
| `dataDir` | (required) | Data directory (runs, tasks, script-registry, users) |
| `maxRuns` | `64` | Maximum number of concurrent runs |
| `shellHosts` | empty | Comma-separated host names accepted by `SHELL_HOST` |
| `shellWorkerToken.<host>` | none | Distinct, nonempty Bearer token required for each listed worker host |
| `shellWorkerTimeoutMs` | `30s` | Inactivity timeout for the target host while queued and for the individual task after claim |
| `apiToken` | none | Fallback Bearer token for the client, publisher and admin APIs |
| `clientApiToken` | none | Token specific to `/api/client` |
| `publisherApiToken` | none | Token specific to `/api/publisher` |
| `adminApiToken` | none | Token specific to `/api/admin` |
| `adminUser` | none | Bootstrap admin-UI login: seeds the user roster with this admin when the roster is empty. See "Admin UI login" below. |
| `adminPassword` | none | Optional initial password for `adminUser` (otherwise it is set on that admin's first login). |
| `streamRoots` | `dataDir` | Allowed roots for `STREAM_FILE` results (a `File.pathSeparator`-separated list of directories; `:` on Linux/macOS, `;` on Windows). A streamable file path must canonicalize within one of these. See §3. |
| `webhookEnabled` | `false` | Enable run-terminal webhook delivery (opt-in). When off, a run submitted with a `callback` is rejected with HTTP 400. See §3. |
| `webhookUrlAllowlist` | none | **Comma-separated** `host[:port]` allowlist for callback URLs (required when enabled — an unset allowlist rejects every callback). A `host` entry matches any port; `host:port` must match exactly. |
| `webhookTimeoutMs` | `10000` | Per-POST connect/read timeout (ms) for webhook delivery. |

**Duration / retention settings** can be set in `teebox.properties` or with JVM `-D` options
(e.g. `JAVA_OPTS="-Dpropertee.teebox.runRetentionMs=48h"`). Nonblank `-D` values take precedence
over the file, then defaults apply. **Restart to apply changes**; effective values are logged
at startup. Older releases through 1.35.0 ignored these settings in the file.

| Property | Default | Description |
|-----------------|---------|-------------|
| `propertee.teebox.runRetentionMs` | `24h` | Age since run completion before archival |
| `propertee.teebox.runArchiveRetentionMs` | `7d` | Total age since run completion before purge (not additional time after archival) |
| `propertee.teebox.maintenanceIntervalMs` | `1m` | Background maintenance interval |
| `propertee.teebox.scriptRetentionMs` | `7d` | Soft-deleted script retention before purge |
| `propertee.task.retentionMs` | `24h` | Age since task completion before archival |
| `propertee.task.archiveRetentionMs` | `7d` | Total age since task completion before purge |

Duration format: a bare number = ms, or suffixes `ms`, `s`, `m`, `h`, `d` (e.g. `500ms`, `30s`, `1m`, `24h`, `7d`).
Negative retention disables the corresponding archive/purge action; `0` makes it eligible on
the next sweep. `maintenanceIntervalMs` must be positive. Invalid or overflowing durations
reject startup with the setting name, before any archival can discard data.

Purge applies **only to archived runs/tasks**: for example, `runRetentionMs=-1` with
`runArchiveRetentionMs=30d` keeps unarchived runs indefinitely, not just 30 days. Existing
archives can still be purged; the same rule applies to the task settings. Plan disk capacity
accordingly. With webhooks enabled, disabling either run archival or run purge also keeps
delivery tombstones indefinitely to prevent startup reconciliation from sending them again.
Otherwise, tombstone retention is `max(runRetentionMs, runArchiveRetentionMs)` plus
`max(24h, 2 × maintenanceIntervalMs)`, with both multiplication and addition saturated at
`Long.MAX_VALUE`. The margin covers the normal scheduling delay of separate archive and purge
sweeps, not unbounded maintenance failures or scheduler delays; receivers must remain idempotent.

`propertee.teebox.logDir` (default `logs`) remains **JVM system-property only**; see §7.

Environment variables:
- `PROPERTEE_TEEBOX_CONFIG` — Path to the configuration file (default: `conf/teebox.properties`)
- `JAVA_HOME` — Java installation path
- `JAVA_OPTS` — JVM options (`-Xmx`, `-D`, etc.). System properties take precedence over the configuration file.

Two JVM settings TeeBox depends on:

- **Headless drawing** (1.44.0+). `THUMBNAIL` draws without a screen: TeeBox sets
  `java.awt.headless=true` itself unless `JAVA_OPTS` gives the property. Older versions left the
  decision to the JDK, which takes it from the `DISPLAY` variable of the shell that started the
  server — started with a `DISPLAY` that cannot be reached (a terminal with X forwarding), every
  `THUMBNAIL` fails with `Could not initialize class java.awt.GraphicsEnvironment$LocalGE` until a
  restart. On such a version start the server without `DISPLAY`, or with
  `JAVA_OPTS="-Djava.awt.headless=true"`.
- **Thread stack size.** Leave `-Xss` at the JVM default (1 MB on Linux x64) or larger. A script
  may nest function calls 64 deep (engine 0.47.0, TeeBox 1.44.0+); with a smaller stack, a call
  written deep inside blocks can overflow the Java stack before that limit, and the run fails
  with `Unknown error` instead of the limit's message.

### Admin UI login (multi-user)

The `/admin` HTML UI has its own cookie/session login, **independent of the API Bearer tokens**:

- **No roster ⇒ fully open.** With no user roster (and no `adminUser` to seed one), the admin UI
  requires no login — the closed-network default. The client, publisher and admin APIs also allow
  unauthenticated access when their effective tokens are empty. Review this posture before exposing TeeBox beyond a trusted network.
- **Roster** — `dataDir/users/users.json`, a JSON array of `{"username": ..., "role":
  "admin"|"monitor"|"user"}`. Manage it from the admin UI (see below) or edit the file by hand; it is read
  fresh on every login, so hand-edits apply without a restart. Setting `adminUser` (and optionally
  `adminPassword`) seeds the roster with one admin at startup when it is missing/empty.
- **Session expiry** — sign in again after **8 hours** without activity reaching the server.
  Navigating or saving renews both the server session and the browser cookie. During long edits,
  the page reports activity such as typing, clicking or using the mouse wheel at most once per
  minute, even without a save. Auto-refresh and debugger polling alone do not extend the session.
- **Passwords** — stored as PBKDF2 hashes in the TeeBox-managed `dataDir/users/credentials.json`
  (plaintext never stored). The admin chooses per user: set an **initial/temporary password** when
  adding or resetting (recorded immediately — nobody else can claim the account), or leave it blank
  so the user sets their own on **first login** (note: until that first login, anyone who knows the
  username can claim the account — prefer initial passwords outside fully trusted networks). Every
  logged-in user can change their own password via the top-right **Password** button
  (`/admin/password`); their other sessions are logged out on change. A **corrupt
  `credentials.json` disables all UI logins** (fail-closed) until the operator repairs or removes
  the file — removal is a conscious full reset to first-login provisioning.
- **User management UI** — a logged-in **admin** gets a **Users** menu (`/admin/users`): add users
  (role `user`, `monitor`, or `admin`, optional initial password), change roles, reset passwords (optional temp
  password), and delete users. Role changes, resets and deletions **end the target's live sessions
  immediately** (they log in again). The **last remaining admin cannot be deleted or demoted**. The
  menu and routes exist only in roster mode — open mode has no users to manage.
- **What login gates** — the **entire `/admin` UI**, GET pages included (only the login page stays
  reachable), so script source and run/task output never leak to unauthenticated clients. Regular
  (`user` role) accounts may only modify/run scripts they own (registered themselves), may
  **kill/cancel and debug only runs they submitted from the TeeBox UI themselves**, and may debug
  their own Version Source (including its unsaved editor buffer). API-submitted runs (origin `api`)
  remain admin-only in the UI, even on the user's own script. `monitor` is read-only: it may view
  scripts and ordinary Runs/Tasks across owners, but cannot execute/mutate them and cannot see the
  Debug menu, debug sessions, or debug-origin Runs/Tasks. `admin` accounts may act on everything;
  from a script detail page, an admin may transfer that script to another registered user; the old
  owner's access to that script is revoked and the new owner's permissions apply immediately.
  Assigning a script to a `monitor` does not override the monitor role's read-only restriction. Server shutdown, user
  management, and ownership transfer are admin-only. The `/api/*` namespaces are unaffected
  (token-gated, no ownership checks).

### Running

```bash
./bin/run-teebox.sh
```

A start that fails ends the process with **exit code 1** and gives the reason as one
`Start failed: …` line in `teebox.log` and on stderr (1.45.0+; before, the reason went to stderr
only, and in some cases a process stayed behind that listened nowhere and kept doing its
background work). A service manager can take that exit code as the failure. Typical refusals:

- The port is taken (`BindException`) — checked before the data directory is touched, so nothing
  has changed. For two servers started on the same port at the same moment, see §6 "Known
  limitations".
- A sub-directory of dataDir that the server's user cannot list or search — see §6 "dataDir
  Structure".
- A legacy `index.json` that cannot be deleted — see §6 "dataDir Structure".

### Dependencies

- Linux x86_64 Java 25 runtime (`runtime/bin/java`) or system Java 25+
- `setsid` (util-linux) — Required for task process group isolation. Included by default on Linux.
- For development, the sibling `../propertee2-java` repo is required (composite build; the ProperTee v2 runtime).

---

## 2. API Structure

The HTTP API has four namespaces. Worker requests use a dedicated Bearer token for each host.

| Namespace | Path | Purpose |
|-----------|------|---------|
| Client | `/api/client` | Run submission and result retrieval |
| Publisher | `/api/publisher` | Script registration and version management |
| Admin | `/api/admin` | System inspection, run/task detail, kill operations |
| Worker | `/api/worker/{host}` | Claim shell tasks, report progress and results, receive cancellation |

Admin HTML UI: `/admin`

Full API specification: `swagger.yaml` (OpenAPI 3.0)

---

## 3. Script Execution Flow

```
Register script via Publisher API → Submit run via Client API → TeeBox executes → Retrieve results
```

1. **Register script**: `POST /api/publisher/scripts` (body: `scriptId`, `content`, optional `version` — blank ⇒ auto-increment `"1"`, `"2"`, … — and `activate`). Versions are canonical positive integers only; labels such as `v1`, `latest`, `0`, and `01` are rejected. Add a version to an existing script with `POST /api/publisher/scripts/{scriptId}/versions`. The allocator persists a high-water mark, so deleting a version never reuses its number.
2. **Activate version**: `POST /api/publisher/scripts/{scriptId}/activate` (body: `{"version": "..."}`). A version added to an existing script never auto-activates — activation is an explicit step (staging/rollback); version-less runs execute the **active** version, not the newest.
3. **Submit run**: `POST /api/client/scripts/{scriptId}/runs` (returns 202 + `runId`; async)
4. **Poll results**: `GET /api/client/runs/{runId}` (summary), `.../status`, `.../result`

Recommended operational patterns:
- A job-submit script should exit as soon as it obtains the job id.
- Job status polling should be split into a separate short script and invoked periodically by an external scheduler or cron.
- Avoid patterns that launch a background job inside a single ProperTee run and then perform a long `wait` or maintain a polling loop within the same run.

### ProperTee imports in TeeBox

`import util.file as file` resolves `util.file` as the TeeBox `scriptId` and pins its active
numeric version before the entry script starts. `import util.file.2 as file` pins exact version
`"2"`. Imported scripts expose root-level functions only: their top-level statements do not run,
and their globals are private. An imported script can import others (spec v0.47.0). A run has one
instance of each script version, shared by every script that imports it, and scripts that import each
other in a circle are refused before the run's first statement. Each run status, summary, and result
response records the exact `scriptId`, `version`, and source `sha256` of every script the run
imported, directly or through another, once each under `imports[]`, so the dependency snapshot remains
auditable after an active version changes.

Existing nonnumeric versions are not migrated automatically. Migrate their directory/file and
`script.json` references to canonical positive integers before upgrading; new registration,
activation, editing, deletion, and execution paths reject labels such as `v1`.

For each affected script, use this offline migration procedure:

1. Stop TeeBox and back up `<data-dir>/script-registry`.
2. Assign every old version label a distinct canonical positive integer within the 32-bit signed
   integer range. Rename
   `<data-dir>/script-registry/<scriptId>/versions/<old-label>.tee` to `<number>.tee`.
3. In the script's `script.json`, replace every `versions[].version` value and `activeVersion` with
   the corresponding number. Do not change the source hash when only the file/version identifier was
   renamed.
4. Set `lastAllocatedVersion` to at least the largest number assigned, so future automatic saves
   cannot reuse a migrated or previously deleted number.
5. Start TeeBox and verify the active source and version list before accepting new runs. Keep the
   backup until representative scripts, including imports, have completed successfully.

Historical run records may retain their original version labels; they are audit records and are not
used to resolve a new execution.

### Run Submitter Identity (`X-TeeBox-User`)

A run submit may carry an optional **`X-TeeBox-User`** request header identifying who submitted it
(the `TeeBoxClient` run methods take it as a trailing `userId` argument; `null` = anonymous, no header
sent). TeeBox sanitizes the value (control characters stripped, trimmed, capped at 128 chars) and
records it on the run as `submittedBy`. Runs submitted from the admin UI record the logged-in
operator's username in the same field.

Where it appears:
- Admin **Runs list** — a dedicated **By** column (dash for anonymous runs).
- Admin **run detail page** — the **Submitted By** field.
- Run JSON — `submittedBy` in run status/summary/result responses.

TeeBox also records the **caller IP** at submit time (`submittedFrom`; first `X-Forwarded-For` hop
when present, else the socket peer — same resolution as the access log). It is shown on the run
detail page (**From (IP)**) and in the admin run-detail JSON; it is **not** echoed in the
client-facing run responses.

This is **display/audit metadata only** — it is caller-supplied and not authenticated. Do not use it
for authorization; API access is still governed by the Bearer tokens.

Each run also records its **origin** — `ui` (TeeBox admin UI submit) or `api` (client API
submit) — shown as a tag next to the submitter in the admin Runs list, as an Origin field on the
run detail page, and as `origin` in the run status/summary/result JSON. It drives the regular-user
kill/cancel permission above.

### Runs List Filters (admin UI)

The `/admin/runs` list filters server-side:
- **Include instant** checkbox — **unchecked by default, so runs of `immediate=true` scripts
  ("instant runs") are hidden** (they tend to be high-frequency and would otherwise drown the list).
  Check it to include them; instant rows carry an `instant` tag.
- **Search box** — case-insensitive substring match on the script name or run ID.
- **Status** select and pagination combine freely with both.

`GET /api/admin/runs` accepts the same filters: `instant=exclude|only` (absent = all) and
`q=<substring>`, alongside `status`/`offset`/`limit`.

### Scripts List Search (admin UI)

The search box on `/admin/scripts` narrows the list to scripts whose Script ID or Alias contains
the text, ignoring case. It applies to the registered scripts and to the deleted ones awaiting
removal, and the headings' counts read `(shown of all)`. When no script matches, the list says
"No matching scripts"; when no deleted script matches, that card is left out. The browser filters
the rows already on the page, so a search sends no request. The text is kept in the address as
`?q=`, so a reload or Back from a script's page shows the same list, and a link such as
`/admin/scripts?q=calc` opens it filtered.

### Saving Script Source (admin UI)

On a script's page, **Save** (which overwrites the version open in the editor) and the Inputs
card's **Save inputs** save without reloading the page. The editor keeps its text, caret, undo
history and scroll position, and "Saved version N." shows for a moment at the bottom right. The
version's Description and SHA-256 in the Versions table and the Updated time change with it. A
refused save (a syntax error, no permission, a session that ended) says why in a red notice and
leaves the editor as it is; after a session ended, sign in again in another tab and save again.
**Save as new version** and **Debug** lead to another version or page, so they still navigate. The
saved content is the same bytes a plain form submit sends (CRLF line breaks), so its SHA-256 is the
same too.

### Script Editor Keys (admin UI)

The script editor (on a script's page and on a debug page) takes these keys the same way on every
platform:

- **Home** goes to the line's first non-blank character, and to the line start when pressed again;
  **End** goes to the line end. With Ctrl (or Cmd) they go to the start / end of the whole source,
  and Shift extends the selection. They also work while the editor is read-only. (On macOS these keys
  used to scroll the editor without moving the caret.)
- **Delete** deletes the character after the caret, or the selection.
- **Insert** switches overwrite mode on and off. In overwrite mode an **OVR** badge shows at the top
  right and the caret turns yellow; a typed character replaces the character after the caret,
  except at a line end or over a selection. Text typed through an input method (Korean and other
  IMEs) is still inserted. On macOS a PC keyboard's Insert key works too (macOS reports it as the
  Help key); Apple keyboards have no Insert key.
- **Tab** indents and **Shift+Tab** outdents. With several lines selected they work on each of
  those lines (an empty line stays empty) and the lines stay selected, so the key can be pressed
  again; otherwise Tab types four spaces and Shift+Tab outdents the caret's line. Shift+Tab takes
  off up to four spaces, or one tab.
- **Ctrl+/** (or **Cmd+/**) comments the selected lines, or the caret's line, with `//`. When every
  non-blank line is already a `//` comment it uncomments them instead; otherwise each non-blank line
  gets `// ` at the shallowest indent among them.
- **Shift+Alt+F** (**Shift+Option+F** on a Mac) beautifies: it re-indents the selected lines, or the
  whole source when nothing is selected, four spaces per block level, and drops blanks at the end of
  lines. A block opens at `then` / `do` and closes at `end`; `else`, `elseif` and `monitor` sit at
  their block's level; a line inside brackets that span lines goes one level in. It changes nothing
  within a line (the spacing between words stays as written), and it leaves alone a line that
  continues a string or a `/* */` comment from the line before. Selected lines are indented for
  their place in the whole source. On a source of a couple of thousand lines it takes a second or
  two, because the browser records the change for undo line by line.
- **Undo** is Ctrl+Z (or Cmd+Z); **redo** is Ctrl+Y, Ctrl+Shift+Z or Cmd+Shift+Z. The editor's own
  edits — Tab / Shift+Tab, the indent after Enter, Ctrl+/ comment toggle, beautify, overwrite,
  Delete and **Insert …()** from the function reference — are each one undo step, like typing, also
  when they change many lines. The history is
  the browser's: it survives an in-place **Save** but not a reload, and it is shared by the whole
  page, so once the editor's edits are all undone, a further undo goes on to undo typing in other
  fields of the page (such as Description) and moves the cursor there.

### Debug Page Layout (admin UI)

On a debug page, drag the bar between **Output** and **Debug State** to share the width between
them (or focus the bar with Tab and press the left/right arrow keys); a double-click puts back the
default 2 : 1. Output keeps at least 240px and Debug State at least 280px. The browser remembers
the split, so it stays after a reload or a **Restart** (which opens a new debug page); it is kept
per browser, not per user. In a window narrower than 850px the two panes stack and the bar is
hidden. In Locals, Globals and Function Returns a name stays on one line and its value wraps
instead; a very long name makes the pane scroll sideways, or widen Debug State with the bar.

### Script Input Definitions

The script detail page's **Inputs** card describes the selected version's Props.
**Add parameter** adds a named field with a type, required flag, description and
**Default (JSON)**. Leave the default field blank to omit/remove that default; enter `""` for an
empty string, `"hello"` for text, or JSON such as `0`, `false`, `null`, `[1,2]` or
`{"enabled":true}`. Use **JSON Schema (advanced)** for choices, nested schema definitions and
high-precision numbers that the field editor cannot preserve exactly; such values are not rounded
into saved defaults. Invalid JSON is reported when you leave the field or save, and blocks saving
until it is fixed or cleared. A default whose JSON type differs from the selected type (for
example `123` for a string input) gets a hint but is still saved. Removing the last parameter
removes the definition unless JSON Schema gives it other keywords; clearing the JSON Schema text
also removes it. **Save inputs** changes only metadata. Source **Save** and
**Save as new version** also save the current definition, and script duplication copies every
version's definition. Admins and the script owner may edit; monitors and other users may read.

Definitions are optional and version-specific, stored in the existing `script.json` (no new
index or background I/O). Client-token callers use `GET /api/client/scripts` to discover scripts
and `GET /api/client/scripts/{scriptId}/inputs?version=1` to read a definition. Omitting `version`
selects the active version, not the latest. Publisher-token callers can GET/PUT/DELETE
`/api/publisher/scripts/{scriptId}/versions/{version}/inputs` or include `inputSchema` at registration.

This is descriptive metadata only: execution does **not** enforce required fields/types or inject
defaults, including in Debug; Run/Debug Props are not automatically filled. A blank **JSON Schema**
editor removes the definition; `{}` is a defined, unrestricted schema. Keep secrets out of
definitions/defaults/examples: client-token callers can read them. See the
[client guide](TEEBOX-CLIENT-GUIDE.md#66-input-definitions) for details.

### Per-Script Concurrency Control

> **Note:** There are two separate concurrency limits:
> - **Global limit** (`propertee.teebox.maxRuns` in server config): Total concurrent runs across all scripts. Managed by the global thread pool.
> - **Per-script limit** (`maxConcurrentRuns` in script settings): Max concurrent runs for a specific script. Applies independently of the global limit.
>
> Immediate scripts bypass the global thread pool queue entirely (they use a separate unlimited thread pool), but still respect their own per-script limit.

Each script can have its own concurrency settings:

- **maxConcurrentRuns**: Maximum number of simultaneous runs for this script (0 = unlimited, uses global limit)
- **immediate**: When true, runs bypass the global queue and execute on a separate thread pool. The per-script concurrency limit (`maxConcurrentRuns`) still applies.
- **duplicateRunPolicy** applies when a client supplies `X-TeeBox-Previous-Run-Id` and that run is unfinished. The default `reject` returns HTTP 409. With `cancel`, TeeBox requests cancellation of that run and starts the new run after the earlier one ends. If the supplied id is unknown or has been purged, either policy accepts the request as an independent run. Omitting the field on a settings update preserves the saved policy.

Immediate scripts bypass the global thread pool queue but still respect the per-script concurrency limit. The `immediate` flag only controls which executor is used, not whether concurrency limits are enforced.

| Configuration | Executor | Concurrency limit |
|---------------|----------|-------------------|
| `immediate=true, maxConcurrentRuns=0` | Immediate executor | Unlimited |
| `immediate=true, maxConcurrentRuns=3` | Immediate executor | PENDING if 3 already running |
| `immediate=false, maxConcurrentRuns=3` | Global executor | PENDING if 3 already running |
| `immediate=false, maxConcurrentRuns=0` | Global executor | Unlimited (global pool limit) |

Configure via Admin UI (Script detail → Execution Settings) or REST API:

```bash
# Set max 3 concurrent runs
curl -X PUT http://host:18080/api/publisher/scripts/my-script/settings \
  -H 'Content-Type: application/json' \
  -d '{"maxConcurrentRuns": 3, "immediate": false, "duplicateRunPolicy": "reject"}'
```

To change only the duplicate policy, send `{"duplicateRunPolicy":"cancel"}` to the same endpoint. The script keeps its concurrency limit and immediate setting.

When the per-script limit is reached, new runs enter PENDING status until a slot opens. Runs are dequeued automatically when a previous run completes.

### Task Output Capture

TeeBox can watch task stdout/stderr for regex patterns and publish matched values to the run metadata. This is configured per script version via output rules.

**Registering a script with output rules:**

```bash
curl -X POST http://host:18080/api/publisher/scripts \
  -H 'Content-Type: application/json' \
  -d '{
    "scriptId": "deploy",
    "version": "1",
    "content": "result = SHELL(\"./deploy.sh\")",
    "activate": true,
    "outputRules": [{
      "stream": "stdout",
      "pattern": "Job <(\\d+)> is submitted",
      "captureGroup": 1,
      "publishKey": "jobId",
      "maxCaptures": 1
    }]
  }'
```

**Retrieving captured values:**

```bash
curl http://host:18080/api/client/runs/{runId}
# Response includes: "published": {"jobId": "12345", "jobId.detectedAt": 1712345678000}
```

Rules can also be configured via the Admin UI on the script detail page.

**How it works:**
- By default, only the first task created by the run is watched (prevents false matches from auxiliary tasks). A rule's `taskIndex` selects a task by `SHELL()` execution order within the run: `0` (default) = the first task, `1` = the second, etc. — no script changes needed (order is deterministic only for sequential SHELL calls; parallel `multi`/`thread` SHELLs are created in scheduling order)
- The watcher incrementally reads the task's stdout.log file
- Matching happens per-line with configurable capture group
- `maxCaptures` (1.18.0+) is the single capture knob: `1` (default) = the first match only, `0` = unlimited (every match until the task terminates), `N` = up to N. Every key publishes `key` (latest value), `key.values` (capture list), `key.count`, and `key.detectedAt` (last capture time). The pre-1.18 `firstOnly` boolean is still accepted as a deprecated alias (`true` → 1; `false` with no maxCaptures → 0)
- Captured values are persisted immediately and visible in both API and Admin UI

### Large Result Streaming (STREAM_FILE)

Returning a large file (e.g. a 6 MB JSON) by reading it into the engine — `READ_LINES` + `JOIN` + `JSON_PARSE` + `return` — copies the whole payload into the script-engine heap several times (and again into the buffered JSON response), causing memory pressure and slowness. Instead, a script can return a small **stream descriptor** that references a file, and TeeBox streams that file directly to the response (no parsing, no full-payload buffering, O(1) heap).

**In the script** — return `STREAM_FILE(path[, contentType])` instead of materializing the file:

```
return STREAM_FILE("/var/lib/teebox/exports/report.json", "application/json")
```

**Fetching the result:**

```bash
RUN_ID=...   # from submit + poll to terminal

# The normal /result returns a REDACTED descriptor (no server path)
curl http://host:18080/api/client/runs/$RUN_ID/result
# → { ..., "stream": true, "resultData": {"stream": true, "contentType": "application/json", "size": 7568901} }

# /result-stream streams the raw file bytes (Content-Type from the descriptor, Content-Length = size)
curl -s -o report.json http://host:18080/api/client/runs/$RUN_ID/result-stream
#   - returns HTTP 409 if the run's result is not a stream, or the file is gone
```

The embeddable client offers `streamRunResult(runId, OutputStream)` and the one-call `runAndStream(...)` convenience.

**Security — allowed roots (required to understand):**
- A streamable path must canonicalize within one of the configured `propertee.teebox.streamRoots` (default: `dataDir`). A path outside fails the script with a clear error. This is validated at `STREAM_FILE` time and again before streaming (TOCTOU-safe).
- `STREAM_FILE` exposes a file's bytes to API clients, so set `streamRoots` to the **minimum** directories needed — it is the only boundary preventing arbitrary file disclosure.

```properties
# allow streaming only from an exports directory (plus a shared mount)
propertee.teebox.streamRoots=/var/lib/teebox/exports:/mnt/shared
```

**Lifecycle (reference-only):** the descriptor only references the path — TeeBox does not copy or own the file. The file must outlive the result fetch. The descriptor itself survives archival like any run result (1.15.1+; older versions dropped it when the run archived after 24h), so a stream result stays fetchable until the run is purged — as long as the referenced file still exists.

### Run-Terminal Webhooks (callback)

Instead of polling, a client can ask TeeBox to **POST a notification when the run finishes**. TeeBox owns the retry: the run ends immediately (its slot is freed), and delivery is retried durably from a disk outbox until it succeeds or gives up — so a briefly-down receiver still gets the callback after it recovers. Opt-in via `webhookEnabled=true` + a `webhookUrlAllowlist`.

Submit with a `callback` (rejected with HTTP 400 if webhooks are disabled or the URL host is not on the allowlist):

```bash
curl -X POST http://host:18080/api/client/scripts/nightly_export/runs \
  -H 'Content-Type: application/json' \
  -d '{ "props": {}, "callback": { "url": "https://app.internal/teebox/callback" } }'
# -> 202 Accepted (the run is queued; the callback fires on terminal)
```

When the run reaches a terminal state TeeBox POSTs a JSON **SUMMARY** to that URL:

```json
{ "event": "run.terminal", "runId": "...", "scriptId": "nightly_export", "version": "3",
  "status": "COMPLETED", "endedAt": 1750900000000,
  "errorMessage": null, "resultSummary": "...", "published": { } }
```
with headers `X-TeeBox-Event: run.terminal` and `X-TeeBox-Delivery: <runId>`.

**Delivery semantics:**
- **At-least-once** — the receiver must be **idempotent**, keyed on `X-TeeBox-Delivery` (the runId). A lost 2xx ack causes a re-POST.
- **Retry** — non-2xx / transport failures retry with exponential backoff (base 5s, cap 10m) up to 12 attempts; then the delivery is marked **DEAD** (no more attempts).
- **Restart-safe** — the outbox lives in `${dataDir}/webhooks/`; pending deliveries resume after a TeeBox restart, and a reconcile re-enqueues any recently-terminal run (incl. `SERVER_RESTARTED`) whose callback was never delivered.
- **`status`** is the run's terminal state (`COMPLETED` / `FAILED` / `SERVER_RESTARTED`) — branch on it in the receiver.

**Security (allowlist is the boundary):**
- TeeBox POSTs to arbitrary URLs, so the callback host **must** be on `webhookUrlAllowlist` (comma-separated `host[:port]`). The URL scheme must be `http`/`https`. The host is validated at submit time **and** re-validated before each delivery — if the allowlist changes, an in-flight delivery to a now-disallowed host is killed (DEAD).

```properties
propertee.teebox.webhookEnabled=true
propertee.teebox.webhookUrlAllowlist=app.internal,app.internal:8443
```

> MVP scope: payload is SUMMARY-only; HMAC signing, custom auth headers, and per-script default callbacks are not yet implemented. For a stricter receiver, verify the `runId` against `GET /api/client/runs/{runId}` before acting.

### Script Deletion

Scripts use soft-delete with a retention period:

1. **Delete** (Admin UI "Delete" button or `DELETE /api/publisher/scripts/{id}`):
   - Marks `deletedAt = now` on the script
   - Script is hidden from normal list
   - Cannot be run (resolve fails)
   - Appears in "Deleted Scripts" section

2. **Retention** (default 7 days, configurable via `propertee.teebox.scriptRetentionMs`):
   - Script data remains on disk
   - Can be restored during this window

3. **Restore** (Admin UI "Restore" button or `POST /api/publisher/scripts/{id}/restore`):
   - Clears `deletedAt`
   - Script becomes active again

4. **Purge** (automatic):
   - Background maintenance (every 60s) permanently removes scripts past retention
   - Deletes the script directory and all versions

### Version Deletion

Individual versions can be hard-deleted — the **Delete** button on inactive rows of the Versions
table, or `DELETE /api/publisher/scripts/{id}/versions/{version}`:

- The **active version is protected** — set another version active first (a client run with no
  pinned version must never lose its target).
- Unlike script deletion there is no soft-delete/restore window: the version's metadata and stored
  content are removed immediately (the UI asks for confirmation).
- A run pinned to a deleted version is refused at submit; the active version keeps running.

### Script Duplication (the supported "rename" path)

TeeBox deliberately has no in-place rename — it would break the caller contract (clients submit by
script id) and race in-flight runs. To rename, duplicate instead:

1. **Duplicate** — the **Duplicate Script** card at the bottom of the script detail page, or
   `POST /api/publisher/scripts/{id}/duplicate` with `{"newScriptId": "..."}`. Copies every version
   (content + description/sha256/output rules), the script alias, the active-version choice, and
   the execution settings; the copy is immediately runnable. In the admin UI the duplicating user
   becomes the copy's owner.
2. **Point callers at the new id.**
3. **Delete the old script** once traffic has moved. Run history stays with the source — historical
   runs keep the old script id.

Target-id collisions, unknown sources, and soft-deleted sources are rejected with explicit errors.

---

## 4. Process Management

### Task Execution Model

By default, `SHELL()` runs on the TeeBox host. On Unix the local process tree looks like this.

```
TeeBox (Java)
  └── [setsid] /bin/sh -c …  (teebox-task)   ← the task's PID, process group leader
        └── /bin/sh command.sh               ← the shell the command runs in ($$)
              └── user command
```

- On Linux/macOS, `UnixTaskRunner` executes tasks through `/bin/sh`.
- The task's process (`teebox-task`) runs the command in **a shell of its own** and records that
  shell's exit status as the task's exit code (1.45.0+). An `exit`, an `exec`, a failure under
  `set -e` or a line that cannot be parsed ends the command's shell only, so an exit code is
  left. A command killed by a signal exits with 128 plus the signal. The task directory's
  `command.sh` holds the command as given and nothing else.
- The task's process ignores TERM/INT/HUP and waits for the command's shell. When the process is
  gone without an exit code, the task is recorded as `lost`, with its output.
- When `setsid` is available, a separate process group is used for isolation.
- On Windows, a simulated task runner is used instead of real external execution.
- One task engine is shared by **all concurrent runs** and its lifecycle belongs to the server: a
  finishing run never closes it (each run gets a non-closing view), so other runs' in-flight
  `SHELL()` tasks are unaffected by unrelated runs completing.

### Running SHELL on another host

Unix workers connect to the coordinator's existing HTTP port and open no listening ports. Remote execution is disabled by default. In the coordinator's `conf/teebox.properties`, list the permitted host names and replace the placeholders with distinct, nonempty secrets.

```properties
propertee.teebox.shellHosts=node1,node2
propertee.teebox.shellWorkerToken.node1=<unique-secret-for-node1>
propertee.teebox.shellWorkerToken.node2=<unique-secret-for-node2>
propertee.teebox.shellWorkerTimeoutMs=30s
```

TeeBox binds to loopback by default. Expose the worker API through an HTTPS reverse proxy (recommended) or bind TeeBox to an internal interface. Restrict network access and protect the client, publisher and admin APIs and the admin UI when exposing that port.

Install the current bundle and Java 25 on each Unix worker, replacing any file-based worker. Keep the coordinator's `dataDir` and the worker's `java.io.tmpdir` on local disk. Workers can use independent UIDs and need no shared tasks directory. Commands that use shared data on NFS are still subject to NFS delays.

Set `TEEBOX_SHELL_WORKER_TOKEN` in the service environment to the token for this host. Start the worker in the foreground as a non-root user. Pass the coordinator URL (the HTTPS URL for a proxy), the registered host name and optionally the maximum number of concurrent tasks (default 4).

```sh
bin/run-shell-worker.sh http://teebox.internal:18080 node1
```

```propertee
SHELL("hostname", SHELL_HOST("node1"))
SHELL(SHELL_HOST("node1", {"cwd":"/shared/work", "env":{"LABEL":"test"}, "timeout":5000}), "hostname")
```

Select the worker with `SHELL_HOST`. A plain options map ignores the `host` key. TeeBox reserves `env.TEEBOX_SHELL_HOST` and `env.TEEBOX_SHELL_CWD` for routing and removes them before launch. An explicit `cwd` must be an absolute path on the worker. The coordinator does not access the directory. Omitting it uses the worker's default working directory. The command inherits the worker's environment plus the explicit `env` entries. The existing command guard applies, and the worker verifies explicit command paths. Results and output rules work as for local tasks.

The worker removes `TEEBOX_SHELL_WORKER_TOKEN` from the child environment to prevent accidental inheritance. Commands running under the worker's UID share its OS permissions. Run only trusted scripts and isolate workers for different trust domains.

The worker long-polls `POST /api/worker/{host}/claim` for up to about two seconds per request. For a claimed task, it sends output chunks and the final result promptly to `POST /api/worker/{host}/update`. While the command produces no output, it sends a heartbeat every `min(1s, shellWorkerTimeoutMs / 4)`. The response tells it whether to cancel. Retried updates use the same task and output offset. The task API reports the target in `shellHost`, with `pid` and `pgid` both zero.

TeeBox starts each queued task's inactivity timer at enqueue. Any valid claim request or accepted update from a worker registered under the same host name resets that timer. A healthy, busy host can therefore keep work queued longer than `shellWorkerTimeoutMs` (default 30 seconds). After claim, only accepted updates for that task reset its timer. If the timer expires, TeeBox marks the task `LOST`. To bound the entire run, including waits for a shell worker, set the optional run timeout.

The `SHELL` command timeout is advisory. A disconnected worker attempts to stop its process, but a command may survive the outage or may already have completed. TeeBox never replays a command after a failure or restart and never falls back to local execution. Check the worker and the command's effects before resubmitting.

### Task Kill

**Always kill through TeeBox.**

- Admin UI: **Kill Task** button on the task detail page
- Admin API: `POST /api/admin/tasks/{taskId}/kill`
- Kill all tasks in a run: `POST /api/admin/runs/{runId}/kill-tasks`
- Stop or kill one thread of a run (1.48.0, spec v0.39.0): the **Stop** / **Kill** buttons in the run page's
  Threads table, or `POST /api/admin/runs/{runId}/threads/{threadId}/stop` (`/kill`). The thread ends as the
  script's `STOP_THREAD` / `KILL_THREAD` would end it — Stop after its `onstop` block, Kill without it — its
  SHELL command is killed, and the run goes on.

TeeBox first attempts a process group kill, and falls back to collecting and killing the child process tree individually when needed.

### Killing Directly from the Shell (Not Recommended)

Process termination must go through the TeeBox UI or Admin API. Terminating only a single process with `kill <PID>` from a shell may leave child processes orphaned and will cause inconsistencies with TeeBox's lifecycle management.

Since 1.45.0 a TERM, INT or HUP sent to the task's PID (`teebox-task`) is ignored and does nothing. `kill -9 <task PID>` makes the task `lost` while the command keeps running.

### Graceful Shutdown

For maintenance, trigger a drain mode that rejects new runs and waits for in-flight runs to complete before exiting:

**Via Admin UI:** Dashboard → "Graceful Shutdown" button

**Via REST API:**
```bash
curl -X POST http://host:18080/api/admin/shutdown \
  -H 'Content-Type: application/json' \
  -d '{"maxWaitMs": 300000}'
```

**Behavior:**
- Immediately sets `draining=true`; all new `submit()` calls return HTTP 409 Conflict
- Background thread polls active/queued/pending counts every second
- When all counts reach 0, calls `System.exit(0)` which triggers JVM shutdown hook
- If `maxWaitMs` (default 5 min) elapses, forces shutdown

**Monitoring drain progress:**
```bash
curl http://host:18080/api/admin/drain-status
# {"draining": true, "drainStartedAt": 1712345678000, "activeRuns": 2, "queuedRuns": 3}
```

**Note:** This does not support a "cancel drain" operation. Once initiated, the server will shut down.

---

## 5. Script Authoring Guide

### Security Constraints

- TeeBox fails to start if launched as root.
- The `sudo` and `su` commands are blocked.
- Common shell syntax (`;`, `|`, `&&`, redirection, etc.) is permitted.
- Bare command execution is allowed.
- Catastrophic system-destruction commands are blocked (`shutdown`, `reboot`, dangerous `rm -rf`, `dd` targeting `/dev/*`, etc.).
- Control characters (`\n`, `\r`, `\0`) are blocked.
- Dangerous environment variables (`LD_PRELOAD`, `DYLD_*`) are blocked.
- `ENV`, `FILE_*`, `READ_LINES`, `WRITE_*`, `MKDIR`, `LIST_DIR`, `LIST_DIR_NAMES`, and `DELETE_FILE` access the host environment through a `PlatformProvider` injected by TeeBox.

### Background Process Caveats

| Situation | When TeeBox kills | On normal exit |
|-----------|-------------------|----------------|
| Foreground command | Cleaned up | Cleaned up |
| `cmd &` (simple background) | Usually cleaned up | May remain |
| `setsid cmd &`, `nohup cmd &`, `disown` | Likely to remain | Remains |

**Recommendations:**

- If a background process is part of the task, it must be reaped with `wait`.
- Any background child that the script needs to clean up before exiting should be terminated explicitly.
- Processes detached with `setsid`, `nohup`, or `disown` may be considered outside the TeeBox task lifecycle.

### Example: Correct Background Usage

```sh
#!/bin/sh
# start background work
some_work &
WORKER_PID=$!

# do other work
do_something_else

# always reap with wait
wait $WORKER_PID
```

### A Command's Exit Code and `$$` (1.45.0+)

- `exit N` ends the command, and `N` is the task's exit code (in the `SHELL()` result and the task
  detail). In earlier versions `exit` also skipped the line that records the exit code, so even
  `exit 0` left a task without one.
- `$$` in a command is the PID of the shell the command runs in — neither the task's PID nor its
  process group id. `kill -- -$$` therefore does not reach the task's process group. End the
  background processes you started by the PIDs you kept from `$!`.
- Ending the task's own process from the command, as `kill -9 $PPID` does, makes the task `lost`.

### `SLEEP()` Behavior (ProperTee v2 runtime)

On the ProperTee v2 runtime (TeeBox 1.0.0+), **`SLEEP(ms)` is fully cooperative wherever it
appears** — statement level, nested in `loop`/`if`/function bodies, or inside `multi`/`monitor`
blocks. The sleeping fiber suspends in place while the run's other `multi` workers and `monitor`
ticks keep advancing, and other runs are never affected. (The old v1-runtime limitation where a
nested `SLEEP` fell back to a blocking `Thread.sleep` no longer applies.)

Operational guidance stands regardless: for periodic work, prefer a short script invoked by an
external scheduler/cron over one long-lived run holding a `loop … SLEEP(...)` — long-running runs
occupy a slot of the global `maxRuns` pool for their whole lifetime and lose progress on a server
restart (`SERVER_RESTARTED`).

---

## 6. Data Management

### Retention

**Run:**
```
Active (0~24h) → Archived (24h~7d) → Purged (7d~)
```
- Active: Full logs (up to 200 lines of stdout/stderr), thread info, input properties, result retained
- Archived: Thread list removed, stdout trimmed to 50 lines and stderr to 20 lines. **The run's result (`resultData`) is kept until purge** (1.15.1+ — older versions dropped it at archival, leaving only the 300-char `resultSummary`). **The input properties move from memory to the run's file** (`runs/<runId>.json`) and stay there until purge (1.43.0+): the run detail page and `GET /api/admin/runs/{runId}` read them from the file, while run lists show them empty. When the file cannot give the input, the detail says so instead of showing it empty (the API's `inputError` field, 1.45.0+). (Older versions erased the input at archival; runs archived by them have none to show.)
- Purged: Deleted from disk, input and result included

These are the default ages **since completion**, not time since archival; running/queued runs
are not archived. Set `propertee.teebox.runRetentionMs` / `runArchiveRetentionMs` in the config
file or via `-D` (see §1). For example, `14d` / `60d` archives after 14 days and purges after
60 days from completion, not 74 days. If `endedAt` is absent, a run's `createdAt` is used.
Runs/tasks are swept once at startup and then every `maintenanceIntervalMs`; a newly archived
item is eligible for purge on a later sweep. Raising retention does not unarchive existing
records or recover logs already trimmed (or input properties an older version erased).

**Task:**
- Same retention model (`propertee.task.retentionMs`, `propertee.task.archiveRetentionMs`),
  measured from `endTime` (or `startTime` if no end time was recorded).

### dataDir Structure

```
dataDir/
  runs/           # run state JSON files (one <runId>.json per run)
  tasks/          # task metadata, stdout/stderr logs (one task-<id>/ dir per task)
  script-registry/ # registered script versions
  users/          # admin-UI login roster + password hashes (see §1)
  webhooks/       # webhook delivery outbox (only when webhookEnabled)
```

**Index files are gone (1.14+).** `runs/index.json` and `tasks/index.json` no longer exist — run
and task listings are served from in-memory indexes, rebuilt from the data files at startup.
Operational notes:

- A leftover legacy `index.json` from an older version is **deleted automatically at startup**. If
  it cannot be deleted (permissions), **TeeBox refuses to start** with a message naming the file —
  remove it manually. (A stale index would make a rolled-back older TeeBox hide runs/tasks written
  since.)
- Rolling back to a pre-1.14 version is safe: the old version rebuilds its index from the data
  files when the file is missing.
- Do not place stray files in `runs/` — every `*.json` there is scanned at startup. A corrupt or
  foreign file is skipped with a warning (a run file's `runId` must match its filename), never
  blocking startup. The server does not write over a file it skipped.
- The server's user must be able to list and search `runs/`, `tasks/`, `script-registry/`,
  `webhooks/` and `users/` (`r-x` on POSIX, and write access to save anything). Otherwise **the
  start is refused** with a message naming the directory and the permission it needs (1.45.0+;
  before, such a directory read as empty and the server ran as if the runs, tasks or scripts in
  it did not exist). Something other than a directory in its place refuses the start too.

### Known limitations and operating cautions

The situations below are rare, or arise only from an operating mistake. They are not prevented in
code; they are operating rules.

**Do not run two servers over the same dataDir.**

- Same port: a start asks for its port before anything else. If a server is already running, the
  start ends with a `BindException` and has not touched the data. The check catches a server that
  is **already running** only: two servers started on the same port at the same moment can both
  pass it and both do their recovery before one of them gets the port — start one at a time
  (serialize starts in the service manager or the deploy script).
- Another port: not prevented. The second server saves the runs that were in progress as
  `SERVER_RESTARTED`, and runs its own sweeps (archive/purge) and webhook deliveries. The same
  holds for starting a new server while the old one is still shutting down (it has closed its
  listener and is waiting for its runs) — start only after the previous process has ended.

**Let only the server write inside dataDir** (no hand edits, partial restores, or changes of
owner/permissions).

- **Run files**: broken JSON, or a `runId` that differs from the file name, is skipped. A file
  that is valid JSON with contents that do not fit (for example `"threads": [null]`) makes that
  run fail to load in listings and, with webhooks enabled, can fail the start. Move the file named
  in the log out of dataDir and restart.
- **Task directories**: a `meta.json`/`archive.json` without a task id (`{}`), or with one that
  differs from the directory name (`task-<id>`), can fail the start or show up as another run's
  task. Remove that directory.
- **script-registry**: a broken `script.json` fails the script list, and the work that follows the
  scripts in a maintenance round (session clean-up, webhook reconcile, debug-session sweep) is
  skipped. Registering a version for a script whose `script.json` cannot be read or is empty
  treats it as a new script and **overwrites the source of version 1.** Do not keep a record whose
  `scriptId` differs from its directory name either (the purge of deleted scripts may delete that
  directory). Restore `script.json` from a backup before using the script.
- **Symbolic links**: deletes of a whole directory (task purge, deleting a whole script, the task
  clean-up of a debug Restart) do not follow links. The link is removed and what it points to
  stays. When a task directory itself was replaced by a link: before its archive, the task is
  neither archived nor purged and stays as it is; after its archive, the purge removes the link
  only. Either way the real directory that was moved away is yours to clean up. Other reads and
  writes do follow links — deleting a single version, for example, deletes the `<version>.tee`
  file behind a `versions/` that is a link. Keeping links out of dataDir is the safe choice.
- **Permissions changed while running**: at start, a `runs/`, `tasks/`, `script-registry/`,
  `webhooks/` or `users/` that cannot be read refuses the start. While running, the server cannot
  tell "not there" from "cannot be read": lists may come up empty, task rows may disappear until
  the next restart, and a debug Restart may go ahead without having cleared the previous tasks.

**Admin UI login (`users/`)**

- The UI is open without a login only when the `users/` directory is there and has no
  `users.json` in it. If `users/` becomes unreadable while the server runs, or the directory
  itself is gone (dataDir moved, a file system unmounted), login stays required and nobody can log
  in (logged once). Restore the directory and its permissions.
- A `users.json` that cannot be read (permissions, a symbolic link whose target is not there) or
  does not parse as JSON (a hand-edit mistake) lets nobody log in, and the admin seed at start
  does not overwrite it — repair the permissions or the file. A roster that reads fine and has no valid user (`[]`, an empty file) counts as an
  empty roster: with `adminUser` configured it is filled with that one admin at start.
- Emptying or deleting `credentials.json` puts every account back to "set the password at first
  login". Leave it alone unless that reset is what you want.

**Debug Restart**

- When the previous attempt's task directories cannot be deleted (permissions, a locked file), the
  Restart is refused. The task records and output deleted up to that point do not come back. The
  previous run stays in memory and its run file is saved again with the previous contents; if
  that save fails too, it is retried at the next save round. If the server process ends before
  then, the disk holds the new attempt's empty record, and the previous result is not guaranteed
  to be kept.
- If the server stops in the middle of a Restart, the debug run may come back as
  `SERVER_RESTARTED` showing the previous attempt's tasks. Another Restart clears them.

**Task kill**

- Killing a task that was recovered after a restart sends SIGTERM to its whole process group,
  waits up to one second for the group to empty, and sends SIGKILL if a process is still there.
  Without `setsid` (tasks have no process group of their own) a child that ignores SIGTERM can be
  left behind.
- Processes that a command left in the background after it ended are not tracked by the task (see
  §5). Killing such a task records it as KILLED and does not clean those processes up.
- Windows is for development and does not actually run tasks (simulated tasks). A simulated
  task's PID is an arbitrary number, and killing or clearing a simulated task sends no signal to
  any OS process.

**Nesting depth of values**

- A run's result and input nest at most **1000 levels** of objects and arrays (the depth
  `JSON_PARSE` reads). A deeper result fails the run with `The result is nested more than 1000
  levels deep`; a deeper input is refused at submit with 400 (`props is nested more than 1000
  levels deep`). A run file holding a deeper value is skipped at start.
- The Result that `JSON_PARSE` returns wraps what it read in one more level. After parsing a
  document of exactly 1000 levels, return its `value`, not the Result itself.
- Values built inside a script are not bounded. A value nested some thousand levels deep, or an
  expression of some thousand terms, can exhaust the engine's stack and fail the run without a
  reason (`Unknown error`).

---

## 7. Monitoring

### Admin Dashboard

`http://<host>:<port>/admin` — Live dashboard.

- Active/queued run status
- JVM memory and disk usage
- Auto-refresh (5-second interval, toggleable)

### Health Endpoint

```bash
curl http://127.0.0.1:18080/health
```

### Run Detail

Information available on the run detail page:
- **Script**: the script's name opens its page with the version the run ran open in the editor
  (so does the Script column of the runs list and the dashboard; a version deleted since then
  opens the page's default one)
- **Script Output**: ProperTee `PRINT()` output
- **Script Errors**: `PRINT_ERR()` output
- **Task Output**: stdout/stderr of each task (external process)
- **Input Properties**: Input values passed to the run (also for an archived run, read from its file)
- For runs in progress, output is tracked in real time via auto-refresh.

### Run Status Lifecycle

Runs transition through these states:

| Status | Meaning |
|--------|---------|
| QUEUED | Run is in global thread pool queue, waiting for a worker |
| PENDING | Waiting for a per-script execution slot or for the previous run to finish |
| RUNNING | Run is actively executing |
| COMPLETED | Run finished successfully |
| FAILED | Run finished with error |
| SERVER_RESTARTED | Run was interrupted by server restart |

**Typical transitions:**
- `QUEUED → RUNNING → COMPLETED/FAILED` — normal flow
- `PENDING → QUEUED → RUNNING → COMPLETED/FAILED` — when blocked by script limit
- `RUNNING → SERVER_RESTARTED` — if server killed mid-execution

The dashboard Active Runs section shows QUEUED + PENDING + RUNNING. The "queued" counter in the top bar counts QUEUED + PENDING together.

### Logging

Log4j2-based. Output is written simultaneously to the console (stderr) and to a file.

**Log file location**: Configured via the `propertee.teebox.logDir` system property (default: `logs/`)

```
logs/
  teebox.log              # current log
  teebox-2026-03-24-1.log.gz  # rolled log
```

**Rolling policy:**
- Rolls on 50MB file size or daily
- Up to 30 files retained, then automatically deleted

**Changing configuration**: Edit `conf/log4j2.xml`, or specify a separate configuration file via the `PROPERTEE_TEEBOX_LOG4J` environment variable.

**Log format:**
```
2026-03-24 10:30:15.123 [INFO ] [AUDIT] ALLOWED runId=run-abc command=/path/script.sh
2026-03-24 10:30:20.456 [ERROR] [RunManager] Run failed: run-abc -- RuntimeException: ...
```

**Access log:** a dedicated `access` logger writes **one line per `/api/*` request** — method,
path (+query), client IP (first `X-Forwarded-For` hop honored), response status, elapsed ms:

```
GET /api/client/runs?limit=10 from 127.0.0.1 -> 200 (4ms)
```

Request/response **bodies are never logged** (they can carry tokens, script source, or large
payloads). `/admin`, `/health`, and `/` are not access-logged. Tune or silence it independently in
`log4j2.xml` via `<Logger name="access" level="..."/>`.

**Key log components:**

| Component | Contents |
|-----------|----------|
| `TeeBox` | Server startup/shutdown |
| `access` | One line per `/api/*` request (see above) |
| `AUDIT` | Task command allow/block |
| `API` | API request errors |
| `AdminUI` | Admin UI errors |
| `RunManager` | Run execution failures, flush/maintenance errors |
| `TaskEngine` | Task lifecycle errors, process group kill failures, legacy-index cleanup |
| `RunStore` | Run store I/O errors, skipped unparseable run files, legacy-index cleanup |
