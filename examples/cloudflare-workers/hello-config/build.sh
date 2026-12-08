#!/usr/bin/env bash
# Compile the Worker's module: Greeting.java, whose settings are read through
# wasi:config/store with the Config of rontolisp-java-wasi-config.
#
# --no-wasi: the Worker calls the exported entry point directly. wasi:config's
#   results and options are imported through the canonical ABI, as a component's
#   core module imports them, and the glue answers them from the Worker's env: its
#   variables (wrangler.jsonc) and secrets (.dev.vars, `wrangler secret put`).
# --host-output: what the program prints is the Worker's log.
# --optimize=closed: a Worker bundle has a size limit. The program starts no thread and a
#   request's thread runs to its end on the host's call, so no function is compiled a
#   second time to be suspended.
# --emit-worker-entry: src/worker.js, the glue (CHECKED IN and pinned by
#   HostGlueEmitterTest, so regenerate it here rather than editing it), and
#   src/index.js beside it, written once and yours to edit.
# --java-source-path: rontolisp-java-wit and rontolisp-java-wasi-config read as
#   source, the latter's resources (the WIT, the provider a JDK finds) included.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
repo_root="$(cd "$here/../../.." && pwd)"

jar="$repo_root/target/rontolisp-0.1.0-SNAPSHOT-exec.jar"
if [[ ! -f "$jar" ]]; then
  echo "JAR not found: $jar" >&2
  echo "Build it first from the repo root: ./mvnw clean package" >&2
  exit 1
fi

api="$repo_root/rontolisp-java-wit/src/main/java"
api="$api:$repo_root/rontolisp-java-wasi-config/src/main/java"
api="$api:$repo_root/rontolisp-java-wasi-config/src/main/resources"

echo "compiling Greeting.java -> src/worker.wasm + src/worker.js + src/index.js"
java -jar "$jar" "$here/Greeting.java" --java-source-path "$api" \
  -o "$here/src/worker.wasm" --no-wasi --host-output --optimize=closed --emit-worker-entry

ls -l "$here/src/worker.wasm" "$here/src/worker.js" "$here/src/index.js"
echo "done. Run it with:  npx wrangler dev"
