#!/usr/bin/env bash
# compare.sh N OUTDIR LABEL=DIR...: first-request.mjs in fresh node processes, the Workers in
# turn, N rounds (so each sees the same load), then each one's min-median-max by phase:
# wall ms, this thread's CPU ms, the process's CPU ms. NODE_FLAGS go to node
# (--no-wasm-lazy-compilation: the functions compiled ahead), PATHS are the requests.
set -u
here="$(cd "$(dirname "$0")" && pwd)"
n="$1"; out="$2"; shift; shift
mkdir -p "$out"
for i in $(seq 1 "$n"); do
  for pair in "$@"; do
    label="${pair%%=*}"; dir="${pair#*=}"
    timeout 300 node ${NODE_FLAGS:-} "$here/first-request.mjs" "$dir" ${PATHS:-/ /hello/Spring /nope /} </dev/null >"$out/$label.$i.txt" 2>&1
  done
done
for pair in "$@"; do
  label="${pair%%=*}"
  python3 "$here/summary.py" "$label" "$out/$label".*.txt
done
uptime
