#!/usr/bin/env bash
# Compile the Worker's module: Uploads.java, whose files are kept through
# wasi:blobstore with the Blobstore of rontolisp-java-wasi-blobstore.
#
# --no-wasi: the Worker calls the exported entry point directly. wasi:blobstore's
#   containers and values and the wasi:io streams of their bodies are imported
#   through the canonical ABI, as a component's core module imports them, and the
#   glue answers them over the Worker's R2 buckets: the container "uploads" is the
#   binding of that name (wrangler.jsonc).
# --host-boundary=streaming: an upload is any file, so the bodies leave the JSON
#   envelope, which carries text, and cross as octets.
# --host-output: what the program prints is the Worker's log.
# --optimize=closed: a Worker bundle has a size limit. The program starts no thread and a
#   request's thread runs to its end on the host's call, so no function is compiled a
#   second time to be suspended.
# --emit-worker-entry: src/worker.js, the glue (CHECKED IN and pinned by
#   HostGlueEmitterTest, so regenerate it here rather than editing it), and
#   src/index.js beside it, written once and yours to edit.
# --java-source-path: rontolisp-java-wit and rontolisp-java-wasi-blobstore read as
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
api="$api:$repo_root/rontolisp-java-wasi-blobstore/src/main/java"
api="$api:$repo_root/rontolisp-java-wasi-blobstore/src/main/resources"

echo "compiling Uploads.java -> src/worker.wasm + src/worker.js + src/index.js"
java -jar "$jar" "$here/Uploads.java" --java-source-path "$api" \
  -o "$here/src/worker.wasm" --no-wasi --host-boundary=streaming --host-output --optimize=closed --emit-worker-entry

ls -l "$here/src/worker.wasm" "$here/src/worker.js" "$here/src/index.js"
echo "done. Run it with:  npx wrangler dev"
