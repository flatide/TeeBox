#!/bin/sh
set -eu

BASE_DIR=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
JAR_FILE="$BASE_DIR/lib/propertee-teebox.jar"
BUNDLED_JAVA="$BASE_DIR/runtime/bin/java"

if [ -x "$BUNDLED_JAVA" ]; then
    JAVA_BIN="$BUNDLED_JAVA"
elif [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
    JAVA_BIN="$JAVA_HOME/bin/java"
else
    JAVA_BIN="java"
fi

if [ ! -f "$JAR_FILE" ]; then
    echo "TeeBox server jar not found: $JAR_FILE" >&2
    exit 1
fi

exec "$JAVA_BIN" ${JAVA_OPTS:-} -cp "$JAR_FILE" com.flatide.teebox.ShellWorker "$@"
