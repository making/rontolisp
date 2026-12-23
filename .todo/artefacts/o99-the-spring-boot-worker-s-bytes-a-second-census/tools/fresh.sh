#!/usr/bin/env bash
# fresh.sh ROUNDS DIR...: the Worker of each DIR in a node process of its own, ROUNDS times in
# turn (first-request.mjs: / twice, then /nope): the instance's making and the first request,
# median and least of the thread's CPU, and the process's CPU of the first request.
S=${O99:?a scratch directory holding tools/, req/, ex/, ex-spring/ and corpus/}
rounds=$1; shift
tmp=$(mktemp -d $S/trace/fresh.XXXXXX)
for r in $(seq $rounds); do
  i=0
  for d in "$@"; do
    i=$((i+1))
    SETTLE_MS=0 timeout 120 node $S/tools/first-request.mjs "$d" / / /nope </dev/null >> $tmp/$i.txt 2>> $tmp/$i.err
  done
done
python3 - "$tmp" "$@" <<'PY'
import sys,json
tmp=sys.argv[1]
for i, d in enumerate(sys.argv[2:], 1):
    instc=[];firstc=[];firstp=[];init=[];only=[]
    for line in open(f'{tmp}/{i}.txt'):
        if line.startswith('RESULT'):
            r=json.loads(line[len('RESULT'):].strip())
            instc.append(r['phases']['instance']['thread']); init.append(r["phases"]["initialize"]["thread"])
            firstc.append(r['requests'][0]['thread']); firstp.append(r['requests'][0]['process']); only.append(r['firstRequestOnly']['thread'])
    med=lambda a: sorted(a)[len(a)//2] if a else float('nan')
    mn=lambda a: min(a) if a else float('nan')
    print(f"{d[-30:]:30s} n={len(instc)} thread CPU ms, median / least: instance {med(instc):6.1f} / {mn(instc):6.1f}, _initialize {med(init):6.1f} / {mn(init):6.1f}, the request alone {med(only):6.1f} / {mn(only):6.1f}, the first fetch {med(firstc):6.1f} / {mn(firstc):6.1f}; its process CPU {med(firstp):6.1f} / {mn(firstp):6.1f}")
PY
