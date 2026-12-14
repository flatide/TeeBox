# TeeBox Deployment

This bundle runs TeeBox without Gradle.

## Build the bundle

```bash
./gradlew teeBoxZip
```

This produces the default GitHub release artifact without a bundled Java runtime.

If you explicitly want a Linux x86_64 Java 25 runtime bundled into the zip:

```bash
./gradlew fetchRuntimeLinuxX64 teeBoxZipWithRuntime
```

By default this downloads the official OpenJDK 25.0.2 Linux/x64 archive from `download.java.net` and verifies its SHA-256.

Override only if needed:

```bash
./gradlew fetchRuntimeLinuxX64 teeBoxZipWithRuntime \
  -Dpropertee.teebox.runtimeLinuxX64Url=https://example.com/java21-runtime-linux-x64.tar.gz \
  -Dpropertee.teebox.runtimeLinuxX64Sha256=<sha256>
```

Environment-variable alternatives:

- `PROPERTEE_TEEBOX_RUNTIME_LINUX_X64_URL`
- `PROPERTEE_TEEBOX_RUNTIME_LINUX_X64_SHA256`

Output:

```text
build/distributions/propertee-teebox-dist.zip
build/distributions/propertee-teebox-dist-with-runtime.zip
```

## Deploy on another server

1. Copy `propertee-teebox-dist.zip` to the target server.
2. Unzip it.
3. Download a Linux x86_64 Java 25 runtime archive separately.
4. Create a `runtime/` directory under the unzipped TeeBox root and unpack the runtime there so `runtime/bin/java` exists.
5. Edit `conf/teebox.properties`.
6. Create the configured `dataDir` directory.
7. Start the server:

```bash
./bin/run-teebox.sh
```

The deployed directory should look like:

```text
propertee-teebox-dist/
  bin/
  conf/
  lib/
  runtime/
    bin/java
```

If you choose to use the optional bundled artifact instead:

1. Build `propertee-teebox-dist-with-runtime.zip`.
2. Copy and unzip it on the target server.
3. Edit `conf/teebox.properties`.
4. Start the server:

```bash
./bin/run-teebox.sh
```

On Windows:

```cmd
bin\run-teebox.bat
```

The scripts accept extra CLI arguments and respect:

- `PROPERTEE_TEEBOX_CONFIG`
- `JAVA_HOME`
- `JAVA_OPTS`

## Run shell commands on a worker

Shell workers connect to the coordinator's existing HTTP port. They open no listening ports. Remote execution is disabled by default. In the coordinator's `conf/teebox.properties`, list the worker names and replace each token placeholder with a distinct, nonempty secret.

```properties
propertee.teebox.shellHosts=node1,node2
propertee.teebox.shellWorkerToken.node1=<unique-secret-for-node1>
propertee.teebox.shellWorkerToken.node2=<unique-secret-for-node2>
propertee.teebox.shellWorkerTimeoutMs=30s
```

TeeBox binds to loopback by default. Make the worker API reachable through an HTTPS reverse proxy (recommended) or bind TeeBox to an internal interface. Restrict network access and protect the admin UI and the client, publisher, and admin APIs when exposing that port.

Install the current bundle and Java 25 on each Unix worker. Replace any file-based worker during the upgrade. Set `TEEBOX_SHELL_WORKER_TOKEN` in the worker service's environment to that host's configured token. Start it as a non-root user with the coordinator URL and its own host name. Use the HTTPS URL when connecting through a proxy. The optional third argument sets parallelism (default 4).

```sh
bin/run-shell-worker.sh http://teebox.internal:18080 node1
```

Keep the coordinator's `dataDir` and each worker's `java.io.tmpdir` on local disk. Workers can use independent UIDs and need no shared tasks directory. Use NFS only for files a command needs to share. Such commands can still encounter NFS delays.

The worker removes `TEEBOX_SHELL_WORKER_TOKEN` from the child environment to prevent accidental inheritance. Commands run with the worker's UID and share its OS permissions. Run trusted scripts only and isolate workers for different trust domains.

Use `SHELL("hostname", SHELL_HOST("node1"))` for remote execution. Ordinary `SHELL` calls run locally. From enqueue until claim, every valid claim request or accepted update for the target host resets the task's inactivity timer (default 30 seconds). A busy host can keep work queued longer. After claim, only accepted updates for that task reset its timer. Expiry marks it `LOST`. Configure a run timeout if you need to bound the whole run.

A disconnected worker attempts to stop its process, but commands can survive an outage. Check the command's effects before submitting it again. TeeBox never replays the command or moves it to the local host.

## Notes

- The deployment jar is `lib/propertee-teebox.jar`.
- `teeBoxZip` is the recommended GitHub release artifact. It does not include a Java runtime.
- If `runtime/bin/java` exists in the deployed bundle, `run-teebox.sh` uses it before `JAVA_HOME` or system `java`.
- The default bundled runtime source is the official OpenJDK 25.0.2 Linux/x64 archive from `download.java.net`.
- `fetchRuntimeLinuxX64` unpacks downloads into `build/runtime-linux-x64/`.
- `teeBoxZipWithRuntime` is optional and mainly useful for local packaging or controlled internal distribution.
- System properties in `JAVA_OPTS` override values from `conf/teebox.properties`.
- The server exposes the `/admin` HTML UI, `/health`, and the `/api/client/*`, `/api/publisher/*`, `/api/admin/*`, and `/api/worker/{host}/*` JSON endpoints.
- For split credentials, use `propertee.teebox.clientApiToken`, `propertee.teebox.publisherApiToken`, and `propertee.teebox.adminApiToken`.
