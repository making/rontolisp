#!/bin/bash
# fresh.sh ROUNDS NAME TAG...: the Worker NAME of each w/TAG, a node process of its own ROUNDS times in turn
# (first-request.mjs, the path / twice then /nope): the instance's making and the first request, median and least of
# the wall time and of the thread's CPU, and the second and third requests' thread CPU.
S=/nvme1n1-disk/rontolisp/.claude/scratch/o86r3
rounds=$1; name=$2; shift 2
tmp=$(mktemp -d $S/w/fresh.XXXXXX)
for r in $(seq $rounds); do
  for v in "$@"; do
    SETTLE_MS=0 timeout 120 node $S/tools/first-request.mjs $S/w/$v/$name / / /nope </dev/null >> $tmp/$v.txt 2>> $tmp/$v.err
  done
done
python3 - "$tmp" "$name" "$@" <<'PY'
import sys,json
tmp,name=sys.argv[1],sys.argv[2]
for v in sys.argv[3:]:
    inst=[];instc=[];first=[];firstc=[];firstp=[];second=[];third=[];comp=[];init=[]
    for line in open(f'{tmp}/{v}.txt'):
        if line.startswith('RESULT'):
            r=json.loads(line[len('RESULT'):].strip())
            inst.append(r['phases']['instance']['wall']); instc.append(r['phases']['instance']['thread'])
            comp.append(r["phases"]["compile"]["process"]); init.append(r["phases"]["initialize"]["thread"])
            first.append(r['requests'][0]['wall']); firstc.append(r['requests'][0]['thread']); firstp.append(r['requests'][0]['process'])
            second.append(r['requests'][1]['thread']); third.append(r['requests'][2]['thread'])
    med=lambda a: sorted(a)[len(a)//2] if a else float('nan')
    mn=lambda a: min(a) if a else float('nan')
    print(f"{name:20s} {v:6s} n={len(inst)} instance thread CPU median {med(instc):6.1f} min {mn(instc):6.1f} | first request thread CPU median {med(firstc):7.1f} min {mn(firstc):7.1f} process CPU median {med(firstp):7.1f} wall median {med(first):7.1f} | 2nd {med(second):5.1f} 3rd {med(third):5.1f} | compile process CPU {med(comp):6.1f} | _initialize thread CPU median {med(init):6.1f} min {mn(init):6.1f}")
PY
