#!/usr/bin/env bash
# answers.sh LIST DIR...: the Worker of each DIR (worker.js, worker.wasm) answering the
# requests of req/LIST-requests.txt under node, into DIR/requests.out; then every DIR's
# answers against the first's.
S=${O99:?a scratch directory holding tools/, req/, ex/, ex-spring/ and corpus/}
list="$1"; shift
for d in "$@"; do
  timeout 300 node "$S/tools/requests.mjs" "$d" "$S/req/$list-requests.txt" </dev/null > "$d/requests.out" 2> "$d/requests.err"
  echo "$d exit $? lines $(wc -l < "$d/requests.out") $(tail -1 "$d/requests.err")"
done
first="$1"; shift
for d in "$@"; do
  if cmp -s "$first/requests.out" "$d/requests.out"; then echo "$d answers as $first"; else echo "$d DIFFERS from $first"; fi
done
