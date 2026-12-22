#!/bin/bash
# worker-fresh.sh ROUNDS DIR [PATH...]: the Worker variants DIR/{lz4,base,new} (worker.js, worker.wasm each), each
# in a node process of its own ROUNDS times in turn by the o29 artefacts' boot-probe/first-request.mjs
# (FIRST_REQUEST names it): the instance's making and the first request, median and least of the wall time and
# of the thread's CPU.
rounds=$1; dir=$2; shift 2
probe=${FIRST_REQUEST:?the path of first-request.mjs}
tmp=$(mktemp -d)
for r in $(seq "$rounds"); do
  for v in lz4 base new; do
    SETTLE_MS=0 timeout 120 node "$probe" "$dir/$v" "$@" </dev/null >> "$tmp/$v.txt" 2>> "$tmp/$v.err"
  done
done
python3 - "$tmp" "$(basename "$dir")" <<'PY'
import sys, json
tmp, name = sys.argv[1], sys.argv[2]
for v in ('lz4', 'base', 'new'):
    inst = []; instc = []; first = []; firstc = []
    for line in open(f'{tmp}/{v}.txt'):
        if line.startswith('RESULT'):
            r = json.loads(line[len('RESULT'):].strip())
            inst.append(r['phases']['instance']['wall']); instc.append(r['phases']['instance']['thread'])
            first.append(r['requests'][0]['wall']); firstc.append(r['requests'][0]['thread'])
    med = lambda a: sorted(a)[len(a) // 2] if a else float('nan')
    mn = lambda a: min(a) if a else float('nan')
    print(f"{name:20s} {v:5s} n={len(inst)} instance wall median {med(inst):7.1f} min {mn(inst):7.1f} | thread CPU median {med(instc):7.1f} min {mn(instc):7.1f} || first request wall median {med(first):7.1f} min {mn(first):7.1f} | thread CPU median {med(firstc):7.1f}")
PY
