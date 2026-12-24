#!/bin/bash
# alt.sh ROUNDS A.cwasm B.cwasm [C.cwasm...]: CPU seconds of alternating runs, one line a round, then the medians
S="$(dirname "$0")"
rounds="$1"; shift
declare -A all
for r in $(seq 1 "$rounds"); do
  line=""
  for m in "$@"; do
    t=$($S/cpu.sh "$m")
    all[$m]="${all[$m]} $t"
    line="$line $t"
  done
  echo "round $r:$line  (load $(cut -d' ' -f1 /proc/loadavg))"
done
for m in "$@"; do
  echo "$m median $(echo ${all[$m]} | tr ' ' '\n' | sort -n | awk '{a[NR]=$1} END {print (NR%2)? a[(NR+1)/2] : (a[NR/2]+a[NR/2+1])/2}') best $(echo ${all[$m]} | tr ' ' '\n' | sort -n | head -1)"
done
