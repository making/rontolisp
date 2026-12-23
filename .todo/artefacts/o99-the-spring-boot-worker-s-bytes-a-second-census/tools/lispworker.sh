#!/usr/bin/env bash
# lispworker.sh OUTDIR CLASSPATH NAME: the Lisp Worker example NAME compiled as its build.sh
# compiles it, with the compiler of CLASSPATH, into OUTDIR/NAME (worker.wasm and worker.js),
# and its answers to req/lisp-requests.txt.
set -u
S=${O99:?a scratch directory holding tools/, req/, ex/, ex-spring/ and corpus/}
W=${CHECKOUT:?the checkout}
v="$1"; cp="$2"; name="$3"
out="$v/$name"; mkdir -p "$out"
( cd "$out" && SOURCE_DATE_EPOCH=1767225600 timeout 900 java -cp "$cp" am.ik.rontolisp.cli.RontoLispCli "$W/examples/cloudflare-workers/$name/worker.lisp" -o "$out/worker.wasm" --no-wasi --optimize=size --emit-worker-entry </dev/null > "$out/build.log" 2>&1 )
echo "exit=$? $out/worker.wasm $(stat -c %s "$out/worker.wasm" 2>/dev/null) B, gzip -9 $(gzip -9 -n -c "$out/worker.wasm" 2>/dev/null | wc -c) sha $(sha256sum "$out/worker.wasm" 2>/dev/null | cut -c1-16)" | tee "$out/worker.done"
timeout 120 node "$S/tools/requests.mjs" "$out" "$S/req/lisp-requests.txt" </dev/null > "$out/requests.out" 2> "$out/requests.err"
echo "requests exit=$? lines $(wc -l < "$out/requests.out")"
