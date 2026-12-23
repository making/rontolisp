#!/usr/bin/env bash
# trace.sh DIR LISTING: the Worker of DIR (worker.wasm, worker.js) under node 24 with
# --trace-wasm-compilation-times, its first GET / (then /nope); the functions compiled at the
# first GET, their bodies and machine code (trace-top.py against LISTING, the [func-size] lines).
S=${O99:?a scratch directory holding tools/, req/, ex/, ex-spring/ and corpus/}
d=$1; listing=$2
SETTLE_MS=0 timeout 300 stdbuf -oL node --trace-wasm-compilation-times $S/tools/first-request.mjs "$d" / /nope </dev/null > "$d/trace.txt" 2>&1
python3 $S/tools/trace-top.py "$d/trace.txt" "$listing" ${TOP:-12}
