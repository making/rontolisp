#!/bin/bash
# fresh.sh ROUNDS IMAGE BASE MODULE...: each module instantiated in a node process of its own (fresh.mjs),
# ROUNDS times in turn; the median and least of the instantiate wall time and of the process's CPU over it.
# NODE_FLAGS for a tier alone (--liftoff-only, --no-liftoff).
here=$(cd "$(dirname "$0")" && pwd)
rounds=$1; image=$2; base=$3; shift 3
tmp=$(mktemp -d)
for r in $(seq "$rounds"); do
  for m in "$@"; do
    timeout 60 node $NODE_FLAGS "$here/fresh.mjs" "$image" "$base" "$m" </dev/null >> "$tmp/$(basename "$m").txt" 2>&1
  done
done
for m in "$@"; do
  python3 - "$tmp/$(basename "$m").txt" "$(basename "$m")" <<'PY'
import sys
rows = [l.split() for l in open(sys.argv[1]) if l.strip()]
wall = sorted(float(r[0]) for r in rows)
cpu = sorted(float(r[1]) for r in rows)
ok = all(r[2] == 'equal' for r in rows)
n = len(rows)
print(f"{sys.argv[2]}: {'equal' if ok else 'DIFFERS'} n={n} wall median {wall[n//2]:.2f} min {wall[0]:.2f}; cpu median {cpu[n//2]:.2f} min {cpu[0]:.2f}")
PY
done
