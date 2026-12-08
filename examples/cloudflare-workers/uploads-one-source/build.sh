#!/usr/bin/env bash
# Compile the Worker's module. There is no Java in this directory: the program is
# examples/java/uploads's Uploads.java ITSELF -- a page with a form whose files a
# servlet keeps with Part.write, which a JDK runs and Tomcat deploys as it stands --
# compiled for a host that CALLS an export instead of handing over a socket.
#
# Where a part goes is not the program's business: servlet-httpserver-blobstore on the
# source path is the PartStore the server finds, which writes a part to the object of
# its name in the container of wasi:blobstore its multipart configuration's location
# names, "uploads". The generated glue answers that interface with the Worker's R2
# bucket bound as "uploads" (wrangler.jsonc).
#
# --no-wasi: the Worker calls the exported entry point directly. wasi:blobstore's
#   containers and values and the wasi:io streams of their bodies are imported
#   through the canonical ABI, as a component's core module imports them, and the
#   glue lifts and lowers them.
# --host-boundary=streaming: an upload is any file, so the bodies leave the JSON
#   envelope, which carries text, and cross as octets.
# --host-output: what the program prints is the Worker's log.
# --optimize=closed: a Worker bundle has a size limit. The program starts no thread and a
#   request's thread runs to its end on the host's call, so no function is compiled a
#   second time to be suspended.
# --emit-worker-entry: src/worker.js, the glue (CHECKED IN and pinned by
#   HostGlueEmitterTest, so regenerate it here rather than editing it), and
#   src/index.js beside it, written once and yours to edit.
# --java-source-path / --java-source-dep: the libraries, read as source -- the
#   container, the part store and the Blobstore of rontolisp-java-wasi-blobstore from
#   this checkout, the Servlet API's sources jar from the local Maven repository or
#   Maven Central -- and the program's own tree, where its annotated classes are found.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
repo_root="$(cd "$here/../../.." && pwd)"

jar="$repo_root/target/rontolisp-0.1.0-SNAPSHOT-exec.jar"
if [[ ! -f "$jar" ]]; then
  echo "JAR not found: $jar" >&2
  echo "Build it first from the repo root: ./mvnw clean package" >&2
  exit 1
fi

sources="$repo_root/servlet-httpserver/src/main/java"
sources="$sources:$repo_root/servlet-httpserver-blobstore/src/main/java"
sources="$sources:$repo_root/servlet-httpserver-blobstore/src/main/resources"
sources="$sources:$repo_root/rontolisp-java-wasi-blobstore/src/main/java"
sources="$sources:$repo_root/rontolisp-java-wasi-blobstore/src/main/resources"
sources="$sources:$repo_root/rontolisp-java-wit/src/main/java"

echo "compiling ../../java/uploads/src/main/java/uploads/Uploads.java -> src/worker.wasm + src/worker.js + src/index.js"
java -jar "$jar" "$repo_root/examples/java/uploads/src/main/java/uploads/Uploads.java" \
  --java-source-path "$sources" \
  --java-source-dep jakarta.servlet:jakarta.servlet-api:6.1.0 \
  -o "$here/src/worker.wasm" --no-wasi --host-boundary=streaming --host-output --optimize=closed --emit-worker-entry

ls -l "$here/src/worker.wasm" "$here/src/worker.js" "$here/src/index.js"
echo "done. Run it with:  npx wrangler dev"
