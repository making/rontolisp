#!/bin/bash
# perfc.sh N JAR...: per jar, the medians over N runs of HotSpot's class counters (ms): link self, verify self, define app classes
n=$1; shift
for i in $(seq $n); do for j in "$@"; do
  f=${TMPDIR:-/tmp}/hs.$$.data
  timeout 60 java -XX:+UsePerfData -XX:PerfDataSaveFile=$f -XX:+PerfDataSaveToFile -jar $j </dev/null >/dev/null
  echo "$j $(jstat -J-Djstat.showUnsupported=true -snap file://$f | grep -E '^sun.cls.(classVerifyTime.self|classLinkedTime.self|defineAppClassTime.self|parseClassTime.self)=' | sed 's/.*=//' | tr '\n' ' ')"
done; done | python3 -c "
import sys,statistics,collections
d=collections.defaultdict(list)
for l in sys.stdin:
    p=l.split(); d[p[0]].append([int(x)/1e6 for x in p[1:]])
for j,v in d.items():
    print(j, ' '.join(f'{statistics.median(c):.1f}' for c in zip(*v)))
"
