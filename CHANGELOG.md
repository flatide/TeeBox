# Changelog

All notable changes to TeeBox are documented here.

## 1.59.0

**500 Java tests and 82 admin UI script tests passed. Three process group tests require
`setsid` and were skipped. Packaged with propertee2 0.63.0 at `588c1531e2c4`.**

- **Behavior change: a loop goes over a copy of its array or object, made when it starts** (spec
  v0.48.0, from the engine). A script whose loop changed something inside an element still to come,
  as `orders.2.state = "done"` in `loop order in orders do`, saw the change in `order` later. `order`
  now shows each element as it was at the start. `orders` itself is changed at once, as before, and
  keeps the change after the loop; `loop i, order in orders do` reads the current element with
  `orders.$i`. For a large array the copy takes as much memory as assigning it to another variable.
- **A thread's value in the result of a `multi` is its own** (from the engine). When two threads
  returned the same global, changing the value of one changed the other's too.
- The inlined browser bundle is refreshed from propertee-js (`7b7f1e0`). The editor uses the
  bundle only to check a script before it is saved.
- **The script editor knows `SHELL_HOST`.** It is highlighted as a function, and the function
  reference has an entry for it under TeeBox Host. It worked in scripts since 1.52.0; the editor did
  not show it. A test now compares the editor's two lists with the functions a run can call.

## 1.58.0

**497 Java tests and 82 admin UI script tests passed. Three process group tests require
`setsid` and were skipped. Packaged with propertee2 0.62.0 at `aa74fe7198d7`.**

- **An imported script can import other scripts** (spec v0.47.0, from the engine). Such a run was
  refused with `Imported module '...' cannot contain import statements`. A run has one instance of
  each script version, whoever imports it, so what the entry sets with `config::init(...)` is seen
  by every script that imports `config`. Scripts that import each other in a circle are refused
  before the first statement, and the error shows the way round. A run's `imports[]` lists every
  version it used, directly or through another script, once each. The debugger steps into them and
  shows each one's own source.
- **The editor's function reference says which values stop the script.** A path or a text that is
  not a string stops it with a runtime error in `SHELL_CTX`, `JSON_PARSE`, `FILE_EXISTS`,
  `FILE_INFO`, `READ_JSON_FILE`, `WRITE_FILE`, `WRITE_JSON_FILE`, `WRITE_LINES`, `APPEND_FILE`,
  `MKDIR` and `DELETE_FILE`; the reference said that the script goes on with an error Result. The
  functions themselves are unchanged.
- The inlined browser bundle is refreshed from propertee-js (`e08c100`). The editor uses the
  bundle only to check a script before it is saved.

## 1.57.0

**494 Java tests and 82 admin UI script tests passed. Three process group tests require
`setsid` and were skipped. Packaged with propertee2 0.61.0 at `740ae1891e2d`.**

- **Behavior change — `LIST_DIR` and `LIST_DIR_NAMES` leave out hidden entries** (spec v0.46.0,
  from the engine). An entry whose name starts with a dot, such as `.env` or `.git`, was always
  listed; now it is listed only when the script asks: `LIST_DIR(path, "*", {"hidden": true})`. The
  pattern does not change this: `LIST_DIR(path, ".env*")` gives an empty array without the option,
  so a registered script that lists such names has to be edited.
- **A script can ask for folders only, files only, or both** (spec v0.46.0): the new last argument
  is an object, `LIST_DIR(".", "*.png", {"type": "file"})`, with `"file"`, `"dir"` or `"link"`, or
  several separated by commas, `"dir, file"`. It needs no pattern before it:
  `LIST_DIR(path, {"type": "dir"})`. To `LIST_DIR_NAMES` every link is a `"link"`, so there
  `"file, link"` keeps the links to files too. The editor's function reference describes both.
- The inlined browser bundle is refreshed from propertee-js (`8212bc6`), in which each thread sets
  up its own `multi` blocks. The editor uses the bundle only to check a script before it is saved.

## 1.56.1

**494 Java tests and 82 admin UI script tests passed. Three process group tests require
`setsid` and were skipped. Packaged with propertee2 0.60.0 at `4b424af4f003`.**

- **Admin sessions now expire after eight hours of inactivity.** Previously, users were
  signed out eight hours after login even while working. Navigating or saving renews both
  the server session and the browser cookie. During long edits, the page also reports
  user input at most once a minute. Auto-refresh and debugger polling alone do not
  extend the session.

## 1.56.0

**494 TeeBox tests (plus 79 admin UI script tests) green. Packaged with propertee2 0.60.0 at
`4b424af4f003`.**

- **A script can say how far it has come, and the run page shows it** (spec v0.45.0, from the
  engine): `PROGRESS(value)` keeps any value — `37`, `"2/3"`, `{"done": 2, "of": 3}` — as the
  progress of the thread that calls it. The run page's Threads table has a **Progress** column,
  and `GET /api/admin/runs/{runId}/threads` a `progress` field (the text `PRINT` would show, up to
  300 characters; absent until the thread gives one). It stays with the thread after the thread
  has ended.
  - Outside a `multi` block it is the main thread's progress (thread 0), so a script without
    threads can report too.
  - A monitor reads a worker's progress as `result.key.value.progress`, and a `PROGRESS` in a
    monitor body is the progress of the thread that runs the block — so the monitor of a
    top-level block can count the workers that have ended and show `"4 of 10 ended"` as the run's.
  - Until now a script could only print its progress, or write a file for its monitor to read.
- A monitor that prints, compares or loops over a whole thread-information object meets the new
  `progress` field; one that reads fields by name is not affected.
- Editor: `PROGRESS` is in the function reference and highlighted, and the inlined browser bundle
  is refreshed from propertee-js so the pre-check runs it.

## 1.55.0

**493 TeeBox tests (plus 79 admin UI script tests) green. Packaged with propertee2 0.59.0 at
`9067cf2dff55`.**

- **Behavior change: the file encodings are a closed list** (spec v0.44.0, from the engine). The
  text file built-ins take six encodings under eleven names — `UTF-8`/`UTF8`, `US-ASCII`/`ASCII`,
  `ISO-8859-1`/`LATIN1`, `windows-1252`/`CP1252`, `EUC-KR`, `CP949`/`MS949`, in any letter case —
  and nothing else. 1.54.0 also took every other charset of the JDK that keeps ASCII as it is
  (`Shift_JIS`, `GBK`, `Big5`, `ISO-8859-15`, …) and the JDK's other names for the six (`l1`,
  `ISO8859-1`, `euckr`, `ksc5601`, `windows-949`, …); a script that names one of those now gets
  `READ_FILE() unsupported encoding 'Shift_JIS'` (a runtime error from `FILE_LINES`). The spec
  closed the list so that a script runs alike in the Java, Rust and JavaScript runtimes. A file
  in another encoding is still read and written back byte for byte as `ISO-8859-1`.
- Editor: the `READ_FILE` reference entry lists the names and says the list is closed.
- Engine 0.58.0 comes with it and changes nothing in TeeBox: it brings `--show-shell` and
  `--show-result` to the debugger front ends of the engine's own CLI.

## 1.54.0

**493 TeeBox tests (plus 79 admin UI script tests) green. Packaged with propertee2 0.57.0 at
`00b2dfb3aa90`.**

- **Text files that are not UTF-8 can be read and written** (spec v0.43.0, from the engine):
  `READ_FILE`, `READ_LINES`, `FILE_LINES`, `WRITE_FILE`, `WRITE_LINES` and `APPEND_FILE` take the
  file's encoding as their last argument — `READ_FILE(path, "EUC-KR")`,
  `WRITE_FILE(path, text, "EUC-KR")`, `READ_LINES(path, "CP949")` — so a file an older system
  wrote can be read, changed and written back as it was, or converted by writing it with another
  encoding. Known here: `EUC-KR`, `CP949` (`MS949`; Korean as Windows writes it), `US-ASCII`,
  `ISO-8859-1` (reads any file and writes it back byte for byte), `windows-1252`, and the JDK's
  other charsets that write ASCII as ASCII (`Shift_JIS`, `GBK`, `Big5`, ...). `UTF-16` and
  `UTF-32` are not taken (`READ_FILE() unsupported encoding 'UTF-16'`).
- **Nothing is replaced.** A file that is not valid in the encoding named is an error Result
  naming the line (`READ_FILE() cannot read '/data/legacy.txt': line 3 is not valid EUC-KR`), and
  text with a character the encoding has no bytes for is not written — the file stays as it was
  (`WRITE_FILE() cannot write '/data/out.txt': '한' (U+D55C) is not in ISO-8859-1`).
- **Behavior change — a file that is not valid UTF-8 is no longer read as damaged text.** Without
  an encoding a file is UTF-8, and TeeBox put `�` in place of the bytes that are not: a legacy
  file came in damaged, the call succeeded, and writing the text back destroyed the file.
  `READ_FILE`, `READ_LINES` and `READ_JSON_FILE` now return an error Result naming the line
  (`READ_FILE() cannot read '/data/legacy.txt': line 2 is not valid UTF-8`), as the engine's CLI
  and `FILE_LINES` already did. `READ_LINES` looks only at the lines it returns. A script that
  read such a file and lived with the `�` must name the file's encoding.
- **Behavior change — `READ_FILE` returns the file as it is.** TeeBox put the result together
  from the file's lines, so `\r\n` came back as `\n` and the final line terminator was dropped;
  the spec has always said content-exact, and the engine's CLI did it. A file read and written
  back is now the same bytes. **A script that used a one-line file's content as it came —
  `UNWRAP(READ_FILE(f)) == "v1.2.3"`, or the content put into a path or a command — now gets the
  final `\n` as well: wrap it in `TRIM(...)`,** or read the line with `READ_LINES(f).value.1`.
- **A last argument that was ignored is now read**: `WRITE_FILE(path, text, 5)` is a runtime
  error, and a string there is taken as an encoding.
- The editor's function reference describes the `encoding` argument of the six functions.

## 1.53.0

**491 TeeBox tests (plus 79 admin UI script tests) green. Packaged with propertee2 0.56.0 at
`fb7d54afeba6`.**

- **`LIST_DIR` and `LIST_DIR_NAMES` take several name patterns in one** (spec v0.42.0, from the
  engine): `LIST_DIR("/some", "*.txt, *.png")` keeps the entries whose names match any one of the
  patterns, separated by `,` or `;`. Spaces next to a separator are ignored, `{a,b}` alternatives
  work as before, and one pattern left empty is an error Result. A pattern that used `,` or `;`
  outside braces and sets to match that character in a name now holds two patterns: write `\,`
  or `\;`. The editor's function reference describes it.

## 1.52.0

**491 TeeBox tests (plus 79 admin UI script tests) green. Packaged with propertee2 0.55.0 at
`85cf487ac314`, as 1.51.2 was.**

`SHELL` can run a command on another Unix host. Workers connect out to TeeBox; nothing listens on
the worker host, and remote execution is off until hosts are configured.

- **`SHELL_HOST(host, [options])`** builds the options for `SHELL`:
  `SHELL("hostname", SHELL_HOST("node1"))`, or with `{"cwd": "/abs/path", "env": {...}, "timeout": ms}`.
  The host must be listed in `propertee.teebox.shellHosts`; any other is refused. `cwd` must be
  absolute and only the worker touches it. TeeBox reserves `env.TEEBOX_SHELL_HOST` and
  `env.TEEBOX_SHELL_CWD` for routing and removes them before launch.
- **Workers:** `bin/run-shell-worker.sh <TeeBox-URL> <host> [parallelism]` (default 4; Unix,
  non-root). A worker long-polls `POST /api/worker/{host}/claim` on TeeBox's existing HTTP port
  and reports heartbeats, output and the exit code to `/api/worker/{host}/update`, whose reply tells
  it to cancel. Each host has its own required, distinct token
  (`propertee.teebox.shellWorkerToken.<host>`), given to the worker as `TEEBOX_SHELL_WORKER_TOKEN`;
  the client, publisher and admin tokens do not open these routes. The command guard runs on
  TeeBox and again on the worker, which also checks explicit command paths.
- **A lost worker:** a queued `SHELL` is `LOST` (`WORKER_TIMEOUT`) once its host has been silent for
  `propertee.teebox.shellWorkerTimeoutMs` (default 30s) — a busy worker keeps its host's queue
  alive — and a claimed one once its own updates stop for that long. A disconnected worker stops
  its process. A command is never replayed or run locally instead; after a TeeBox restart a running
  worker has one timeout to reconnect.
- **Tasks:** remote task ids start with `r-`; the task API and admin pages show `shellHost` in place
  of the PID. Killing the task or cancelling its run reaches the worker.

## 1.51.2

- When TeeBox has no record of the ID in `X-TeeBox-Previous-Run-Id`, it accepts the submission
  as an independent run and returns HTTP 202 with a new `runId`. This includes runs removed by
  retention. Each submission using the missing ID creates its own run under either duplicate
  policy. Use the newly returned ID to guard the next submission for the job.
- Existing Java clients can use this behavior by updating the server. The server JAR embeds
  propertee2 0.55.0 at `85cf487ac314`.

## 1.51.1

**472 TeeBox tests (plus 79 admin UI script tests) green. Packaged with propertee2 0.54.0 at
`622ce4b78071`, as 1.51.0 was.**

- **A submit that names no previous run no longer waits on other submits' disk writes.** 1.51.0
  wrote every new run's first record while holding the lock that admits runs, so submits went one
  disk write at a time, and the health and admin pages' queued counts waited on the same lock. Only
  a submit with `X-TeeBox-Previous-Run-Id` writes under it now, as claiming its predecessor needs;
  any other run is written first and then admitted under the lock, as before 1.51.0 (a run that
  meets a shutdown there ends `FAILED`, "Server is shutting down; run rejected before start").

## 1.51.0

**471 TeeBox tests (plus 79 admin UI script tests) green. Packaged with propertee2 0.54.0 at
`622ce4b78071`.**

A client can guard a job against duplicate submissions: it names the job's previous run, and the
script's policy decides what happens while that run is unfinished.

- **`X-TeeBox-Previous-Run-Id` on a client submit** names the last accepted run of the same job (a
  retained, non-debug run of the same script; any version). An unknown id, another script's run or
  a debug run is HTTP 400. Each run admits one successor: a second submit naming the same run is
  HTTP 409 with `successorRunId`, so a client whose connection dropped can retry with the same id
  and learn the run that was accepted. A finished run with no successor accepts the new run as
  before.
- **`duplicateRunPolicy`, per script** (`reject` by default). When the named run is still
  `PENDING`, `QUEUED` or `RUNNING`, `reject` answers HTTP 409 with `previousRunStatus` and leaves
  that run alone; `cancel` accepts the new run as `PENDING`, asks the previous run to cancel, and
  starts the new run once the previous one has ended (then the script's concurrency limit applies
  as usual). A replacement cancelled while it waits keeps its own successor behind the original
  run. Set it in the script's Execution Settings or with `PUT /api/publisher/scripts/{id}/settings`;
  a body with only `duplicateRunPolicy` keeps the concurrency settings, and omitting it keeps the
  saved policy. Scripts saved before have `reject`.
- **Runs carry the link.** `previousRunId` is stored with the run and returned in run status and
  summaries; the predecessor stores `successorRunId`, and startup restores it from the successor
  when a crash came between the two writes. A drain waits for replacements that are still waiting.
- **Java clients.** `submitRun(..., callbackUrl, userId, previousRunId)`, and the same last argument
  on `runAndWait` and `runAndStream`; a conflict throws `TeeBoxClient.PreviousRunConflictException`
  (`getPreviousRunStatus()`, `getSuccessorRunId()`). `updateScriptSettings(..., alias,
  duplicateRunPolicy)`; null keeps the saved policy.
- Docs: operations guide (settings, the PENDING status), client guides (a section on guarding a
  job), swagger.
- **Embedded engine upgraded to propertee2 0.54.0.** No change for scripts: 0.54.0 adds the CLI's
  `--check` and `Engine.check(source)`, which TeeBox does not use.

## 1.50.0

**466 TeeBox tests (plus 79 admin UI script tests) green. Packaged with propertee2 0.53.0 at
`227e36d5bec5`.**

`null` is the empty object: the embedded engine moves from propertee2 0.52.1 to 0.53.0 (spec
v0.41.0). Breaking for scripts that told `null` and `{}` apart.

- **Embedded engine upgraded to propertee2 0.53.0.** `null` is no longer a seventh type but the
  empty object `{}`, written the way JSON writes it. A script treats the two alike — `null == {}`
  is `true`, `TYPE_OF(null)` is `"object"`, `LEN(null)` is `0`, a loop over it runs zero times,
  and a member can be written into it — so data read from JSON needs no check for `null` before
  it is used. Only how the value is written differs: a run's result, an input and a webhook
  payload still carry `null` where the script or the data had `null`, and `{}` where it had `{}`.
  Nothing fails at load. Look for `x == null`, now `true` for `{}` too; `TYPE_OF(x) == "null"`,
  never `true`; and a script that relied on an error to stop at a `null`. To tell the two apart a
  script asks `JSON_FORMAT(x) == "null"`.
- **No change in what TeeBox stores or serves.** The engine's `JsonNull.NULL` is now an empty
  `Map` to Java, and still the one object: `JsonNullGsonAdapter` writes it as JSON `null` as
  before, and results, inputs and stored runs keep their `null`s.
- Editor: the `TYPE_OF` help no longer lists `"null"`, and the inlined browser bundle is refreshed
  from propertee-js `8ca3dcd`.

## 1.49.1

**466 TeeBox tests (plus 79 admin UI script tests) green. Packaged with propertee2 0.52.1 at
`3dbd32329a10`.**

A thread's own stop is no longer lost when its function returns: the embedded engine moves from
propertee2 0.52.0 to 0.52.1 (spec v0.40.0, a rule stated after 0.52.0; no new spec version).

- **Embedded engine upgraded to propertee2 0.52.1.** The end of a thread's function, and of its
  `onstop` block, is a stop point. A stop a thread asked for itself in its last statement or in
  its `return` — `return STOP_THREAD("me", "giving up")`, `data = load() otherwise return
  STOP_THREAD("me", "no input")` — ended the entry `"done"` (`ok` true) with no reason and no
  `onstop` block; it now ends `"stopped"` with the reason, and what the function returned is
  dropped. `thread a: STOP_THREAD("a")` ends stopped too, and an `onstop` block that kills its own
  thread in its `return` leaves the STOP's message. A Stop or Kill from the run page, and stops
  from other threads or the monitor, were never lost.
- Editor: the inlined browser bundle is refreshed from propertee-js `661c3f0`.

## 1.49.0

**466 TeeBox tests (plus 79 admin UI script tests) green. Packaged with propertee2 0.52.0 at
`088ac7d9ce4a`.**

`onerror` and `onstop` become one word each, and a stop can say why: the embedded engine moves
from propertee2 0.51.0 to 0.52.0 (spec v0.40.0).

- **Embedded engine upgraded to propertee2 0.52.0** (spec v0.40.0). The handler forms are one word
  each — `onerror failure do ... end` and `onstop how do ... end` — and the name after them receives
  what happened: the error (`message`, `line`, `column`, `source`), or who stopped the thread
  (`message`: `Stopped by thread 'k'`, `Stopped by the monitor`, `Stopped by the host` — a Stop
  from the run page — or `Stopped because thread 'k' was stopped`). `_ERROR` is no longer set.
  `on` is an ordinary name again.
- **`STOP_THREAD(keys, [reason])` / `KILL_THREAD(keys, [reason])`:** one key or an array of keys,
  stopped in one call, and a reason that becomes the stop's message. A stopped entry's value is
  what the thread's `onstop` block returned, else that message — the reason, or who stopped the
  thread (a Stop or Kill from the run page: `Stopped by the host`) — where it was `{}`.
- **Changed for existing scripts:** `on error do` and `on stop do` are syntax errors; write
  `onerror failure do` (and `failure.message` for `_ERROR.message`) and `onstop do`.
  `STOP_THREAD("a", "b")` now stops `a` for the reason `"b"`: write `STOP_THREAD(["a", "b"])`.
- **Saving refuses a script no runtime would start:** the save validation — the publisher API, the
  admin save without the editor's pre-check, and source given to the debug console — runs the
  language's load-time rules after the parser, so a misplaced `onerror` or `onstop`, a `break`
  outside a loop or a `return` value on a later line is refused at save (`Line L:C - …`), as the
  editor pre-check already did. The unknown-builtin lint still blocks only the editor's save.
- Editor: the highlighter knows `onerror` and `onstop`, the Threads panel entries follow the
  playground's, and the inlined browser bundle is refreshed from propertee-js `b3820bf`.

## 1.48.0

**465 TeeBox tests (plus 79 admin UI script tests) green. Packaged with propertee2 0.51.0 at
`085809a7f5ed`.**

Stopping one thread, from a script or from the run page: the embedded engine moves from
propertee2 0.50.0 to 0.51.0 (spec v0.39.0).

- **Embedded engine upgraded to propertee2 0.51.0** (spec v0.39.0). A thread of a `multi` block
  can end others: `STOP_THREAD(key, ...)`, in a worker or a monitor, ends a thread waiting for its
  turn under `limit` before it starts, and a running one at its next stop point — a `SLEEP` at
  once, a `SHELL` command killed through TeeBox's task runner — after its function's
  `on stop do ... end` block, which runs in the function's scope as the stop left it.
  `KILL_THREAD(key, ...)` ends them without the block. The entry reads `"stopped"`, `ok` false,
  with what the block returned. A run's Cancel is unchanged: it ends every thread at once and runs
  no `on stop` block.
- **Thread list:** a stopped thread shows as `STOPPED` — on the run page with the killed badge,
  on the debug page, and in `GET /api/admin/runs/{id}/threads`.
- **Stop and Kill one thread:** the run page's Threads table has **Stop** and **Kill** buttons for
  each `multi` worker that has not ended, while the run is running, for whoever may cancel the run.
  They do what the script's `STOP_THREAD` / `KILL_THREAD` do — Stop after the thread's `on stop`
  block, Kill without it; its SHELL command is killed — and the run goes on. Admin API:
  `POST /api/admin/runs/{runId}/threads/{threadId}/stop` (or `/kill`) → 202; 404 for an unknown run
  or thread; 409 when the thread has ended, the run is not running, or it is the main thread
  (cancel the run instead).
- **Changed for existing scripts:** `on` followed by a word other than `error` or `stop` is refused
  with `Expected 'error' or 'stop' after 'on'` (it was `Expected 'error' after 'on'`).
- The editor's built-in panel documents `STOP_THREAD` and `KILL_THREAD` with their sample outputs,
  the highlighter knows them, and the inlined browser bundle is refreshed from propertee-js
  `755d9e4`, so the editor's pre-check knows where `on stop` may stand.

## 1.47.0

**463 TeeBox tests (plus 79 admin UI script tests) green. Packaged with propertee2 0.50.0 at
`d5ac48763081`.**

Reading data that may not be there: the embedded engine moves from propertee2 0.47.0 to 0.50.0
(spec v0.38.0).

- **Embedded engine upgraded to propertee2 0.50.0** (spec v0.38.0; 1.46.0 packaged 0.47.0). Data
  that may not be there is read in one line. `HAS_KEY(obj, key, ...)` follows several keys into
  nested data and is `true` only when every step is there, and the new `GET(obj, key, ...)` reads
  the same way and returns a Result — what is there, an object or an array included, or an error
  naming the first step that is not there (`GET() b.c.d does not exist`):
  `timeout = GET(config, "http", "timeout") otherwise 30`. A string key names a member of an
  object and an integer key a position in an array, from 1. Reading `a.b.c.d` directly is still a
  runtime error when a step is missing.
- **Changed for existing scripts:** arguments after `HAS_KEY`'s second were ignored
  (`HAS_KEY(a, "b", "c")` answered for `"b"` alone) and are now followed; an array as `obj` and an
  integer key were runtime errors and now give an answer; the two errors that remain read
  `HAS_KEY() argument must be an object or an array` and `HAS_KEY() keys must be strings or
  integers`.
- The editor's built-in panel documents `HAS_KEY` and `GET` with their sample outputs, the
  highlighter knows `GET`, and the inlined browser bundle is refreshed from propertee-js `2c48adb`.
- Engine 0.48.0 and 0.49.0 come with it and change nothing in TeeBox: they add `--show-shell` and
  `:list` at `debug>` to the engine's command line, and TeeBox runs commands through its own
  runner and has its own debugger page.

## 1.46.0

**462 TeeBox tests (plus 79 admin UI script tests) green. Packaged with propertee2 0.47.0 at
`53b0c2cf19f6`.**

Admin UI and script editor improvements. The embedded engine is unchanged (propertee2 0.47.0).

- **The scripts page has a search box.** It shows the scripts whose Script ID or Alias contains the
  text, ignoring case — registered and deleted alike, with the headings counting what is shown.
  The text is kept in the address (`/admin/scripts?q=…`), so a reload, Back or a shared link shows
  the same list.
- **Save keeps you on the script page.** Save (the version in the editor) and Save inputs save
  without reloading the page — the editor keeps its text, caret, undo history and scroll position,
  and a notice says "Saved version N." (or why it was not saved). Save as new version and Debug
  still go to the new version / the debugger.
- **A run's script name opens the script.** In the runs list, the dashboard and a run's page, the
  script name links to the script page with the version the run ran open in the editor.
- **The script editor takes Home, End, Delete and Insert, and undo / redo keys.** Home goes to the
  line's first non-blank character (again: the line start), End to the line end, Ctrl/Cmd+Home/End
  to the start/end of the source, Shift extends — on macOS these keys only scrolled the editor.
  Delete deletes forward. Insert switches overwrite mode (an OVR badge and a yellow caret). Ctrl/Cmd+Z
  undoes and Ctrl+Y, Ctrl+Shift+Z or Cmd+Shift+Z redoes; the editor's own edits (Tab, the indent
  after Enter, Ctrl+/ comments, Insert from the function reference) now land in the browser's undo
  history — they used to replace the text, which broke undo.
- **The script editor works on selected lines, and beautifies.** With several lines selected, Tab /
  Shift+Tab indent / outdent each of them and Ctrl/Cmd+/ comments or uncomments them all — Tab used
  to replace the selection and Shift+Tab and Ctrl+/ acted on the first line only. Shift+Alt+F
  (Shift+Option+F on a Mac) re-indents the selected lines, or the whole source, by its blocks;
  spacing within a line, continued strings and `/* */` comments stay as written. Each is one undo
  step.
- **The debug page's Output and Debug State panes can be resized.** Drag the bar between them (or
  focus it and use the left/right arrow keys); a double-click puts back the default 2 : 1. The
  browser remembers the split, so it survives a reload and a Restart.
- **Debug State keeps variable names on one line.** In Locals, Globals and Function Returns the
  name column was squeezed by long values, so names broke over several lines; now the value wraps
  instead.
- **The admin pages use the full browser width.** They were capped at 1200px, so a wide window
  left the script editor no wider than on a small screen; now the editor (and every other page)
  grows with the window.

## 1.45.0

**459 TeeBox tests (plus 26 admin UI script tests) green. Packaged with propertee2 0.47.0 at
`53b0c2cf19f6`.**

Fixes from reviews of 1.43.0 and 1.44.0. The embedded engine is unchanged (propertee2 0.47.0).
What the reviews found and was left to operating rules rather than code is listed in the
operations guide, §6 "Known limitations and operating cautions".

- **A SHELL command runs in a shell of its own.** The task's process is a small recording shell
  (`teebox-task`) that runs the command file in another `/bin/sh` and writes that shell's exit
  status as the task's exit code. Before, the command and the line that wrote the exit code were
  one script: a command's `exit` — `exit 0` included — `exec`, a failure under `set -e` or a line
  that could not be parsed ended the script first, and the task was recorded as `lost` without an
  exit code. A command killed by a signal now has 128 plus the signal. `command.sh` holds the
  command as given. For script authors: `$$` is the command's shell, neither the task's PID nor
  its process group, so `kill -- -$$` does not reach the group; and a TERM, INT or HUP sent to the
  task's PID alone is ignored (the task's process waits for the command).
- **A task whose process is gone at the first look without an exit code is recorded.** Starting
  such a task failed with "Detached task did not reach a controllable running state" and nothing
  was kept. It is now a `lost` task, with the reason and its output — and so it also counts in the
  order of a run's `SHELL()` calls that an output rule's `taskIndex` refers to.
- **Killing a task restored after a restart waits for its process group.** TERM goes to the group,
  and KILL follows when a process of the group is still there after up to a second. The wait and
  the verdict went by the group's first process: a child that ignored TERM kept running under a
  task recorded as killed, and a child that needed a moment to finish was killed at once.
- **A simulated task (Windows) is never signalled.** Its PID is a made-up number; the kill of a
  restored task, and a debug Restart's clean-up of one, signalled whatever process had it.
- **Deletes do not follow symbolic links.** The task purge, deleting a whole script and a debug
  Restart's task clean-up remove a link and leave what it points to; they went through a link to
  a directory and deleted what was there. A task directory that is itself a link is not archived
  through it (so never purged), and only the link is removed when an archived one is purged.
  Single-file operations still follow links (see the guide).
- **A run file the server cannot read is not replaced.** A file that cannot be read, is not JSON,
  holds another run's record, has something other than an object as its input, or has a number
  out of range is skipped at start and never written over; for an archived run the input is then
  *unknown*, not empty — the run page says so, and `GET /api/admin/runs/{runId}` adds
  `inputError`. Such a file used to be read as a run without input and saved that way by the next
  save — at a start, for every run the server had stopped on. A `null` where a list belongs in a
  run file (`threads`, `imports`, the output lines) is read as an empty list instead of failing
  the start.
- **A save that fails is taken again.** A status, an archive or a purge whose file could not be
  written or deleted stays waiting for the next flush or sweep, and is reported once rather than
  at every flush. Before, an archive was marked in memory first (a failed save left it archived
  in memory only, and no sweep looked at it again); a purge dropped the run from memory first (its
  file came back at the next start); and a failing save in a cancel or a hand-over could leave a
  place under a script's concurrency limit that was never given back, so later runs of that
  script waited for good. A start holds one archived input at a time, where it held all of them
  at once and could run out of heap.
- **A run's input keeps its shape.** A `null` in the input stays the language's `null` (it reached
  the script as a value of no type and was left out of the file), and an integer stays an integer
  after a restart (`5` read back as `5.0`, and the next save wrote that down).
- **A debug Restart saves first.** The record of the next attempt is written, then the ended
  attempt's tasks are cleared, then the run in memory changes; a Restart refused at any step leaves
  the run as its last attempt ended and puts its file back. It used to reset the run in memory
  first: a save that failed left a QUEUED run without a result that nothing would execute.
- **A cancel is for one execution of a run.** A debug session's Stop is asked of its own attempt:
  a Stop still on its way when a Restart started the next attempt under the same run id ended
  that one. A cancel that a worker carried out between two looks is answered as a cancel, not as
  "already finished" (409).
- **A run's values nest at most 1000 levels** (the depth `JSON_PARSE` reads). A deeper result fails
  the run with `The result is nested more than 1000 levels deep`, a deeper input is refused with
  400 (`props is nested more than 1000 levels deep`), and a run file holding a deeper value is
  skipped at start. Values some thousand levels deep overflowed the stack of the code that copies
  and writes them, and the run ended without a reason.
- **A start asks for its port first, and a failed start ends the process.** A port that is taken
  is found before anything is done to the data directory; a second start by mistake used to save
  the running server's runs as `SERVER_RESTARTED`, purge and seed before it failed. A data
  sub-directory the server cannot list or search refuses the start, with the directory and the
  permission it needs; it read as empty. Whatever refuses a start is logged as `Start failed: …`
  in `teebox.log` and on stderr, and the process ends with exit code 1 — it could stay behind,
  listening nowhere and still sweeping the data directory.
- **The admin UI stays behind its login when the roster cannot be told.** It is open without a
  login only when `users/` is there and holds no `users.json`. A `users/` closed to the server or
  gone (data directory moved, unmounted) read as "no roster" and opened the UI to everyone; it now
  keeps the login, and nobody can log in until it is back. A `users.json` that cannot be read,
  leads nowhere or does not parse is not replaced by the configured `adminUser` at start; a roster
  that reads as empty (`[]`, an empty file) is seeded as before.
- **The run page's refresh keeps the input card.** The page refreshes every five seconds; it now
  leaves the input it shows in place instead of reading and parsing an archived run's file each
  time.

## 1.44.0

**339 TeeBox tests (plus 26 admin UI script tests) green. Packaged with propertee2 0.47.0 at
`53b0c2cf19f6`.**

- **Embedded engine upgraded to propertee2 0.47.0** (no language change).
  - **Function calls nest 64 deep.** The call that would be the 65th is a runtime error at that
    call — `Function calls exceeded maximum depth (64). Check for a function that calls itself
    without end.` — which fails the run, or the thread inside `multi`. The engine had no limit: a
    function calling itself without end ran until the Java stack overflowed, and the run then
    failed with `Unknown error`; where each call lets another thread of the script run first, it
    went on growing on the server's heap instead, up to an `OutOfMemoryError`. A script that
    nests calls deeper than 64 on purpose now fails and has to be written as a loop.
  - **A Java Error in a `multi` thread is that thread's error.** `THUMBNAIL` inside `multi` on a
    server whose AWT could not start (below) left the run `COMPLETED` with the entry still
    `{"status": "running"}` and the stack trace on the server's stderr only. The entry is now
    `{"status": "error"}` with `Runtime Error: NoClassDefFoundError: Could not initialize class …`,
    the run's stderr has the `[THREAD ERROR]` line, and the run's thread list shows the thread as
    `ERROR`.
- **`THUMBNAIL` no longer depends on the `DISPLAY` of the shell that started the server.** TeeBox
  never set `java.awt.headless`, so the JDK decided it from `DISPLAY`: on a server started from a
  terminal with X forwarding whose display was gone, the first `THUMBNAIL` tried to open it and
  failed, and every later one failed with
  `Could not initialize class java.awt.GraphicsEnvironment$LocalGE` until the server was
  restarted without `DISPLAY`. `Thumbnailer` now sets `java.awt.headless=true` ahead of its first
  drawing call unless the property is given (`JAVA_OPTS`), which is left as it is.
- **A failed thread in a run's thread list always says why.** An error without a message (a Java
  `StackOverflowError`) is shown by its type (`RunManager.threadErrorMessage`); the reason was
  empty.

## 1.43.0

**333 TeeBox tests (plus 26 admin UI script tests) green. Packaged with propertee2 0.46.1 at
`a31dd82dd9bf`.**

- **Embedded engine upgraded to propertee2 0.46.1** (no language change). One cancel ends a run
  inside `multi ... limit K`: a worker waiting for its turn no longer runs its first statement —
  a `SLEEP`, a `SHELL` — after the cancel. Before, the run stayed `RUNNING` until every waiting
  worker had done that, or until a second cancel.
- **A cancel right after a submit cannot leave the run running.** `RunManager.cancelRun` took
  `Future.cancel(false)` returning true to mean the run had not started, but it is true for a task
  a worker has already begun as well: the cancel was accepted, the run went on, and it kept its
  pool slot (48 of 1,200 submit-then-cancel pairs in a test). The run's monitor now decides
  between the two — `RunRegistry.markCancelledIfQueued` and `markStarted` — so a queued run goes to
  the canceller or to the worker, never to both.
- **Ids are unique.** A run id was the submit time to the millisecond plus the low 16 bits of the
  nanosecond clock, which repeat: 8 threads drawing 200,000 ids got 32,658 duplicates, and a
  second run with a taken id replaced the first in the registry and in its file. The id is now
  the time, kept for reading, plus 48 random bits (`run-20261116-215350-155-fe81824c37a4`, 36
  characters; it was at most 28), and `RunRegistry` refuses an id that is taken while
  `RunManager` draws another. Debug session ids (64 random bits), the host instance id and the
  task id prefix are made the same way (`UniqueIds`). Ids of existing runs do not change;
  clients should treat a run id as an opaque string.
- **An archived run keeps its input.** Archiving erased a run's input `properties`, so an archived
  run could no longer be read with what it had been given. It now moves them from memory into the
  run's file (`runs/<runId>.json`), where they stay until purge: the run detail — the admin UI's
  run page and `GET /api/admin/runs/{runId}` — reads them from the file
  (`RunManager.getRunDetail`), while lists and status answer from memory with the input empty, so
  the heap an archived run holds is unchanged. `resultData` is kept in memory and on disk until
  purge, as before. Runs archived by an older version have no input to show, and a debug re-run
  of an archived run is still refused.
- **Text files are decoded whole.** Four readers decoded a file 4 KB at a time and broke every
  multi-byte character — Korean, for one — lying across a chunk boundary into U+FFFD:
  - `ScriptRegistry`: a script's source as the editor, `GET /api/publisher/scripts/{id}/content`,
    a debug session and a script duplicate see it, and as an importing run executes it (an
    entry script was read correctly); and `script.json`, where each registration or activation
    wrote the damaged version descriptions back.
  - `RunStore`: a run's file, read at startup.
  - `WebhookStore`: a delivery is read from its file before every attempt, so the payload was
    sent that way.
  - `UserStore`: `credentials.json`. Usernames made in the UI are ASCII; a hand-edited Korean
    username could lose its credential across a restart, and the next first login would then
    have set a new password for it.

  Data an older version already damaged is not repaired; searching `script-registry/` for U+FFFD
  finds it.
- **A bounded output tail does not start inside a character.** `readFileTail` (`UnixTaskRunner`,
  `ManagedTaskEngine`) starts where the byte budget puts it; what is left of a character cut
  there is skipped, as the engine's own task runner does, where it used to become U+FFFD at the
  head of the tail.

## 1.42.0

**319 TeeBox tests (plus 26 admin UI script tests) and 172 propertee-js tests green. Packaged
with propertee2 0.46.0 at `8a64574c8da2`.**

- **Embedded engine upgraded to propertee2 0.46.0** (spec v0.37.0, mildly breaking). Scripts get
  `on error do ... end`, one place to log, notify and report when a run stops, and `otherwise`,
  which says at the end of a statement what to use or do when a call's Result failed. `on` and
  `otherwise` are reserved words; a `return` whose value starts on a later line, and a `break` or
  `continue` without a loop in the same function body, are refused at load. Every runtime error
  has a position — a built-in's at its call — and the column counts from 1, in `errorMessage` too.
  A TeeBox builtin's error — `STREAM_FILE`'s, for a path that is not a string or not allowed — is a
  runtime error at its call too, so the handler runs; it ended the run past the handler before.
- **A failed run keeps its handler's value.** When the script's `on error` handler ran, the value
  it returned is the run's `resultData` (and `resultSummary`) beside `status: FAILED` and
  `errorMessage` (`RunRegistry.markFailed`, `ScriptExecutor.ExecutionResult.scriptFailed`). The
  error line is logged on the run's stderr before the handler's output.
- **The engine settles failed or cancelled.** A cancel or timeout asked for before the error makes
  the run `CANCELLED` and skips the handler, as the engine reports it; one asked for after the
  error ends the handler and the run stays `FAILED`, and its `SHELL` processes are killed as after
  a cancel. Before, a latched cancel turned any failure into `CANCELLED`.
- **Editor**: the pre-check — the inlined propertee-js bundle and `/admin/scripts/validate` —
  reports the load-time rules and counts columns from 1; the code editor highlights `on` and
  `otherwise`; the `FAIL` panel sample shows the new position.
- **Release artifacts**: `teeBoxZip` no longer copies the bundle zip into `./dist`; it stays in
  `build/distributions/`. A release commits the server and client jars only.

## 1.41.0

**315 TeeBox tests (plus 26 admin UI script tests) and 156 propertee-js tests green. Packaged
with propertee2 0.45.0 at `b9e71b2bbf2e`.**

- **Embedded engine upgraded to propertee2 0.45.0** (spec v0.36.0, breaking). Numbers are finite:
  decimal arithmetic past about 1.8 × 10³⁰⁸ fails the run with
  `Number overflow: the result is too large to represent` where it made `Infinity` — and
  `Infinity - Infinity` `NaN` — which the run then could not save as JSON. A host value holding
  Infinity or NaN is refused where it comes in. `SUM`, `MAX` and `MIN` take arrays (`MIN(prices)`),
  `MAX()`/`MIN([])` say `requires at least one number`, and a negative `SLEEP` is an error. The
  reference panel's `SUM`, `MAX`, `MIN` and `SLEEP` entries give the rules, the Infinity notes on
  `JSON_FORMAT`, `WRITE_JSON_FILE`, `HTTP_POST` and `HTTP` are gone, and the inlined browser bundle
  is refreshed from propertee-js. `ScriptExecutor`'s check of a result for Infinity or NaN stays as
  a guard.
- **Embedded engine upgraded to propertee2 0.44.0** (spec v0.35.0, mildly breaking). `JSON_PARSE`
  and `READ_JSON_FILE` give an error Result for a numeral too large to represent, naming where it
  is (`JSON_PARSE() value.rows.2.size is a number too large to represent`), where `1e999` came
  through as `Infinity` and failed only when the run wrote it back as JSON. JSON text is read as
  RFC 8259 writes it: a malformed number such as `1e` or `[1, 2e]`, a bad `\u` escape, or very deep
  nesting ended the run with a Java exception, and `01`, `.5`, Unicode spaces and raw control
  characters in a string were accepted; all are `Invalid JSON: …` error Results now, and nesting is
  at most 1000 levels. A loop that passes the iteration limit suggests `loop ... infinite do`, where
  it suggested `loop condition infinite do`. The reference panel's
  `JSON_PARSE` and `READ_JSON_FILE` entries give the rules, and the inlined browser bundle is
  refreshed from propertee-js.
- **Embedded engine upgraded to propertee2 0.43.0** (spec v0.34.0, breaking). `SUBSTRING` and
  `SLICE` refuse a start below 1, a negative length or count, and a fraction — a run stops at that
  line with `SUBSTRING() start must be an integer of 1 or more` (or `length`/`count … of 0 or
  more`) where `SUBSTRING("hello", 0, 3)` silently gave `"hel"`. An array or string index must be
  an integer too (`Array index must be an integer`), where `1.5` was cut to `1`, and a string index
  error says `String index …`. A position past the end still gives less. `RANDOM(min, max)` now
  gives every integer over a span past 2⁵³, where the whole range gave only odd numbers. The
  reference panel's `SUBSTRING` and `SLICE` entries give the new rules, and the inlined browser
  bundle is refreshed from propertee-js.
- **Embedded engine upgraded to propertee2 0.42.0** (spec v0.33.0). Integers run to
  ±9,007,199,254,740,991 instead of ±2,147,483,647, so a total of file sizes past 2 GiB can start
  from `0` and `1024 * 1024 * 1024 * 1024` is just 1 TiB; an overflow names the limit
  (`Integer overflow: the result is outside ±9,007,199,254,740,991`). `MILTIME()` and file sizes and
  times are integers, `RANDOM` takes integer bounds past 32 bits (it returned 2147483647 for them)
  and refuses a fractional bound (it cut it toward zero), and
  `SUBSTRING`/`SLICE` positions past 32 bits clamp instead of returning nothing. The reference panel's
  `RANDOM`, `MILTIME` and `FILE_INFO` entries say so, and the inlined browser bundle is refreshed from
  propertee-js.
- **Run inputs past 32 bits are integers.** A whole `props` number inside the new range — a size
  such as `3298534883328` — reaches the script as an integer, as the engine boxes it (an `Integer`
  within 32 bits, a `Long` beyond); one past the range stays a decimal, as `JSON_PARSE` reads it.
  Before, a whole number past 32 bits was a decimal.
- **`THUMBNAIL` sizes past 32 bits no longer wrap around.** A script's integer can now be a `Long`
  past 32 bits, whose `intValue()` wrapped — `THUMBNAIL(src, dst, 4294967297)` made a 1-pixel
  thumbnail and `3000000000` failed as below 1. The size now saturates, so such a bound leaves the
  image at its own size.
- **A result's integers past 32 bits are written as integers.** They were decimals, which the API
  wrote in exponent form — a run returning `MILTIME()` gave `1.792834328647E12`; now it gives
  `1792834328647`.
- **Embedded engine upgraded to propertee2 0.41.0** (spec v0.32.0). `JSON_FORMAT`,
  `WRITE_JSON_FILE` and an HTTP request body that is not a string now fail the run on Infinity,
  -Infinity or NaN, with an error that names the first one and where it is —
  `JSON_FORMAT() value.rows.2.rate is Infinity, which JSON cannot represent` — where 1.40.0 wrote
  the tokens `Infinity` and `NaN`, which no JSON reader accepts (not even `READ_JSON_FILE`).
  `WRITE_JSON_FILE` then writes nothing, and the request is not sent. The editor's reference panel
  says so under `JSON_FORMAT`, `WRITE_JSON_FILE`, `HTTP_POST` and `HTTP`, and the inlined browser
  bundle is refreshed from propertee-js.
- **A run whose result holds Infinity or NaN now fails cleanly.** JSON has no form for these
  numbers, which arithmetic past the double range produces — `return TO_NUMBER("1e308") * 10`, or
  `CEIL(TO_NUMBER("1.7976931348623157e308"), -308)` since 1.39.0. Such a result used to fail
  every save:
  - the run read `FAILED` in memory with the number still attached;
  - its file stayed `RUNNING`;
  - `GET /api/client/runs/{id}/result` answered 400 with Gson's message.

  `ScriptExecutor` now checks the result before it is kept, with the engine's
  `TeeFormat.firstNonFinite`. The run ends `FAILED` with an error that names the number and where
  it is — `The result contains NaN at result.list.2, which JSON cannot represent` — and the failure
  is saved and served like any other.
- **A failed or cancelled run keeps no result.** `markFailed` and `markCancelled` clear it, so a
  failure or cancel recorded after a completion that could not be saved is itself saved instead of
  failing the same way.
- **Run inputs past the range of numbers are refused.** A submitted `props` value such as `1e999`
  reads as Infinity, so the run could not be saved: the client got Gson's message
  (`-Infinity is not a valid double value as per JSON specification…`) while the run stayed
  `QUEUED` in memory and a partial `.json.tmp` stayed in the runs directory. The request now
  answers 400 before a run exists — `props.x.2 is -Infinity (a number out of range), which JSON
  cannot represent` — and as a backstop a run that cannot be saved is not registered, and a failed
  save leaves no partial file.

## 1.40.0

**309 TeeBox tests (plus 26 admin UI script tests) and 148 propertee-js tests green. Packaged
with propertee2 0.40.0 at `5bfc623bbee0`.**

- **Embedded engine upgraded to propertee2 0.40.0** (spec v0.31.0). **Breaking:** the
  Python-style `{:spec}` placeholders of `FORMAT` and `PRINTF` (1.39.0) are replaced by number
  patterns drawn as in a spreadsheet — `{0.00}` for two decimals, `{#,##0}` for thousands
  separators, `{000}` for zero padding, `{0.0%}` for a percentage — and a 1.39.0-style placeholder
  such as `{:.2f}` now fails the run with `FORMAT() invalid format: {:.2f}` instead of printing
  something else. The new `TEXT(n, pattern)` writes one number that way, and `ALIGN_LEFT`, `ALIGN_RIGHT` and
  `ALIGN_CENTER(value, width)` pad text with spaces to a width counted in screen columns, a Hangul
  syllable taking two. The editor's built-in panel documents the new functions with their sample
  outputs, the highlighter knows them, and the inlined browser bundle is refreshed from
  propertee-js, so the editor's pre-check does not report them as unknown functions. The server
  test reads `PRINTF` lines with patterns and aligned Hangul back from a run's stdout. The run
  output view's monospace fonts have no Hangul, so in the browser a Hangul column may still not
  line up exactly; a terminal or a CJK monospace font shows it aligned.

## 1.39.0

**309 TeeBox tests (plus 26 admin UI script tests) and 145 propertee-js tests green. Packaged
with propertee2 0.39.0 at `10648540d6b3`.**

- **Embedded engine upgraded to propertee2 0.39.0** (spec v0.30.0): `ROUND`, `FLOOR` and `CEIL`
  take an optional number of decimal places — `ROUND(3.48, 1)` is `3.5`, where the second argument
  used to be dropped — and the new `TRUNC(n, [digits])` rounds toward zero. They round the digits
  `PRINT` shows, so `FLOOR(0.29, 2)` is `0.29`. The new `FORMAT(format, values...)` builds text from
  `{}` and `{:spec}` placeholders (alignment, width, zero padding, thousands separators, `{:.2f}`),
  and `PRINTF(format, values...)` prints it as one line of the run's stdout. **Breaking:** `ROUND`
  sends a tie away from zero, so `ROUND(-2.5)` is `-3` where it was `-2`; positive values round as
  before. The editor's built-in panel documents the four functions with their sample outputs, the
  highlighter knows `TRUNC`, `FORMAT` and `PRINTF`, and the inlined browser bundle is refreshed
  byte-for-byte from propertee-js `ba07e1c`, so the editor's pre-check does not report them as
  unknown functions. A server test reads a `PRINTF` line back from a run's stdout.

## 1.38.0

- **Embedded engine upgraded to propertee2 0.38.0** (spec v0.29.0): `REGEX_FIND` returns its first
  match as a match object `{match, position, groups, named}` instead of `[fullMatch, group1, …]` —
  `groups.N` is group N, `position` is 1-based, and `named` holds the named groups by name — and
  the new `REGEX_FIND_ALL` returns every match, left to right and without overlap, as an array of
  such objects. **Breaking** for a script written against 1.37.0 that indexes the old array:
  `res.1` becomes `res.match` and group N `res.groups.N`, and the old `res.2` now fails with
  `Property '2' does not exist`. The editor's built-in panel documents both (with their sample
  outputs), the highlighter knows `REGEX_FIND_ALL`, and the inlined browser bundle is refreshed
  byte-for-byte from propertee-js `fe706e2`, so the editor's pre-check no longer reports
  `REGEX_FIND_ALL` as an unknown function. A server test returns match objects through a run's
  result.
- The built-in function panel in the script editor shows each sample's **output** under the
  sample — what the sample prints when run on TeeBox (the engine's own messages, so `FAIL`
  shows the Java JSON parser's text). An output that changes from run to run (`RANDOM`,
  `MILTIME`, `DATE`, `TIME`) is marked *varies per run*; one that depends on the server or its
  files (`ENV`, `SHELL_CTX`, the HTTP built-ins with their placeholder URLs, `STREAM_FILE`,
  `THUMBNAIL`) is marked *example*. File samples assume their directory (`/d`) exists.

**308 TeeBox tests (plus 26 admin UI script tests) and 138 propertee-js tests green. Packaged
with propertee2 0.38.0 at `d71fc91809f8`.**

## 1.37.0

- **Embedded engine upgraded to propertee2 0.37.0** (spec v0.28.0): `LIST_DIR_NAMES` returns
  each entry's name and type — `{name, type}` objects, sorted by name — instead of the names
  alone. Links are still not followed: every link is `"link"`, whatever it points to, so a large
  directory of links still lists without touching what the links point to. **Breaking** for a
  script written against 1.36.0 that used an element as a name: use `entry.name`. A directory
  whose entries cannot be examined (read but not execute permission) is now an error Result, as
  it is for `LIST_DIR`. The built-in reference panel entry follows; the inlined browser bundle is
  unchanged, since the JS runtime only stubs the file built-ins. The server test now also lists a
  link to a file, which `LIST_DIR` reports as the file and `LIST_DIR_NAMES` as a `"link"`.

**307 TeeBox tests (plus 26 admin UI script tests) and 133 propertee-js tests green. Packaged
with propertee2 0.37.0 at `899fafb66931`.**

## 1.36.0

- Add a **Default (JSON)** field to the Inputs editor's named-field table. Blank removes the
  default; JSON strings (including `""`), numbers, booleans, `null`, arrays and objects are
  preserved through Save, Save inputs and Save as new version. High-precision values stay in
  the advanced JSON editor to avoid rounding. Invalid JSON blocks saving at once but is reported
  when the field loses focus or a save is attempted, not while a value is still being typed. A
  default whose JSON type differs from the declared `type` shows a non-blocking hint, such as
  quoting `123` for a string input or unquoting `"5"` for a number. Defaults remain descriptive
  metadata: this does not fill Run/Debug Props or change execution behavior.
- Tidy the Inputs card. **Add parameter** (formerly Add input) and **Save inputs** are now the
  same size on one row, with Save inputs right-aligned. The **Remove definition** button is gone:
  removing the last parameter removes the definition unless JSON Schema gives it other keywords,
  and clearing the JSON Schema text still removes it. The help paragraphs became tooltips plus one
  note that runs do not check Required or fill in defaults. The JSON Schema and run-version input
  summaries use the small style of Output Capture Rule.
- Fix Enter in a Version Source text field (Description, Debug Props, Output Capture Rule)
  submitting **Save inputs** since 1.35.0: the Inputs card's button became the form's default
  button, so Enter saved only the input definition and reloaded the page, discarding unsaved
  source edits. Enter no longer submits from these fields; in Debug Props it runs Debug, as
  before 1.35.0.
- Build: `check` (and so `build`) now runs the admin UI script tests in `src/test/js` through the
  new `jsTest` task (Node 18+, no npm install); it is skipped with a warning when `node` is not
  on PATH.
- Fix retention settings in `teebox.properties` being silently ignored: run/task archive and
  purge ages, `maintenanceIntervalMs`, and `scriptRetentionMs` now flow through `TeeBoxConfig`
  into each server instance, including startup maintenance. Nonblank JVM `-D` values still take
  precedence; defaults remain 24h to archive, 7d to purge, and 1m between sweeps. Resolved values
  are logged at startup. Invalid/overflowing durations and non-positive maintenance intervals
  reject startup before any archival instead of silently falling back to shorter defaults.
  Negative retention disables the corresponding action (including soft-deleted script purge).
  Restart to apply changes; previously discarded input properties cannot be restored by this fix.
- Keep webhook delivery tombstones indefinitely when run archival or purge is disabled, and
  saturate the retention safety-margin calculation at `Long.MAX_VALUE` to prevent overflow.
  Finite retention uses the longer of the run archive/purge ages plus the greater of 24h and
  twice the maintenance interval (both multiplication and addition saturate), covering a late
  archive threshold and the normal scheduling delay of separate archive/purge sweeps. This avoids
  premature tombstone expiry and restart re-enqueue under these settings, without guaranteeing
  against unbounded maintenance failures or delays. Clarify that disabling archival prevents
  unarchived runs/tasks from reaching purge, while already archived records can still be purged.
- Invalid `runTimeoutMs` and `debugIdleTimeoutMs` values now reject startup with the setting
  name, like the retention durations, instead of a bare number-format error.
- **Embedded engine upgraded to propertee2 0.36.0** (spec v0.27.0): `LIST_DIR` no longer fails
  as a whole on a link that cannot be followed — its target is missing or inaccessible, or links
  loop. Such a link is listed as type `"link"` with size 0; TeeBox used to list it as an empty
  `"file"`, so a script could not tell it from a real empty file. `LIST_DIR(path, pattern)` keeps
  only the entries whose names match a glob (`*`, `?`, `[...]`, `[!...]`, `{a,b}`), and the new
  **`LIST_DIR_NAMES(path, [pattern])`** returns the names alone without examining each entry,
  which is much faster on a large directory of links. TeeBox's `PlatformProvider` now lists the
  same way as the CLI, which also changes two other results: a directory's `size` is 0 instead of
  its on-disk size, and an unreadable directory is an error Result instead of an empty listing.
  A missing directory reports `No such file or directory: <path>` (it said `Not a directory`).
  No TeeBox-side code changed: `TeeBoxPlatformProvider` inherits the engine's default provider.
  The editor follows: the server lint and the injected `PT_KNOWN` set pick up `LIST_DIR_NAMES`
  from the runtime, the inlined browser bundle is refreshed byte-for-byte from propertee-js `b89c488`
  (its client-side check knows the name), and the syntax highlighter and built-in reference panel gain
  the new entries. The detail-page test guards all three, and a server test lists a directory
  with a broken link, patterns and a missing path through a run.

**307 TeeBox tests (plus 26 admin UI script tests) and 133 propertee-js tests green. Packaged
with propertee2 0.36.0 at `f72f38fa18aa`.**

## 1.35.0

- Add per-version input definitions (`inputSchema`) persisted with script metadata and copied on
  duplication. The Inputs editor supports named fields and full JSON editing; Save and Save as
  new version carry the definition, while Save inputs updates metadata alone. Monitor/non-owner
  views remain read-only. Run Props shows the selected version's definition; Debug Props shows
  the editor's input fields.
- Add the client-token script catalog and version input lookup, plus publisher GET/PUT/DELETE for
  existing definitions and an optional `inputSchema` on version registration. Both Java clients
  expose input APIs; the standalone client can publish source and schema together. Definitions
  are descriptive only: existing execution is unchanged, with no required/type enforcement or
  automatic defaults. Undefined and an explicit empty schema remain distinct; nested null values
  and numeric precision survive persistence and API serialization.
- **Embedded engine upgraded to propertee2 0.35.0** (spec v0.26.0): scripts gain
  **`FILE_LINES(path)`**, the lines of a file as an ordinary array that the engine reads as the
  array is used — `loop line in FILE_LINES(path) do` streams the file keeping only the current
  line, `LEN` counts without keeping, a copy shares the recipe, and using the array as a whole (an
  element, `SLICE`, `SORT`, `PRINT`, a run result) reads it in full, refused above 64 MB with a
  message that points at the loop. The array is the file as it was at the call: lines appended
  later are not part of it, and a file truncated, rewritten or deleted since fails the next read
  ("call `FILE_LINES()` again"). A missing or unreadable file is a runtime error at the call, not
  a Result. A million lines stream in 0.65 s where the `READ_LINES` window idiom took 19.6 s; ten
  million lines (495 MB) run in a 32 MB heap. No TeeBox-side change was needed: the reads go
  through the engine's `PlatformProvider`, which `TeeBoxPlatformProvider` leaves at the host
  default; every read releases the cooperative baton, so a worker's `LEN` over a huge file no
  longer stalls the monitor; a run's result — the explicit return, or the final `result` global
  that `ScriptExecutor` deep-copies — arrives as a plain array; and a debugger pause displays the
  value by reading it (above the limit it shows as `[lines of 'path']`). The editor follows: the
  server lint and the injected `PT_KNOWN` set enumerate `FILE_LINES` from the runtime
  automatically, the inlined browser bundle is refreshed byte-for-byte from propertee-js `29580b2`
  (its client-side check knows the name; the Node runtime itself has no file access, so the stub
  there is a runtime error), and the syntax highlighter + built-in reference panel gained the
  entry, with `READ_FILE`'s entry pointing at it for large files (ported verbatim from the
  playground). The detail-page test guards all three, and a server test runs `FILE_LINES`
  through a run both as a returned value and as the `result` global.

**284 TeeBox tests and 133 propertee-js tests green. Packaged with propertee2 0.35.0 at
`e76ad86d0b5c`.**

## 1.34.1

- **Embedded engine upgraded to propertee2 0.34.0** — no change for scripts, runs, or the TeeBox
  API. That release changes the engine's own CLI and REPL (`--result-only` prints a script's
  result; the REPL's `:load` loads without running), which TeeBox does not embed, and adds the
  host-side `Engine.execute(...)` / `Engine.Outcome`, which TeeBox does not call: its executor
  already reports a run's result by the same rule (the top-level return value, else the final
  `result` global, else `{}`).
- Refresh the embedded propertee-js browser bundle byte-for-byte from upstream `f0e1423`. The only
  change is the visitor's new `scriptResult()` (behind propertee-js's own `--result-only`); the
  editor's client-side syntax check is unaffected.

**276 TeeBox tests and 132 propertee-js tests green. Packaged with propertee2 0.34.0 at
`567419cc74e5`.**

## 1.34.0

- **Embedded engine upgraded to propertee2 0.33.0** (spec v0.25.0): `TO_NUMBER` reads exactly a
  decimal numeral — an optional sign, digits with an optional fraction (`.5` and `5.` included), an
  optional exponent — and ignores only the six `TRIM` whitespace characters around it. Mildly
  breaking: forms the previous engine's Java parsers also accepted are runtime errors now — type
  suffixes (`"1f"`, `"1.5d"`), hexadecimal floating point (`"0x1p3"`), `"NaN"`, `"Infinity"`,
  non-ASCII digits (`"１２"`), and the other C0 control characters around a numeral. A numeral too
  large to represent fails with `TO_NUMBER() value out of range: '1e999'` instead of becoming an
  infinity that `JSON_FORMAT` wrote as the invalid JSON token `Infinity`. Hexadecimal strings
  (`"0x10"`) stay errors, and the conversion error now reads
  `TO_NUMBER() cannot convert 'x' to number` (was `Cannot convert 'x' to number`). The editor
  follows: the inlined browser bundle is refreshed byte-for-byte from propertee-js `11d5b95`, and
  the reference panel's `TO_NUMBER` entry is ported verbatim from the playground. The detail-page
  test guards both.

**276 TeeBox tests and 131 propertee-js tests green. Packaged with propertee2 0.33.0 at
`4df33661e53d`.**

## 1.33.0

- **Embedded engine upgraded to propertee2 0.32.0** (spec v0.24.0): scripts gain **`WORDS(s)`**,
  the whitespace-separated words of `s` — never an empty string, unlike `SPLIT(s, " ")`, which
  keeps every empty field (`WORDS("    test 1  2")` → `["test", "1", "2"]`; empty or
  all-whitespace input → `[]`). Two mildly breaking corners come with it: whitespace for `TRIM` and
  `WORDS` is exactly six ASCII characters (space, `\t`, `\n`, `\r`, vertical tab, form feed), so
  `TRIM` no longer strips the other C0 control characters U+0000–U+0008 / U+000E–U+001F; and
  `SPLIT(s, "")` is a runtime error (`SPLIT() requires a non-empty delimiter`) instead of returning
  the characters plus a trailing `""` — use `CHARS(s)`. The editor picks `WORDS` up across all three
  layers: the server lint and the injected `PT_KNOWN` set enumerate it from the runtime
  automatically, the inlined browser bundle is refreshed byte-for-byte from propertee-js `75b71a9`,
  and the syntax highlighter + built-in reference panel gained its entry, with the `TRIM`/`SPLIT`
  entries updated (ported verbatim from the playground). The detail-page test guards all three.
- The built-in reference panel now documents the array form `CONTAINS(arr, item)` (spec v0.15.0,
  membership by `==`), which an earlier catalog sync had missed; the entry is verbatim with the
  playground again.

**276 TeeBox tests and 128 propertee-js tests green. Packaged with propertee2 0.32.0 at
`3bcfd2e661c8`.**

## 1.32.0

- The admin session cookie is now instance-specific (`teebox-session-<id>`), so two TeeBox
  instances on the same host no longer share one login. Browsers scope cookies by host and path
  but **not** port, so both instances previously set the same `teebox-session` cookie and switching
  between them logged you out. The id defaults to the bound port (distinct ports fix it with no
  configuration); set `propertee.teebox.instanceId` only when instances share a host and a port
  (e.g. behind a reverse proxy). Both cookies coexist in the browser and each server reads only its
  own name. Existing sessions require one re-login after upgrade.

**276 TeeBox tests green. Packaged with propertee2 0.31.0 at `48fa513f7060`.**

## 1.31.0

- Follow the active debug frame across import boundaries. Step In now switches the shared source
  editor, current-line marker, locals/globals, and call stack to the imported module's immutable
  launch snapshot; imported source remains read-only with entry-only breakpoints, and Step Out or
  Restart restores the operator's editable entry buffer.

**275 TeeBox tests green. Packaged with propertee2 0.31.0 at `48fa513f7060`.**

## 1.30.1

- Refresh the embedded propertee-js browser bundle from upstream `a3e2ccf`, so the script editor's
  client-side syntax check recognizes spec v0.23.0 imports and zero-argument qualified calls such as
  `alias::init()` instead of rejecting the closing parenthesis. Add a bundle-level regression guard.

**274 TeeBox tests and 126 propertee-js tests green. Packaged with propertee2 0.31.0 at
`48fa513f7060`.**

## 1.30.0

- Let roster admins transfer a script to another registered owner from the script detail page.
  The server rechecks the admin role and target roster membership, persists the owner atomically,
  and applies the new ownership permissions immediately.

**274 TeeBox tests green. Packaged with propertee2 0.31.0 at `48fa513f7060`.**

## 1.29.1

- Complete the two Java `TeeBoxClient` alias surfaces: `addScriptVersionWithAlias(...)` can update
  the script-level alias while adding an auto-assigned or explicit version, and alias-aware
  register/add overloads can carry `outputRules` in the same request.

**273 TeeBox tests green. Packaged with propertee2 0.31.0 at `48fa513f7060`.**

## 1.29.0

ProperTee imports and canonical numeric script versions, on propertee2 0.30.0:

- Module ids map directly to TeeBox `scriptId`s. An unversioned import pins the active version;
  a final numeric segment pins that exact version. Imported source is resolved as one immutable
  snapshot before entry execution.
- Run status, summary, and result JSON now include `imports[]` with the exact `scriptId`, numeric
  `version`, and SHA-256 used by the run. Debug snapshots carry imported frame/call-site source ids.
- Script versions are canonical positive integers only. Blank versions are auto-numbered with a
  persistent high-water mark, so deleting a version never reuses its number. Legacy labels such as
  `v1` require manual migration and cannot be registered or executed.
- Imported scripts expose root functions only, keep private globals, cannot recursively import,
  and follow the engine's worker snapshot/purity and monitor-debug exclusion contracts.

**273 TeeBox tests green, including registry resolution, version allocation, import execution, and
run dependency metadata.**

## 1.28.0

Debugger access control by role/ownership, plus script-level display aliases:

- Replaced per-version labels with an optional script-level `alias`. Publisher/admin registration,
  settings, duplication, persistence, API responses, the standalone client, and Scripts UI now
  share the alias; legacy `labels` input remains accepted as an ignored compatibility field.
- Added the read-only `monitor` admin-UI role: monitors can inspect ordinary scripts and Runs/Tasks
  across owners, but cannot mutate/execute resources or view Debug UI, sessions, or debug-origin
  Runs/Tasks. Regular `user` accounts can now debug their owned Version Source and their own
  UI-submitted Runs; every debug-session route reapplies the same ownership check.
- Runs persisted before the origin field existed are treated as API-origin Runs consistently in
  filtering, UI labels, and API responses, so the default API checkbox no longer hides history.

## 1.27.0

Editable debugger sessions and automatic step-return inspection, on the propertee2 0.29.0 engine:

- **Runs Origin is now a multi-select checkbox filter.** API remains checked by default, while UI
  and Debug can be independently added or removed; selected origins are combined as a union and
  clearing every checkbox shows no rows. The admin fragment/API origin filter accepts the backward-
  compatible single value or a comma-separated list such as `origin=api,ui`.
- **Debug source can be edited between executions.** Opening a Run debugger and pressing Restart
  no longer show browser confirmation popups. The debug-session header warning and redundant
  Paused Statement card are also removed, along with the top Paused At field and Open Script
  Editor action. The session summary now contains only Source and Debug Run; Execution Source has
  no explanatory or Current breakpoints rows, leaving the full-line editor marker and gutter as
  the compact debugging surface. The session editor is writable while PAUSED or ENDED and locked
  while RUNNING (including the resume/restart transition); Restart sends and validates its current
  buffer, then executes that unsaved snapshot at the entry pause without changing the registered
  script version. Retained and script-editor/transient sessions share this behavior and keep their
  existing Props and breakpoints. A changed-source Restart submitted against a RUNNING session is
  rejected, and invalid source is rejected before the existing paused/ended session is stopped.
- **Function return values appear automatically after stepping (propertee2 0.29.0).** TeeBox
  carries `DebugFrame.returns()` into each pause snapshot and shows its chronological
  `(return) function = value` entries in a transient Function Returns section above Locals.
  The same path handles main and `multi` worker frames; DEBUG_STATEMENT/BREAKPOINT stops and
  steps that crossed no return keep the section hidden. The logical-thread table remains a
  lifecycle view instead of sourcing completed worker results through `RunThreadInfo`.

## 1.26.0

The debug workbench release — playground-grade debugging in the admin UI, on the
propertee2 0.28.0 engine (spec v0.22.0 worker-thread debugging):

- **Debugger now follows `multi` worker frames (propertee2 0.28.0).** Breakpoints and explicit
  `debug` statements inside worker functions pause with their logical `threadId`/`threadName`,
  worker-scoped stepping, locals, globals, and call stack. The status API also carries the Run's
  complete logical-thread lifecycle list and marks the one currently inspectable frame; the UI
  shows that list beside Variables and includes thread identity in its pause key, so two workers
  stopping on the same source line remain distinct. Monitor bodies remain intentionally excluded.
- **Debugger Globals now includes `_PROPS`.** propertee2 stores host properties outside its
  ordinary globals map, so `DebugFrame.globals()` omitted `_PROPS` even though scripts and eval
  could read it. TeeBox now reconstructs the launch value from the session's immutable input
  snapshot; if script/eval code shadows `_PROPS`, the live frame value takes precedence.
- **Scripts can be debugged directly from Version Source.** The admin-only Debug action and its
  dedicated Debug Props JSON field live with the editor, removing ambiguity with ordinary Run.
  It captures the currently edited source (including unsaved changes) and Debug Props, then pauses
  at entry (debug remains timeout-exempt). Versionless script shells use an unwritten synthetic
  draft context. These sessions have no parent Run: their
  temporary Run is never persisted or included in Runs list/count results, and its Task rows are
  removed after the session captures terminal output/error/result. Restart replays the same
  captured source and Props with a fresh temporary Run; the final console remains viewable for the
  normal ended-session retention window without creating execution history.
- **Current and error highlighting now covers the complete editor row.** The yellow paused line and
  red positioned-error line remain marked in the gutter and now extend across the code area. The
  row marker existed previously but its show path assigned an empty inline `display`, which simply
  exposed the stylesheet's `display:none` default again; active markers now explicitly use
  `display:block`. The marker remains between syntax and input, preserving caret/selection behavior.
- **Debug Output is now script-focused like the ProperTee playground.** Per-pause statements,
  generic session-end lines, restart progress, and successful no-result command acknowledgements
  no longer pollute Output. It contains the script's stdout, `[ERROR]` stderr, retained-tail gap
  notices, explicit eval input/results, actionable command errors/timeouts, and only the essential
  terminal message (`Runtime Error` or `Execution stopped`; successful completion is silent).
- **Debug sessions can restart in place.** Restart stops the current attempt, preserves live
  breakpoints, resets the same canonical debug Run, opens a fresh console session/source snapshot,
  and pauses at entry again. On terminalization the red editor marker now moves to the current
  attempt's positioned failure; successful or stopped attempts clear it instead of retaining the
  source Run's old error line.
- **The debug workspace now follows the ProperTee playground layout.** Output is attached directly
  below the source editor, with Continue, Step Over/In/Out, and Stop in its header. The workspace
  is split vertically into Output and Variables (Locals/Globals), collapsing to rows on narrow
  screens. Output now includes the debug Run's bounded stdout/stderr stream plus explicit eval
  results and essential errors; retained-tail gaps are identified without re-fetching or
  duplicating lines.
- **The debug console now embeds the same ProperTee source editor used by script versions.** The
  session's execution source is syntax-highlighted and read-only, the current paused line is
  highlighted in place, and clicking a gutter line toggles a live breakpoint just like the
  ProperTee playground. Breakpoint updates are serialized so rapid clicks cannot be overwritten
  by an older response or the one-second state poll.
- **Debug runs now start paused at the script entry point, before executing the first statement.**
  Step/Continue controls release that initial stop, matching the playground's debug-start flow.
  A positioned source failure is a separate red line marker rather than an implicit breakpoint;
  CANCELLED/COMPLETED or unpositioned failures show no red marker. The private one-shot entry
  breakpoint never appears in the user's breakpoint list and is removed at the first pause. The
  editor and engine share one launch-time source snapshot, so concurrently editing that script
  version cannot move an active session's entry/breakpoint mapping.
- **Live debug sessions are re-enterable after navigating away.** Admin navigation now has a
  Debug page listing retained sessions with Resume/View actions, and both the source Run and its
  debug Run show a direct Resume Debug link while the session is active.
- **The Runs page can filter by origin and now defaults to API runs.** Operators can switch among
  API, UI, Debug, and All while combining the origin with status, instant, search, and pagination;
  the admin JSON list accepts the same optional `origin=api|ui|debug` filter.
- **Each source Run now has one reusable debug Run.** Repeated UI/API opens while debugging return
  the same live session (additional requested breakpoints are merged). After that session ends, a
  later re-run opens a new console session but fully resets and executes the same debug `runId`:
  lifecycle/result/log/thread state is cleared, and old run-owned tasks are terminated and removed
  before the next attempt, so execution history cannot bleed into the reused Run record.

## 1.25.3

Third review round on the debug feature — honest command outcomes:

- **A never-executed command can no longer report success.** A resume command drained at
  session end (e.g. the duplicate Continue queued during the run's LAST pause) used to return
  `accepted=true`. Commands now carry an explicit rejected state: stale-pause refusals and
  session-end drains both return `accepted=false` with the reason for every command kind, and
  the by-id outcome (`GET .../command/{id}`) marks them `rejected`.
- **A mistyped `generation` field is a 400, not a silent unpin.** `"generation":"3"` (or a
  non-integral number) used to be treated as "unspecified", quietly disabling the stale-frame
  protection the client asked for. Present-but-invalid now rejects; absent or JSON null stays
  "unpinned".
- **The console polls every timed-out command, not just evals.** A Continue/Step queued behind
  a long eval can time out too; any `timedOut` response with a `commandId` is now polled to its
  final outcome in the console log.

## 1.25.2

Second review round on the debug feature — command/state atomicity and console result polling:

- **Command handling and session state transitions now serialize on one monitor.** The 1.25.1
  generation guard still left a window: a command could pass the PAUSED check, stall, and
  enqueue after the session resumed — landing in a drained (ended) queue where nothing would
  ever answer it, or capturing a different pause's generation than the one it checked. Now
  `command()`'s state check + generation capture + enqueue, the handler's pause/resume
  transitions, and `finalizeSession`'s ENDED+drain all take the session monitor, so a command
  is enqueued if and only if the pause it validated is still current, and never after the final
  drain (`wakeForCancel` is guarded the same way).
- **Clients can pin a command to the pause they saw.** The status payload now carries
  `pauseGeneration`; sending it back as the command's optional `generation` field makes the
  server refuse (409) when the session has since paused somewhere else — a remote caller never
  acts on a frame it never looked at. The console sends it automatically with every
  continue/step/eval.
- **The console now shows long-eval outcomes.** The session-authed
  `GET /admin/debug/{sid}/command/{commandId}` route mirrors the API one, and the debug page
  polls it whenever a command reports `timedOut` — the final return value or error of a
  long-running eval reaches the browser instead of stopping at "still evaluating". The command
  wait is tunable (`-Dpropertee.teebox.debugCommandWaitMs`, default 15s), and the real timeout
  path is now exercised by test end-to-end.

## 1.25.1

Review hardening of the 1.25.0 debug feature — three fixes plus one documented decision:

- **Documented decision: a debug re-run executes the CURRENT content of the recorded script
  version.** Editing the version after the failure and then re-debugging is a supported
  workflow, not a fidelity bug (user decision; the eventual goal is editing the source from
  within a debug session and re-running). Consequence: the failing-line auto breakpoint assumes
  the text hasn't moved. Stated in the UI (confirm dialog + console banner) and pinned by test.
  The related real race IS fixed: the source run's properties/settings are now copied under the
  same monitor as the archive check, so the maintenance archiver can no longer clear the
  properties between check and copy (which would have replayed empty inputs).
- **Duplicate/stale commands can no longer consume a later pause.** Every pause bumps a
  generation; a command carries the generation it was issued against, and the handler refuses
  (as `conflict`) any non-quit command from an earlier pause — a double-sent Continue no longer
  skips the next breakpoint, and a retried eval cannot run in the wrong frame. Every command
  response now carries a `commandId`; a command whose 15s wait timed out stays queued and its
  outcome is queryable via `GET /api/admin/debug/{sid}/command/{commandId}` instead of being
  retried (double-executed). The console UI also disables the resume buttons the moment one is
  clicked.
- **open/shutdown race closed.** The shutdown flag flip + debug-executor close now serialize
  with `open()`'s prepare+submit under the same lock, and a submit that still loses the race
  terminalizes its already-registered run (CANCELLED) instead of leaving it QUEUED forever.
- **Malformed debug requests are 400s, never "no body".** The open endpoint used to swallow any
  body error (broken JSON, wrong `breakpoints` type, oversize) and proceed to execute the
  script; now only a genuinely empty body means "auto breakpoint only". Breakpoint lists reject
  non-numeric elements outright (a malformed list must not half-apply), and malformed JSON on
  any debug endpoint (and `parseJsonBody` users generally) is a 400 rather than a 500.

## 1.25.0

- **Interactive debug re-runs of finished runs** (requires the propertee2 0.26.0 engine — its
  new v1-façade debug hooks). A terminal run — typically a FAILED one — can be re-executed
  under the engine debugger: **Debug Re-run** on the run detail page (admins only; eval is code
  execution) opens a live console at `/admin/debug/{sessionId}` with pause state, the paused
  statement + call stack, locals/globals, an eval console (read AND write the paused scope),
  step over/in/out, continue, quit, and live line breakpoints. When the source run failed with
  a positioned error, a breakpoint is pre-set on the failing line, so the session pauses just
  before the statement that failed — with the exact input properties and script **version** of
  the original run.
- **`DebugSessionManager` — separate from the run pool by design.** A paused session holds its
  engine fiber frozen for as long as the operator thinks, so debug runs execute on a small
  dedicated executor (`propertee.teebox.debugMaxSessions`, default 2; opening beyond the cap is
  rejected) and never occupy production `maxRuns` slots. Debug runs are exempt from the run
  execution timeout and per-script concurrency; abandonment is handled by an idle sweep instead
  (`propertee.teebox.debugIdleTimeoutMs`, default 30m — any API touch, status polling included,
  keeps a session alive). Ending a session — quit, admin cancel of the debug run, idle sweep,
  shutdown — lands as **CANCELLED, never FAILED** (the engine's `DebugQuit` is mapped like an
  abort; a paused run is additionally woken via the session's command queue, since an engine
  abort alone cannot unwind a fiber parked in the debug handler).
- **JSON API** (admin token): `POST /api/admin/runs/{runId}/debug` (optional
  `{"breakpoints":[..]}`) → session; `GET /api/admin/debug[/{sessionId}]`;
  `POST /api/admin/debug/{sessionId}/command` (`continue` / `stepOver` / `stepIn` / `stepOut` /
  `eval` + `source` / `quit`); `PUT /api/admin/debug/{sessionId}/breakpoints`. Runs record
  `debug`/`debugOf`/origin `"debug"`, and the run detail page links the lineage both ways.
- Guards: only terminal, non-archived source runs (archiving drops the input properties, so a
  faithful re-run is impossible); a debug re-run **re-executes side effects** (SHELL/HTTP/file
  writes) — the UI says so before opening a session. Known limit (engine): breaks fire on the
  main thread only — `thread` worker and `monitor` bodies do not pause.

## 1.24.0

- **Regular-user (`user` role) permissions tightened for runs, with a run origin identifier.**
  Every run now records **`origin`**: `"ui"` (submitted from the TeeBox admin UI) or `"api"`
  (external client API); runs persisted before the field read back null and are treated like
  external. Kill-tasks / Cancel in the admin UI now require, for a regular user, that the run
  is **their own UI submission** (`origin == "ui"` and `submittedBy` == their username) — an
  API-submitted run is admin-only in the UI even when it executes the user's own script (the
  previous rule keyed on script ownership, which let a user kill external callers' runs). The
  runs list shows a `ui`/`api` tag next to the submitter, the run detail page gains an Origin
  field, and the run status/summary/result payloads carry `origin` alongside `submittedBy`.
  Already enforced and unchanged: system functions (shutdown, user management) are admin-only,
  and running/editing/deleting another user's script is denied by ownership. `/api/*` stays
  token-gated and unrestricted.

## 1.23.0

Hardening round from a code review — five high findings plus five medium, all confirmed and fixed:

- **Account takeover window closed (first-login provisioning).** Adding a user and resetting a
  password used to leave the account claimable by whoever logged in first with any password.
  Now the admin can set an **initial/temporary password** at add and reset time (recorded
  immediately — no claimable window; blank keeps the legacy first-login flow as an explicit
  choice), and every logged-in user gets a **self-service password change page**
  (`/admin/password`, top-right Password button: current + new + confirm; the user's *other*
  sessions are logged out on change, the changing one stays). First-login provisioning itself
  is now **atomic** (check-and-set under one lock — two concurrent first logins can no longer
  both win), and a **corrupt `credentials.json` fails closed**: all UI logins are refused until
  the operator repairs or consciously removes the file (it used to silently start empty,
  putting every account back into the claimable state).
- **Negative `captureGroup` no longer wedges a run.** The API/form accepted negative groups,
  `matcher.group(-1)` threw on every match, and the completion flush re-threw from the error
  path — the run never reached a terminal state (permanently RUNNING). `normalize()` now
  clamps `captureGroup` to >= 0 (0 = full match), and the watcher flushes are **isolated**:
  a throwing watcher is logged and dropped, never blocking the run's terminal transition or
  the shared 2s flush tick.
- **Output watcher end-of-run race fixed.** The periodic scan (maintenance thread) and the
  run-completion flush (run executor thread) could hit the same watcher concurrently — its
  offsets/remainders/capture counts are plain mutable state, so captures could duplicate or
  overrun `maxCaptures`. `scan()`/`finalScan()` are now serialized per watcher.
- **Remaining persistence writes made atomic** (temp + rename): `script.json`, version `.tee`
  sources (an in-place Save could destroy the existing source on a crash/full disk), and task
  `meta.json`/`archive.json` (a truncated meta loses the running process's tracking record
  across a restart). New shared `AtomicFiles` helper; RunStore/UserStore already had it.
- **Embedded engine is now traceable.** The composite build embeds whatever `../propertee2-java`
  has checked out, so a TeeBox commit alone doesn't pin the engine. Every build now stamps the
  engine version + git commit (with a `-dirty` suffix for local changes) into
  `teebox-version.properties`; it shows in the startup banner and the admin nav
  ("TeeBox v… · engine …"). Release procedure: record the stamped engine version/commit in the
  release notes — reproducing a jar means checking out that engine commit.

Medium findings:

- **Shutdown order fixed**: `RunManager.shutdown()` used to clear watchers and tear down the
  shared task engine *before* awaiting the run executors — an in-flight `SHELL()` died with
  "Unknown task" and its final captures were lost. Now: stop accepting runs → await the
  executors (flush/timeout schedulers stay alive during the drain) → then schedulers, webhooks,
  watchers, registry flush, and the task engine last.
- **Hand-edited roster changes apply to live sessions**: session resolution now revalidates
  against the current `users.json` on every request. The roster parse is cached by the file's
  **content bytes** (not mtime/length, which can miss a same-length edit within the timestamp
  granularity — and this is the permission revocation path; the file is tiny, so the
  per-request read is cheap). A user removed by hand loses their session on the next request
  instead of riding out the 8h window; a hand-edited role change takes effect immediately —
  pinned with a deliberately same-byte-length role swap.
- **Renderer viewer identity is per-request again**: `AdminPageRenderer` kept the viewer's
  name/role in singleton fields while the HTTP pool renders concurrently, so one user's page
  could show another's identity and buttons (display-only — every POST is server-gated — but a
  leak). The viewer context is now a thread-local set at handler entry and per request.
- **Request bodies are capped at 10MB** (`/api` and `/admin`, the pre-auth login POST included):
  a declared oversize is rejected from the Content-Length header before buffering, and the
  streaming read enforces the cap regardless (chunked bodies carry no header).
- **UTF-8 characters split across the watcher's 64KB read boundary survive**: the undecoded
  tail is now kept as bytes and decoding stops at a newline (a hard character boundary), so a
  multi-byte character straddling two reads no longer decodes into replacement characters and
  Unicode captures are no longer missed.

Follow-up high findings on the fixes above:

- **Watcher capture ORDERING race closed for real**: serializing `scan()`/`finalScan()` alone
  still allowed the periodic tick to read older content, lose the CPU, and apply it to the
  run's published map AFTER the completion flush applied newer content — captures out of order
  and the "latest" value rolled back. The scan and its apply now run under the watcher monitor
  as one unit at both call sites.
- **Shutdown no longer strands per-script PENDING runs as QUEUED**: a run finishing during the
  executor drain triggered `dequeueNextRun`, which promoted the pending run to QUEUED and
  submitted it into the already-closed executor (`RejectedExecutionException`, run stuck in a
  non-terminal QUEUED). `dequeueNextRun` now honors `shutdownRequested` (the run stays PENDING
  — startup recovery reports it honestly as SERVER_RESTARTED), with a defensive
  revert-to-PENDING if the submit still races the flag; `submit()` rejects during shutdown
  like it does while draining; and after a forced `shutdownNow()` the executors are awaited
  again so interrupted runs finish unwinding before the watchers and the task engine are torn
  down. Pinned by a live test: 1 RUNNING + 1 PENDING at `stop()` — the active run completes
  during the drain and the pending run ends PENDING, never QUEUED.

- **Submit vs shutdown TOCTOU closed**: a submit that passed the entry check could still park a
  PENDING run or hit the already-closed executor after shutdown began (stranding a QUEUED run).
  The shutdown flag flip + executor close and submit's final park/submit decision now serialize
  under one lifecycle lock with an authoritative re-check (a run caught by it is marked FAILED
  "Server is shutting down" and the caller gets the same rejection as the entry check). Lock
  order lifecycleLock → per-script count → run monitor, taken nowhere in reverse.
- **`startDraining()` joins the same lifecycle lock**: it used to flip `draining` under the
  `this` monitor, so a submit holding the lifecycle lock could pass the draining check while the
  drain thread — seeing nothing enqueued yet — declared the drain complete and exited the JVM
  under a freshly accepted run. The flag check-and-set now happens under `lifecycleLock`:
  submit-first means the drain poll counts the enqueued run; drain-first means submit's
  authoritative re-check rejects.
- When the post-interrupt grace also fails (a run ignoring interrupts), the teardown proceeds —
  an embedded `stop()` cannot wait forever — but now logs an ERROR naming the still-active run
  IDs and the voided assumption (their captures may be partial; their SHELL calls die once the
  engine closes). Standalone process exit is unaffected.

Low findings:

- **`activeRuns` no longer leaks a completed Future for very fast runs**: the entry was put
  *after* `executor.submit()`, so a run that finished before the put re-inserted its already
  completed Future, which lingered until run purge. The put and the worker's cleanup-remove now
  order themselves through the shared run monitor.
- **Gradle 10 readiness**: the last Groovy space-assignment (`testLogging` events /
  exceptionFormat) converted to explicit `=` assignment — `--warning-mode all` is deprecation-
  clean.

## 1.22.0

- **Admin UI: user management** (`/admin/users`) — a logged-in **admin** gets a **Users** menu
  for the roster: add users (role `user`/`admin`; no password entered — the new user sets it on
  first login, per the existing flow), change roles, reset passwords (drops the credential so
  the next login records a new one), and delete users (roster entry + credential). Role
  changes, resets and deletions **invalidate the target's live sessions immediately** — a
  deleted user's cookie no longer rides out the 8h session window, and a demoted admin loses
  admin powers now, not at next login. The **last remaining admin cannot be deleted or
  demoted** (UI lockout guard); self-service actions on your own account are allowed (with a
  confirm) when another admin remains. Server-side gates: roster mode + admin session required
  on every route (403 for regular users, 409 in open mode — no users to manage); the menu is
  display-only sugar. Roster/credential writes are now atomic (temp + rename) since the UI
  writes them — a crash mid-write can no longer truncate `users.json` (whose parser fails
  closed, which would have locked every operator out). Hand-editing `users.json` keeps working
  and is picked up live. Ops guides updated (and their stale "GET pages stay viewable without
  login" claim corrected — the whole `/admin` UI has been login-gated since the multi-user
  release).
- **Editor: one click on Save saves — it no longer takes two.** The save interception runs the
  syntax check and then resubmits the form, but the client-side check (the primary path since
  it moved into the browser) is synchronous, so the resubmitting `submitter.click()` still ran
  *inside* the original submit event dispatch — and the browser's firing-submission-events
  guard silently drops a re-entrant submission. Result: the first Save only rendered "No
  syntax errors." and armed the pass-through flag; only the second Save actually saved. The
  resubmit is now deferred out of the dispatch (`setTimeout 0`), which also keeps the async
  server-fallback path working. Both submit buttons ride the same handler and both were
  affected. Verified in a real browser against 1.21.0 (one click checked but did not save)
  and against the fix: one click on **Save** overwrites and lands back on `?version=<v>`,
  one click on **Save as new version** creates the next version and lands on it (no
  auto-activate, as designed).

## 1.21.0

- **Editor syntax check catches up to spec v0.19.0 (`multi ... limit K`)**: the inlined
  browser bundle driving the client-side Check syntax / save interception was still the
  v0.18.0-spec build, so it rejected the new concurrency-cap clause with "missing 'do' at
  'limit'" even though the engine accepts it. Refreshed verbatim from the propertee-js
  v0.19.0-spec build (the `limit` keyword highlight landed separately). The next dist build
  embeds engine 0.21.0, so the server-side validate/save parser and actual runs accept the
  new grammar too.

## 1.20.0

- **Editor synced to the propertee2 0.20.0 engine builtins** (spec v0.18.0): **`READ_FILE`**
  (whole file as one string), **`READ_JSON_FILE`** (read + JSON-parse in one call, BOM-
  tolerant — replaces the READ_LINES + JOIN + JSON_PARSE idiom) and **`WRITE_JSON_FILE`**
  (JSON_FORMAT output + trailing newline; lossless round-trip, null included). The server
  lint / `PT_KNOWN` enumerate them from the runtime automatically; refreshed the two static
  assets: the inlined browser bundle (verbatim from propertee-js v0.18.0-spec build) and
  `propertee-editor.js` (highlighter name list + reference-panel catalog entries, ported
  verbatim from the playground). The next dist build embeds engine 0.20.0 (0.19.0's
  SimpleTaskRunner CLI change does not affect TeeBox — it ships its own runners).

## 1.19.0

- **Embedded engine upgraded to propertee2 0.17.0** (spec v0.17.0): scripts gain the literal
  position-search builtins **`FIND(s, sub)`** (all 1-based positions, ascending, overlapping
  included; `[]` if absent), **`FIND_FIRST(s, sub)`** and **`FIND_LAST(s, sub)`** (first/last
  position, `0` if absent). The editor picks them up across all three layers: the server lint
  and the injected `PT_KNOWN` set enumerate them from the runtime automatically, the inlined
  browser bundle is refreshed from propertee-js v0.17.0 (client-side `checkScript` parses
  them), and the syntax highlighter + built-in reference panel gained their entries (ported
  verbatim from the playground). Minimum engine for building TeeBox stays 0.16.0 — the new
  builtins are additive and TeeBox itself does not call them.

## 1.18.0

- **Output-capture rules now target a task by `SHELL()` execution order, not by key.** The
  1.17.0 `taskKey` mechanism (tagging a task via the `TEEBOX_TASK_KEY` env var) proved
  unusable for distinguishing SHELL() calls in practice and is **removed**; the rule field
  **`taskIndex`** replaces it: `0` (default) = the run's first task — identical to the legacy
  behavior — `1` = the second task, and so on. Only successfully launched tasks consume an
  index, and no script changes are needed. Caveat: order is deterministic only for sequential
  SHELL calls (parallel `multi`/`thread` SHELLs are created in scheduling order). A 1.17.x
  script.json carrying `taskKey` loads fine — the unknown field is ignored and the rule falls
  back to `taskIndex` 0 (first task).
- **`firstOnly` is folded into `maxCaptures` — one capture knob.** The capture mode and the
  cap overlapped (`firstOnly: true` ≡ `maxCaptures: 1`, `false` ≡ `0`), so the boolean is gone
  from the rule model: **`maxCaptures`** is the single knob — `1` (the new default) = the
  first match only, `0` = unlimited (every match until the task terminates), `N` = up to N.
  The published shape is now **uniform for every rule**: `key` = latest value, `key.values` =
  ordered capture list, `key.count`, `key.detectedAt` = last capture time (a default rule
  simply holds one value; consumers reading only `key`/`key.detectedAt` are unaffected). The
  admin-UI rule form drops the Mode select (Task Index / Max Captures inputs remain), and the
  run page folds the companion keys into one row per capture key. **Deprecated input alias**:
  raw JSON `firstOnly` is still accepted (`true` → maxCaptures 1; `false` with no explicit
  maxCaptures → 0), so 1.17.x client jars keep working, and persisted 1.17.x rules migrate on
  load (1.17.x wrote `maxCaptures: 0` even for first-only rules — the flag disambiguates).
  Shipped client builders: `outputRule(publishKey, pattern)` (first match, first task) and
  `outputRule(publishKey, pattern, stream, captureGroup, taskIndex, maxCaptures)`;
  `continuousOutputRule` and the boolean `firstOnly` overload are removed — recompile
  embedders that used the 1.17.x signatures.

## 1.17.1

- **Editor: pressing Enter on a horizontally scrolled long line no longer leaves the text flush
  against the line-number gutter.** The 12px gap left of the code was `padding-left` inside the
  scrollable content, so the browser's minimal scroll-caret-into-view left `scrollLeft` resting
  at ~12px and column 0 rendered tight against the gutter from then on. The gap now lives
  outside the scroll area (textarea `margin-left` + syntax-overlay `left` offset), so column 0
  always sits 12px from the gutter, scrolled or not. Ported from the same fix in the ProperTee
  playground (propertee-js e4a3236); the companion horizontal scroll-sync fix (3aabe34) was
  already present in the TeeBox port.

## 1.17.0

Output capture learns to keep capturing. Continuous rules existed in name only (`firstOnly:
false` was accepted but dead): a stream with only continuous rules was never even read, at most
one match per scan chunk was taken, and the publish layer froze every key at its first value.

- **Continuous capture (`firstOnly: false`) now works**: every match is captured — all matches in
  a chunk, across scans — until the task terminates or the rule's new **`maxCaptures`** is
  reached (`0` = unlimited, the default). Continuous keys publish `key` = latest value (so
  `waitForPublished` is unchanged), `key.values` = the ordered capture list, `key.count`, and
  `key.detectedAt` = last capture time. firstOnly rules keep their exact legacy shape.
- **Rules can target a task by key** (new rule field **`taskKey`**): the script tags a task via
  the reserved env var `TEEBOX_TASK_KEY` — `SHELL("cmd", {"env": {"TEEBOX_TASK_KEY":
  "worker1"}})` — and a rule with `taskKey: "worker1"` watches that task instead of the run's
  first (keyless rules keep the first-task behavior; first task per key wins when several share
  one). Settable via the Publisher API, the shipped client, and the admin-UI rule form (new
  Mode / Task Key / Max Captures fields).
- **Completion no longer loses tail output**: the final watcher flush now drains the log to EOF
  (it used to read at most one 64KB chunk, so a fast-writing task's late matches could be
  missed even with firstOnly). The periodic scan's budget rises 64KB → 1MB per 2s tick.
- **Restart fidelity**: reloaded `published` numeric metadata (`key.detectedAt`, `key.count`) is
  normalized back to integers — it used to be served as `1.7E12`-style doubles after a restart.
- Shipped client (`client/…/TeeBoxClient.java`, Java 7): `continuousOutputRule(publishKey,
  pattern, stream, captureGroup, taskKey, maxCaptures)` builder and
  `waitForPublishedCount(runId, key, minCount, timeoutMs)` (returns `key.values` once
  `key.count` reaches `minCount`). Both need a 1.17.0+ server; older servers capture only the
  first match.

## 1.16.0

Run cancellation, run execution timeouts, and runaway-run containment — built on the engine's new
cooperative abort API (propertee2 0.16.0). Until now a script stuck in an `infinite` loop could not
be stopped at all: the kill endpoints only reach SHELL child processes, drain waits for active
runs, and a spinning script pinned a virtual-thread carrier (JDK vthreads are not time-sliced),
degrading every other run on the server.

- **Cancel a run**: `POST /api/client/runs/{id}/cancel` (client token; `X-TeeBox-User` recorded in
  the reason for audit) and `POST /api/admin/runs/{id}/cancel`, plus a Cancel Run button on the
  admin run page (owner-checked like kill-tasks). QUEUED/PENDING runs cancel immediately (the
  per-script concurrency slot is released — a leaked slot would deadlock the script); a RUNNING
  run is aborted cooperatively and its SHELL tasks are killed on a background thread, so the
  endpoints return **202** at once and callers poll to `CANCELLED`. A run that completes before
  the abort lands stays `COMPLETED` — a finished run is never flipped.
- **New terminal status `CANCELLED`** (reason in `errorMessage`: who cancelled, or the timeout),
  wired through the terminal sets (archival/purge, webhook delivery, both TeeBoxClients'
  `waitForRunTerminal`), the run envelope (`{status:"error", ok:false, value:<reason>}` — a
  cancelled run never polls as still-running), the runs-page filter, and swagger. Rollback note:
  a pre-1.16 TeeBox reading a persisted CANCELLED run parses its status as null and flips it to
  SERVER_RESTARTED on startup — cosmetic only.
- **Run execution timeout**: per-run `timeoutMs` submit field, server-wide `runTimeoutMs` config
  default (off unless set; duration syntax). The clock starts at RUNNING — queue wait does not
  count, so a busy server never times out runs that were never given CPU. Expiry goes through the
  same cancel path (`CANCELLED`, reason `"Cancelled: run exceeded timeout (N ms)"`).
- **Runaway containment** (engine side, propertee2 0.16.0): the abort checkpoint also
  `Thread.yield()`s every 1024th statement/iteration, so one CPU-bound script can no longer starve
  the other runs' virtual threads of carrier time.
- **Script-output truncation is now visible**: the run stdout/stderr endpoints report
  `totalLineCount` and `truncated` alongside the ring-buffered `lines` (the cap itself is now
  configurable via `runOutputMaxLines`, default unchanged at 200 — raising it multiplies run
  memory, so it stays conservative).
- Shipped client (`client/…/TeeBoxClient.java`, Java 7): `cancelRun(runId)` + CANCELLED in the
  terminal set — without it, `waitForRunTerminal` would spin on cancelled runs until timeout.
- Known limit (inherent to the cooperative engine): a host call that never returns delays the
  abort until it returns. In practice that is only SHELL without a `timeout` option — and the
  cancel kills the run's tasks, which unblocks the wait; the HTTP builtins have 30s timeouts.

Pinned by `RunCancelTest` (cancel across RUNNING/QUEUED/PENDING, slot release, thread teardown,
task kill, 404/409, admin UI redirect+notice, output cap) and `RunTimeoutTest` (per-run, server
default, off-by-default, no stray cancel of fast runs, queue wait excluded). 216 tests green.

## 1.15.2

- **Admin UI: killing a task no longer freezes the page.** The kill button used to run the whole
  termination sequence on the HTTP handler thread before responding — SIGTERM→SIGKILL escalation
  with 1s exit polls, a 500ms exit-code grace read, meta persistence, all while holding the
  per-task lock — so the browser sat on a pending POST for 3–4+ seconds (more when the process was
  stuck in uninterruptible I/O), and the page's 5s auto-refresh queued up behind the same lock,
  reading as a hang. `POST /admin/tasks/{id}/kill` and `POST /admin/runs/{id}/kill-tasks` now hand
  the kill to a background thread and redirect immediately with `?killRequested=1`; the target
  page shows a "Kill requested" notice and its auto-refresh picks up the KILLED state when the
  kill lands. Kill-all over a run's N tasks (killed serially) benefits the most. The `/api/admin`
  kill endpoints are unchanged — still synchronous, their response still reports the kill outcome.
  Pinned by `adminUiKillShouldRedirectImmediatelyAndKillInBackground`.
- **Editor: the syntax pre-check now runs client-side via the propertee-js `checkScript`.** The
  Check syntax button and the save interception used to POST to `/admin/scripts/validate` on every
  click; the ProperTee JS engine now ships a one-call `checkScript` (syntax + built-in typo lint,
  written to mirror that endpoint), so its browser bundle is inlined on the script detail page and
  the check is instant with no server round-trip. The known-name set is NOT the JS engine's own:
  the page injects the Java-runtime-enumerated catalog (engine + TeeBox host builtins — the same
  set the server lint uses), so the two checks cannot disagree on what is a known function
  (verified live: identical verdicts and identical unknown-function messages). If the bundle is
  unavailable the old server POST is the automatic fallback, and server-side save validation stays
  the backstop regardless. Costs ~360KB inlined on the script detail page only (TeeBox serves no
  static files); the dashboard and list pages stay lean.
- **Editor: the built-in function panel is now hidden by default, toggled by a ƒ button.** The
  reference panel took a third of the editor width but most edits don't need it. A small ƒ button
  pinned to the editor's top-right corner shows/hides the panel (the resize handle hides with it),
  and the choice persists per browser (localStorage), so operators who keep it open keep it open.
  Editor layout, highlighter, and panel content are unchanged.

## 1.15.1

- **A run's result now survives archival.** Archiving (terminal age past `runRetentionMs`,
  default 24h) used to null `resultData`, leaving only the 300-char `resultSummary` — fetching a
  day-old run's result returned a truncated string instead of the value the script produced. The
  result is the run's product, so it is now kept intact (in memory and in the run file) until the
  run is purged (`runArchiveRetentionMs`, default 7d); the client `/result` endpoint, admin run
  detail, and stream-result descriptors keep working for archived runs. Everything else about
  archival is unchanged: stdout/stderr still trim to 50/20 lines, threads and input properties are
  still dropped. Note the heap trade-off — archived results stay resident for the archive window;
  scripts with large payloads should return `STREAM_FILE` (tiny descriptor, bytes stream from
  disk). Pinned by `archivedRunKeepsItsResultDataWhileTrimmingTheRest`.
- **Fix: "Save as new version" no longer flips the editor back to the old version (perceived
  version-content swap, with silent data loss).** After saving a new version the redirect dropped
  `?version=`, and the detail page's fallback selected the ACTIVE version — the new version never
  auto-activates, so the editor silently reloaded the OLD content. A user who kept editing and hit
  **Save** (which targets the displayed version) then overwrote the old version with content meant
  for the new one: the previous version ended up holding the newest edits while the new version
  kept the earlier draft ("contents swapped"), and the old version's original source was destroyed
  without warning. The save-as-new redirect now lands on the version it just created
  (`?version=<assigned>`, reported by the registry rather than inferred from version ordering),
  so the editing session continues on the new version. The **Save** button is also labeled with
  its overwrite target (e.g. `Save (3)`) so the destructive action always names where it writes.
  Pinned by `saveAsNewVersionLandsOnTheNewVersionNotTheOldActive`.

## 1.15.0

- **Adopts the propertee2 0.15.0 namespace** (`com.flatide.propertee2.*`). The engine moved its
  v1-API compatibility packages from the bare `com.flatide.{core, interpreter, platform, runtime,
  scheduler, task, parser}` to `com.flatide.propertee2.*`; this release is the matching import
  sweep — 25 files, imports and fully-qualified references only, zero behavior change. Maven
  coordinates are unchanged (`com.flatide:propertee-core`). 202 tests green.

## 1.14.0

- **Perf: run listing/counting is served from memory; the on-disk run index is gone.** Every runs
  list/count (admin UI fragments, `/api/admin/runs`, `/api/client/runs`, per-script listings) used
  to re-read and re-parse the whole `runs/index.json` and load a run file per returned row — and,
  worse, every run state transition (submit → RUNNING → terminal → archive, plus each purge)
  rewrote that entire index, an O(all retained runs) write serialized under the same lock the read
  path needs. With the default 7-day retention this was the first scaling bottleneck at high run
  volumes. The registry's in-memory map already holds every non-purged run, so queries (status /
  instant / search filters, ordering, pagination — semantics unchanged) now run entirely in memory,
  and `runs/index.json` is no longer written at all: startup recovery scans the run files directly,
  a leftover index from an older version is deleted at startup (a rollback then rebuilds a fresh
  one instead of trusting a stale copy that would hide newer runs), and purging N runs is now N
  file deletes instead of N full index rewrites. Per-run files are still written on every state
  transition (durability is unchanged), and list requests no longer flush dirty runs to disk on
  the request thread. Filtering reads each run under its monitor (the same one state transitions
  write under), so listings see the latest status. Startup recovery is hardened for the new
  scan-everything model: a corrupt or foreign `.json` in `runs/` (invalid JSON, wrong shape, or a
  `runId` that does not match its filename — the runId is reused as the write path, so a mismatch
  could redirect recovery writes outside the runs directory or shadow another run) is skipped with
  a warning instead of blocking startup, and if a leftover legacy index cannot be deleted (after
  retries) the server refuses to start — silently keeping a stale index would make a later
  rollback hide every run written since. Pinned by `RunRegistryListTest`.
- **Perf: the task index moved in-memory too; `tasks/index.json` is gone.** Same pathology as the
  run index: every task save re-read and rewrote the whole file, and every task listing re-parsed
  it. The index now lives in memory — built once from the task-dir scan `init()` already does for
  restart recovery, kept incremental by save/archive/delete — and the 60-second retention sweep
  picks its candidates from the in-memory entries instead of re-reading every retained task's
  JSON from disk each cycle (only actionable tasks are materialized, with a fresh re-check before
  acting). The sweep now also refreshes restart-restored tasks the runner doesn't own: their
  process exiting used to be noticed only when a task listing happened to materialize them, so
  without it a restored task whose process died would show "running" forever and never age into
  archive/purge — now the sweep alone takes it terminal and archives it. A leftover legacy
  `tasks/index.json` is deleted at startup with the same refuse-to-start-if-undeletable rollback
  guard as the run index. Pinned in `ManagedTaskEngineTest`.
- **Perf: admin runs tables no longer fetch each row's tasks.** The dashboard and all-runs tables
  ran a full task-index query per run row — and materialized every task, costing a disk read per
  archived task — just to show the task count and killed/lost badges. One index pass now serves
  all rows (`taskStatusesByRun`); the run detail page keeps the full task fetch (it renders the
  task table anyway).
- **Perf: dataDir size walk is TTL-cached (30s).** `GET /api/admin/system` and the dashboard
  sysinfo fragment walked runs/tasks/script-registry (up to 3×10000 file stats) on every call —
  every 5 seconds per viewer with auto-refresh on. Expiry admits exactly one walker
  (double-checked lock), so concurrent viewers hitting an expired TTL reuse its result instead of
  each re-walking. Sizes are informational and slow-moving; memory/uptime/disk-free readings stay
  live.

## 1.13.0

- **Editor: syntax check before saving.** Saving a script with a syntax error used to bounce to the
  error page. The version-source editor now has an outlined **Check syntax** button, and **Save /
  Save as new version run the same check first** — while it reports problems the save is blocked and
  the errors appear under the form (positioned parser messages). Backed by a stateless
  `POST /admin/scripts/validate` that runs the exact parser the save paths reject with, so the
  pre-check can never disagree with the save; if the endpoint is unreachable the save proceeds and
  the server-side validation stays the backstop.
- **Editor: built-in function typo detection.** The same check flags calls like `SHEL(...)` /
  `JSON_PRASE(...)`: all-uppercase names are reserved for built-ins/host functions (spec v0.12.0),
  so an ALL-CAPS call outside the runtime's known set is a guaranteed call-time failure — zero
  false positives. Reports position and the nearest name (`Line 1:4 - unknown function 'SHEL' (did
  you mean 'SHELL'?)`); lowercase calls are never flagged (possible script functions, including
  forward references); dead branches are scanned. The known-name set is enumerated from the runtime
  (new engine host API `BuiltinFunctions.knownFunctionNames`, propertee2-java composite HEAD) plus
  TeeBox's `STREAM_FILE`/`THUMBNAIL`, so engine catalog additions flow in automatically. The
  publisher API's save behavior is unchanged (syntax-only) — the lint blocks only the UI save.
- **Editor: per-version description editing.** The description field prefills with the selected
  version's current description, and plain **Save** writes it back with the content — a
  description-only edit is just Save without touching the code; clearing the field clears it.
  Previously a description could only be set when registering a new version.

## 1.12.2

- **Critical: a completing run no longer breaks other runs' `SHELL()` tasks.** All concurrent runs
  share one task engine, but each run's interpreter closed its task runner when it finished — so any
  short script completing cleared the shared in-memory task map, and every other run's in-flight
  `SHELL()` failed with `Unknown task: <id>` (typically surfacing as a positioned error at the
  script's `UNWRAP`, failing the run) while the detached process kept running and the task kept
  showing RUNNING with live output in the UI. Seen in the field on a 2h+ SHELL run. Each run now gets
  a non-closing view of the shared engine (`NonClosingTaskRunner`); the real engine shutdown happens
  only at TeeBox server shutdown. This also cures the latent Windows form (the simulated runner's
  completion scheduler was being shut down by the first run to finish, wedging all later tasks).
  Runs already failed by this cause are not recoverable — check the still-running task's output and
  side effects, kill it or let it finish, then re-run on the fixed version.
- **Delete a specific script version.** Inactive versions get a confirmed **Delete** button in the
  Versions table (`POST /admin/scripts/delete-version/{id}`), and the publisher API gains
  `DELETE /api/publisher/scripts/{id}/versions/{version}` (returns the updated script). The active
  version is protected — set another version active first. Hard delete, no restore window; a run
  pinned to a deleted version is refused at submit.
- **Duplicate a script to a new id** — the supported "rename" path: duplicate, point callers at the
  new id, then delete the old script (run history stays with the source). Copies every version
  (content + description/labels/sha256/output rules), the active-version choice, and execution
  settings; the copy is immediately runnable. Admin UI: a **Duplicate Script** card on the script
  detail page (the duplicating user becomes the copy's owner); publisher API:
  `POST /api/publisher/scripts/{id}/duplicate` with `{"newScriptId": "..."}` → 201. Target-id
  collision, unknown or soft-deleted source are explicit errors.
- **Registering an existing script id now says so.** The metadata-only Register modal returned
  "Script content is required" when the id already existed; it now reports
  `Script already exists: <id>`.

## 1.12.1

- **Windows: run saves no longer fail on transient file locks.** On Windows, external scanners
  (antivirus real-time protection, the search indexer) briefly hold freshly written files, and the
  run-file save's tmp → final rename over a held file fails with a sharing violation — surfacing as
  `Failed to save run ...: being used by another process` and failing the run (seen in the field
  under repeated instant runs; POSIX renames over open files, so macOS/Linux never showed it). The
  store now retries the rename with a short backoff (5 attempts, 20/40/80/160 ms) before giving up,
  covering both the per-run file and `index.json`; a retry that succeeds logs a WARN. If the error
  persists on a Windows host, check that only one TeeBox instance points at the `dataDir`, and
  consider excluding it from real-time antivirus scanning.
- **Scripts list shows which scripts are instant.** The admin Scripts list tags the Script ID with
  the same `instant` badge the Runs list uses when the script is `immediate=true` (shown whether or
  not a version is active yet — the setting applies as soon as one is). Previously you had to open
  each script's settings to see it.

## 1.12.0

- **Adopts the spec v0.15.0 reference runtime** (`propertee2-java` 0.12.0, composite-built — the
  v1.0-gate number/rejection batch plus one additive builtin). No host code change; the only
  observable effect is in **run output number rendering**. `PRINT` / task-line output now renders
  numbers per **ECMA-262** (via the engine's display formatter): divergent-band decimals print
  plain instead of leaking Java scientific notation — `0.0001` (was `1.0E-4`), `15000000.5` (was
  `1.50000005E7`), `6000000000` (was `6.0E9`). Everyday values (integers, small decimals,
  timestamps) are unchanged.
  - The **result envelope / `resultData` JSON is unaffected** — it is serialized host-side via Gson
    (with the engine `JsonParser` disk round-trip), not the engine's display formatter, so the
    machine-facing result contract is byte-stable.
  - Other spec v0.14.0 changes do not surface in TeeBox: **nominal number identity** is a no-op (the
    reference already behaved this way), and **load-time rejection of blocked constructs** does not
    apply because TeeBox configures no hidden keywords / ignored functions.
  - **New builtin available (spec v0.15.0)**: `CONTAINS(array, item)` — membership check (in
    addition to the existing string-substring form). Purely additive; scripts can now use it.
- Full suite green (187) on the new engine.

## 1.11.2

- **Runs now record the caller's IP address at submit time** (`submittedFrom`), for both API and
  admin-UI submits — resolved the same X-Forwarded-For-aware way as the access log (first XFF hop
  behind a proxy, else the socket peer). Shown on the **run detail page** as **From (IP)** and carried
  in the admin run-detail JSON; deliberately **not** echoed in the client-facing run responses
  (caller IPs stay operator-side). Audit/display only.

## 1.11.1

- **The Runs list gets a dedicated "By" column** showing each run's submitter (the 1.11.0
  `X-TeeBox-User` / admin-session identity). 1.11.0 rendered it as a dim `by <user>` suffix inside the
  Script column, which was easy to miss; it is now its own column between Script and Status (dash for
  anonymous runs). The table fragment is shared, so the dashboard's runs table shows it too.
- **Docs sweep for the 1.11.0 features.** Operations guides (en/ko) gain "Run Submitter Identity" and
  "Runs List Filters" sections; API-EXAMPLES gains `X-TeeBox-User` and `instant`/`q` curl examples —
  and corrects a stale example (`scriptId=` was never read by `GET /api/admin/runs`; use `q=` or the
  client per-script runs endpoint); `swagger.yaml` documents the new header/params and the
  `submittedBy`/`immediate` response fields.

## 1.11.0

- **Runs page filters & search.** The admin `/admin/runs` list gains an **Include instant** checkbox —
  **default unchecked, so runs of `immediate=true` scripts ("instant runs") are hidden** (they tend to be
  high-frequency and would drown the list; check to include them) — and a debounced **search box**
  matching a case-insensitive substring of the script name or run ID. Both are server-side (with the
  Status filter and pagination) via the `all-runs` fragment; instant rows carry an `instant` tag. To
  support this, **whether a run is instant is now recorded per run at submit time**
  (`RunInfo.immediate`, also in the run index so filtering never loads run files); legacy runs read back
  as non-instant. `GET /api/admin/runs` gains the same `instant=exclude|only` and `q` parameters
  (absent = all, backward compatible).
- **Runs now record who submitted them.** Run-submitting `TeeBoxClient` methods take an optional
  trailing `userId` (nullable): `submitRun(scriptId, version, props, callbackUrl, userId)`,
  `runAndWait(..., timeoutMs, userId)`, `runAndStream(..., timeoutMs, userId)` — sent as the
  **`X-TeeBox-User`** request header (no header when null). TeeBox sanitizes it (≤128 chars,
  display/audit only — **not** authentication) and records it as `submittedBy`: shown on the run detail
  page (**Submitted By**) and as `by <user>` in the Runs table, and returned in run status/summary/result
  JSON. Admin-UI submits record the logged-in operator's username in the same field. Existing client
  signatures are unchanged (still Java 7 bytecode); client guides (en/ko) updated.

## 1.10.2

- **Fix — the admin code editor now highlights and documents the spec v0.10.0 Results builtins.** The
  editor was a verbatim playground snapshot from before the spec batch, so `FAIL` / `UNWRAP` / `OK` /
  `ERR` / `IS_RESULT` rendered unhighlighted and were missing from the builtin reference panel. The
  highlighter regex and the panel catalog are re-synced from the playground (a new **Results** category,
  verbatim; the existing 59 entries were confirmed unchanged).
- **The TeeBox host builtins `STREAM_FILE` and `THUMBNAIL` are now highlighted too**, with their own
  **TeeBox Host** panel category (signature, return/failure notes, samples) — they are TeeBox-registered
  builtins, so they don't exist in the playground catalog and are kept clearly separated from the
  verbatim-synced parts. An injection-test guard now pins the catalog so future spec batches can't
  silently fall behind.

## 1.10.1

- **Fix — run results now survive a server restart byte-faithfully** (the disk half of 1.10.0's
  first-class-`null` fix, which covered only outbound API serialization). Two reload corruptions
  fixed in `RunStore`: the persistence Gson lacked `JsonNullGsonAdapter`, so the engine's `null`
  was already written to disk as `{}`; and reload used Gson's generic `Object` mapping, which
  turns JSON `null` into a Java null (the key then silently vanished from responses) and **every
  number into a `Double`** — a pre-existing bug where `"n": 1` was served as `"n": 1.0` after a
  restart. `RunStore` now registers the adapter on write and re-parses the `resultData` subtree
  with the engine's own JSON parser on load, restoring the exact engine value shapes
  (`JsonNull.NULL`, `Integer` vs `Double` by literal, insertion order). A restart integration
  test pins the served result JSON as byte-identical before/after; `RunStoreTest` pins the value
  matrix. Files written before 1.10.x carry `{}` where `null` was — those load unchanged
  (unrecoverable by design).

## 1.10.0

- **Fix — first-class `null` survives the API boundary.** A script result carrying ProperTee's
  first-class `null` (spec v0.8.0, `null != {}`) — e.g. `return {"coupon": null}` or
  `return null` — was serialized by Gson as `{}` (the engine's `JsonNull.NULL` singleton has no
  fields, and `{}` means "absence" in ProperTee), silently breaking the lossless JSON round-trip
  for API consumers. `JsonNullGsonAdapter` now emits it as JSON `null` (flipping `serializeNulls`
  only around that one value, so unrelated Java-`null` response fields — `errorMessage` etc. —
  are still omitted); registered on the API-response Gson (client result + envelope + admin
  `RunInfo`) and, defensively, the webhook Gson. Also: a script with no top-level `return` and no
  `result` global now yields `resultData: {}` (previously the key was absent), matching
  "no implicit null". Known limit: outbound-only — a result reloaded from disk after a restart
  still collapses `null`; reload-side reconstruction is a follow-up.
- **Admin UI — metadata-only first registration (script shells).** The Register modal collects
  only a Script ID; registering creates an **empty script shell** (no versions, not active) and
  lands on the detail page, where the code is written and a version activated explicitly. A
  version added to a pre-existing script (including a shell) **never auto-activates** — only the
  one-shot Publisher-API register (content included) still yields an immediately-runnable active
  version. A content-less register against an existing script is a 400.
- **Test infrastructure — the suite was silently truncated; fixed and fully green.** The drain
  test exercised the real graceful-shutdown path, whose `System.exit(0)` killed the test fork;
  Gradle treated the clean exit as success, so tests scheduled after it silently never ran
  (`TeeBoxServerTest`: only 2 of 27 executed). The drain path now exits through an injectable
  `RunManager.ExitHandler` (production unchanged); the test injects a recorder and also asserts
  the exit request. **Full suite verified: 181/181 tests across all 21 classes execute, 0
  failures** — including, for the first time in a while, the whole live-server integration class
  against the current embedded runtime.
- **Embedded runtime:** [`propertee2-java`](https://github.com/flatide/propertee2-java)
  0.9.1 → 0.9.2 — `[THREAD ERROR]`/`[MONITOR ERROR]` lines and loop-limit warnings now reach the
  host's **stderr** print sink as in v1 (they were mis-tagged as stdout in run logs), and
  `iterationLimitBehavior="warn"` (the run-submission `warnLoops` option) works again: the
  offending loop stops with a warning instead of failing the run. No TeeBox code change
  (composite build).

## 1.9.1

- **`errorMessage` (and the envelope's `value` for FAILED runs) now carries the error position** —
  `"Runtime Error at line L:C: <message>"` — pinpointing e.g. the `FAIL(...)` site. This is a
  propertee-core 0.9.1 fix (the v1 façade used to rethrow the engine's `TeeError` whose
  `getMessage()` lacked the position, breaking the v1 host contract where the position was baked
  into the exception message); TeeBox picks it up through the composite build — no TeeBox code
  change. Integration test pins the positioned prefix; demo `06_run_envelope.tee` docs updated
  with the exact live-verified envelope.
- **Embedded runtime note (belated for 1.9.0):** across 1.9.0/1.9.1 the bundled
  [`propertee2-java`](https://github.com/flatide/propertee2-java) moved 0.5.0 → 0.9.1
  (spec v0.9.0 → v0.12.0). New for scripts: `FAIL`/`UNWRAP`/`OK`/`ERR`/`IS_RESULT` + genuine
  Results (v0.10.0, additive), pinned name resolution (v0.11.0, additive), and ⚠️ **v0.12.0
  (breaking): all-uppercase script function definitions (`function LEN(...)`) are now a
  definition-time error** — the ALL-CAPS namespace is reserved for built-in/host functions
  (a corpus audit found no such definitions in TeeBox scripts). Hosts also gain the opt-in
  static validation pass (`validate`, ProperTee #9). Canonical migration notes:
  propertee2-java `docs/LANGUAGE.md` §Changelog.

## 1.9.0

- **Run-result envelope** (ProperTee `docs/design-draft-result-handling.md` §5 — the deferred
  host-side track, now landed). `GET /api/client/runs/{id}/result` gains an additive `result`
  field: the whole run viewed as a ProperTee Result — one `{status, ok, value}` shape for every
  outcome, exactly like a `multi` collection entry (the run is "thread #0"):
  `COMPLETED` → `{status:"done", ok:true, value:<resultData>}`, `FAILED` →
  `{status:"error", ok:false, value:<errorMessage>}`, not yet terminal →
  `{status:"running", ok:false, value:{}}`, `SERVER_RESTARTED` →
  `{status:"error", ok:false, value:"server restarted"}`. Client code is always
  `env.ok ? use(env.value) : handle(env.value)` — the three fragmented outcomes (runtime error /
  script-returned Result / plain value) unify without any shape inspection: a script that
  deliberately returns a Result simply nests inside `value` (its `ok:false` can never be mistaken
  for the run's failure), and a value-less run yields `value:{}` (the language's "no value").
  Existing fields and endpoints are unchanged (fully additive); the admin `RunInfo` surface and
  webhook payload deliberately do not carry the envelope (the webhook still omits `resultData`).
- **Client:** `TeeBoxClient.getRunEnvelope(runId)` — convenience accessor for the envelope
  (additive; Java 7 source level preserved). The envelope also arrives through the existing
  `getRunResult`/`runAndWait` maps under the `"result"` key.
- swagger.yaml: `RunResultEnvelope` schema, referenced from `ClientRunResult`.

## 1.8.2

- **Fix mismatched button heights/alignment in the Versions table Action column.** The `Edit` (an
  `<a class="btn">`) and `Editing` (a `<span class="btn">`) controls inherited the body `line-height`
  (1.5) while `Set active` (a `<button>`) used the UA default (~1.2), so the anchor/span rendered a few
  pixels taller and off-baseline. The `.btn` rule now pins one `line-height`, `display:inline-block`,
  `vertical-align:middle`, and `text-align:center` across all three element types, so the buttons are the
  same height and sit on the same line. CSS-only.

## 1.8.1

- **Any version can now be edited from the Versions list, not just the active one.** After the 1.8.0
  editing rework, the source editor only ever targeted the active version, so an inactive version could
  not be edited. Each row in the **Versions** table now has an **Edit** action that opens that version in
  the source editor (`/admin/scripts/{id}?version={v}`); the row being edited is marked **Editing**. The
  source card is retitled **Version Source (v)** with an `ACTIVE`/`inactive` badge, loads that version's
  content and output-capture rule, and its **Save** overwrites that specific version in place —
  **Save as new version** is unchanged. After an in-place save you stay on the version you edited (the
  redirect preserves `?version=`) instead of snapping back to the active one. With no `?version` the page
  behaves as before, editing the active version.

## 1.8.0

- **Reworked the script-editing UI on the admin script page.** The standalone "Add New Version" card is
  removed; the **Active Version Source** editor is now the single surface for both editing and adding
  versions. It has two submit buttons over the same content: **Save** overwrites the active version in
  place (`/admin/scripts/update-source`), and **Save as new version** registers the editor content as a
  new version (`/admin/scripts/register`, auto next #), with the adjacent *Description* and *Set new
  version active* controls applying to that new version. Only the clicked button contributes its
  `name`/`value`, so the two actions never collide (no JavaScript needed). The active source now shows
  `2` more table columns of code — the editor grew from 14 to **24 rows**, using the space the removed
  card freed.
- **The code editor and its builtin-function panel are now resizable side by side**, like the ProperTee
  playground: a drag handle between them trades width (the editor keeps a usable minimum, the panel a
  minimum of 220px), and the panel's height tracks the editor so the two stay aligned as the textarea is
  resized. The 1.7.1 editor-height fix is preserved — the gutter and syntax overlay remain pinned to the
  textarea's height, so neither the panel nor the line count can stretch the box.
- Note: the removed card's file-upload field is gone from this surface (paste the source instead); a new
  script's first version is still registered from the **Register** modal on the Scripts list.

## 1.7.1

- **Fix the code editor (1.7.0) confining the caret and scrollbar to the top portion of the box.** In a
  script longer than the visible rows, the textarea's scrollbar spanned only part of the editor and the
  caret could not reach past roughly the middle, so typing lower down misbehaved. The line-number gutter
  was a normal flex child with no height bound, so it grew to the full line count and — as the tallest
  child — stretched the `.pt-editor` box past the textarea's height (TeeBox's global `pre{max-height}`
  compounded it on the syntax overlay). The gutter and the syntax overlay are now absolute layers pinned
  to the box's top and bottom, so the **textarea alone sets the height**; both are clipped and
  scroll-synced to it. CSS-only change to `propertee-editor.css`; no behavior change to the highlighter,
  the builtin panel, or form submission.

- **Syntax-highlighting code editor in the admin script UI.** The script-content textareas (register,
  add-version, edit-source) are now ProperTee code editors ported from the ProperTee playground:
  syntax highlighting (keywords, builtins, strings, numbers, comments, operators), a line-number
  gutter, and Tab / auto-indent / `Ctrl`+`/` comment shortcuts. Each editor carries a **built-in
  function reference panel** — the 59 builtins by category; click one for its signature, description,
  return/failure notes, and a runnable sample, then **Insert** to drop `NAME()` at the cursor. The
  highlighter and the builtin catalog are ported verbatim; run/debug features were intentionally left
  out. Editors keep the plain `<textarea>` as the form field (form submit and a no-JS fallback both
  still work). Assets are inlined (TeeBox serves no static files); the heavier JS loads only on the
  two editor pages, so the dashboard and login page stay lean.

## 1.6.0

- **Embedded ProperTee runtime upgraded 0.2.0 → 0.5.0 (spec v0.6.0 → v0.9.0).** TeeBox now bundles
  [`propertee2-java`](https://github.com/flatide/propertee2-java) 0.5.0, picking up three spec batches.
  TeeBox's own HTTP API, embeddable client, and host behavior are **unchanged** (no application-code
  change; the full suite passes on 0.5.0), but the **language your scripts run in has breaking
  changes** — review scripts before upgrading (canonical migration notes: propertee2-java
  `docs/LANGUAGE.md` §Changelog):
  - ⚠️ **spec v0.7.0 (breaking):** non-boolean `if`/`loop` conditions now error (`Condition requires a
    boolean value`); `and`/`or` short-circuit (right operand not evaluated when the left decides);
    single-arg `RANDOM(max)` removed (use `RANDOM(0, max - 1)`); `SLICE(arr, start, count)` — the third
    arg is a **count**, not an end index (migrate `SLICE(a, s, e)` → `SLICE(a, s, e - s + 1)`); `LEN` on
    a non-collection errors.
  - ⚠️ **spec v0.8.0 (breaking):** first-class `null` — `null` is a reserved word, and `JSON_PARSE` no
    longer normalizes JSON `null` to `{}` (round-trips are now lossless).
  - **spec v0.9.0 (nearly non-breaking):** Lua-style `elseif` added; `elseif` becomes reserved.
- HTTP builtins, task-output merge, access logging, version display, and the multi-user admin UI from
  earlier releases are unaffected.

## 1.5.0

- **Multi-user admin UI with per-script ownership.** The `/admin` HTML UI now supports multiple named
  users with roles (`admin` / `user`) instead of a single config admin. Two files under
  `dataDir/users/` back it: **`users.json`** (the roster — an array of `{username, role}`,
  operator-managed and hand-edited, read fresh per login) and **`credentials.json`** (password hashes,
  TeeBox-managed). A user has no password until **first login**, when the password they type is hashed
  (**PBKDF2-HMAC-SHA256**, per-user salt, constant-time verify) and stored — plaintext is never kept.
  Sessions now carry `{username, role}`.
- **Ownership authorization.** Each script records an `owner` (the UI user that first registered it).
  Admins may act on any script; a regular `user` may only **modify / run / kill-tasks on scripts they
  own**, and may register new scripts (becoming owner). Enforcement is server-side in `AdminHandler`
  (403 on violation; `/admin/shutdown` is admin-only), and the UI hides buttons the viewer can't use.
  When a roster exists the **entire `/admin` UI requires login — GET reads (script source, run/task
  output) are gated, not only mutations** (the login page stays open). The `/api/*` namespaces are
  **unchanged** — token-gated and unrestricted (no ownership checks); API-registered scripts have no
  owner (admin-only in the UI).
- **Bootstrap & compatibility.** `adminUser`/`adminPassword` now *seed* the roster: when it's empty and
  `adminUser` is set, `{adminUser, admin}` is created (with `adminPassword` as the initial hashed
  credential if provided). Login is required exactly when a roster exists; with no roster (and no
  `adminUser`) the UI stays fully open. Note: a deployment that set only `adminUser` (no password) was
  previously open and now requires that admin to log in (password set on first login).

## 1.4.0

- **HTTP builtins (`HTTP_GET`, `HTTP_POST`, `HTTP`) now work in embedded ProperTee scripts.** They were
  missing from the ProperTee v2 runtime's builtin catalog, so HTTP calls were dead; the runtime
  ([`propertee2-java`](https://github.com/flatide/propertee2-java)) restored them and TeeBox now bundles
  that fix. Each returns the v1 Result shape `{status, ok, value:{status, body, headers}}` — a non-2xx
  response is `ok=false` with the real status/body, a transport failure is `ok=false` with `status=0`;
  `HTTP_POST` serializes an object body to JSON. They run off the cooperative baton (`Coop.blocking`),
  through `TeeBoxPlatformProvider`'s host HTTP, so concurrent `multi` workers aren't stalled. No TeeBox
  application-code change was needed — covered by a new end-to-end test.
- **API access logging is now scoped to the `/api` context only.** The per-request access log
  (added in 1.3.0) previously also covered the `/admin` operator HTML UI; it now logs only `/api` — the
  JSON API called by external/upstream servers (client + publisher + admin API). `/admin`, `/health`,
  and `/` are unlogged.

## 1.3.0

- **Per-request API access logging.** The `/api` and `/admin` contexts now emit one access-log line
  per request on a dedicated `access` logger — method, path (+query), client IP (honoring
  `X-Forwarded-For`), response status, and elapsed ms — e.g.
  `GET /api/client/runs?limit=10 from 127.0.0.1 -> 200 (4ms)`. Emitted in a `finally`, so it fires on
  success and error alike (a handler that threw before sending headers logs `-> no-response` at
  `warn`). Request/response bodies are deliberately **not** logged (they can carry API tokens, script
  source, or large payloads). `/health` and `/` are left unlogged to avoid load-balancer/static noise.
  Operators can retune or silence it independently in `log4j2.xml`
  (`<Logger name="access" level="WARN"/>`).
- **The TeeBox version is now displayed at runtime.** The build version is baked into a classpath
  resource and surfaced in the startup banner (log + stdout: `TeeBox <version> listening on ...`), the
  admin UI top-nav (`TeeBox v<version>`, on every page), and the system API
  (`SystemInfo.teeboxVersion` via `GET /api/admin/system`).

## 1.2.0

- **Run-output endpoints now also return external task (`SHELL`) output, merged into the response.**
  A run's script `PRINT` output and the stdout/stderr of the `SHELL` tasks it spawns are captured
  separately (script output in an in-memory ring buffer; task output on disk under the task dir), so
  the client previously had no client-scoped way to read task output — only the admin task endpoint
  exposed it, and only as a 4 KB tail. `GET /api/client/runs/{runId}/stdout` (and `/stderr`) now add:
  - `taskLines` / `taskLineCount` — the merged task output of the run, in spawn order. Most scripts
    run a single `SHELL`, so this is simply that command's output, fetched by `runId` alone.
  - `taskCount` and a `tasks` breakdown (`taskId, command, status, exitCode, lineCount`) to attribute
    lines when more than one task ran.
  - `taskLinesTruncated` — whether the line cap dropped earlier lines.

  The existing `lines` / `lineCount` (script `PRINT` output) are unchanged, so this is backward
  compatible.
- **Task output is tailed to its last 200 lines by default**, mirroring the script-output ring buffer
  (`RunRegistry.MAX_LOG_LINES`). Override per request with `?taskLines=N` (`<= 0` disables the line
  cap); a 1 MB per-task byte cap remains underneath as a disk-read guard so even an uncapped request
  can't load a multi-GB task into one response.
- **Embeddable client (`TeeBoxClient`):** new `getRunTaskStdoutLines(runId)` /
  `getRunTaskStderrLines(runId)` convenience accessors, plus `getRunStdout`/`getRunStderr` and the
  task-line accessors gain a `maxTaskLines` overload. `getRunStdoutLines`/`getRunStderrLines` continue
  to return only the script lines. Still Java 7 bytecode (loads on Java 7+).
- **Test coverage:** end-to-end tests through the deployable client for single-SHELL merge + line cap,
  multiple sequential SHELL tasks (spawn order + breakdown), and parallel `multi`/`thread` SHELL tasks
  (set membership, non-flaky).

## 1.1.2

- **Fix `Cannot mark persisted: not terminal` crash during task recovery.** A persisted task
  whose `meta.json` had no status and no lifecycle (older data or an interrupted write) crashed
  `init()` / disk load: a null status was inferred as terminal-persistable, but its rebuilt
  lifecycle is ACTIVE. Recovery now treats a null/unknown status as not-yet-terminal, and
  `markPersisted()` is guarded by the lifecycle invariant (only when actually terminal) at every
  recovery call site, so the same exception can't recur for a future unknown status.
- **Restore v1 lowercase task-status metadata compatibility.** v2's `TaskStatus` dropped the gson
  `@SerializedName` annotations, so legacy `"status":"running"` metadata read as `null` (and was
  then re-finalized, losing the original status). A `TaskStatus` gson adapter now (de)serializes by
  the lowercase `value()` form — tolerant of both the lowercase value and the uppercase enum name,
  writing the lowercase v1 wire form — so v1 task metadata recovers to the correct status.

## 1.1.1

- **`THUMBNAIL` now restricts its source and destination paths to the configured allowed roots** —
  the same boundary `STREAM_FILE` enforces (`propertee.teebox.streamRoots`, default = the run data
  dir). Each path is canonicalized and must resolve inside a root (the source must also be an
  existing file); anything outside is rejected with a `Result.error`. `THUMBNAIL` is now registered
  only when that allowed-roots policy is present (as `STREAM_FILE` already was). Addresses the 1.1.0
  note about `THUMBNAIL` touching arbitrary filesystem paths.

## 1.1.0

- **New host builtin `THUMBNAIL(srcPath, destPath, maxWidth, [maxHeight])`** for the embedded
  ProperTee (a TeeBox-only builtin, not part of the ProperTee language). Scales an image —
  anything `ImageIO` can read (PNG/JPEG/...) — to fit within the given bounds preserving aspect
  ratio (never upscaling) and writes a PNG, returning `{path, width, height}` on success or a
  `Result.error` on a missing/unreadable image or bad arguments. It runs **off the cooperative
  baton** (registered via the propertee2 §3.1 blocking-external contract), so the disk + CPU work
  never stalls concurrent `multi` workers.
  - Reads/writes the given filesystem paths directly (like the other file builtins) — restrict
    paths at the deployment layer when running untrusted scripts.

## 1.0.0

**TeeBox now runs on the ProperTee v2 runtime (`propertee2`).**

- Switched the embedded engine from ProperTee v1 (`propertee-java` — Java 7/8, stepper
  runtime) to ProperTee v2 (`propertee2-java` — the Java 25 virtual-thread / cooperative
  runtime). The composite build now includes `../propertee2-java`.
- **Requires Java 25** at build and runtime — v2 uses virtual threads (Project Loom) and
  `ScopedValue`. Deploy targets that install a runtime separately must use a Java 25
  build. The `-with-runtime` bundle now defaults to OpenJDK 25.0.2 Linux x86_64
  (`defaultRuntimeLinuxX64Url`/`Sha256` in `build.gradle`, overridable via
  `propertee.teebox.runtimeLinuxX64Url`); was JDK 21.0.2.
- **No TeeBox application code changed.** v2 exposes the same `com.flatide.*` API surface
  TeeBox links against (the `com.flatide.task` engine, the `interpreter`/`scheduler`
  façade, `platform`/`runtime`/`core`/`parser`). The only repo changes are
  `settings.gradle` (the runtime it includes) and `build.gradle` (Java 25 toolchain).
- Reverting to the v1 runtime only requires pointing `settings.gradle` back at
  `../propertee-java` and dropping the toolchain to Java 17.

The last release on the ProperTee v1 runtime is tagged **`v0.12.0-propertee-v1`**.

## 0.12.0

- Webhook MVP; dist rebuild. Last release on the ProperTee v1 runtime.
