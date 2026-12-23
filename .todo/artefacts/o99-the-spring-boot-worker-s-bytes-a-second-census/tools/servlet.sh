#!/usr/bin/env bash
# servlet.sh CLASSPATH OUTDIR [JAVA-FLAGS...]: the hello-servlet one-source Worker compiled
# into OUTDIR (worker.wasm, worker.js), as its build.sh compiles it.
set -u
W=${CHECKOUT:?the checkout}
cp="$1"; out="$2"; shift; shift
mkdir -p "$out"
( cd "$out" && SOURCE_DATE_EPOCH=1767225600 timeout 900 java "$@" -cp "$cp" am.ik.rontolisp.cli.RontoLispCli "$W/examples/java/hello-servlet/src/main/java/HelloServlet.java" \
  --java-source-path "$W/servlet-httpserver/src/main/java" \
  --java-source-dep jakarta.servlet:jakarta.servlet-api:6.1.0 \
  -o "$out/worker.wasm" --no-wasi --host-output --optimize=closed --emit-worker-entry </dev/null >"$out/build.log" 2>&1 )
echo "exit=$? $out/worker.wasm $(stat -c %s "$out/worker.wasm" 2>/dev/null) B, gzip -9 $(gzip -9 -n -c "$out/worker.wasm" 2>/dev/null | wc -c) sha $(sha256sum "$out/worker.wasm" 2>/dev/null | cut -c1-16)" | tee "$out/worker.done"
