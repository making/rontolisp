#!/bin/bash
# bcompile.sh JAR BENCHDIR OUTDIR TAG [JVM options...]: compile each program of BENCHDIR with JAR into
# OUTDIR/<Program>-TAG.wasm and precompile it for btime.py. $LEVEL is a flag of the compile (--optimize=size),
# $BENCHES the programs.
jar=$1; B=$2; out=$3; tag=$4; shift 4
mkdir -p "$out"
export LANG=C.UTF-8
for b in ${BENCHES:-FieldBench IntBench NullBench NullBench2 ArithBench Macro}; do
  timeout 600 java "$@" -jar "$jar" "$B/$b.java" ${LEVEL} -o "$out/$b-$tag.wasm" < /dev/null > "$out/$b-$tag.out" 2> "$out/$b-$tag.err" || echo "compile failed $b $tag"
  timeout 300 wasmtime compile "$out/$b-$tag.wasm" -o "$out/$b-$tag.cwasm" < /dev/null 2>> "$out/$b-$tag.err" || echo "precompile failed $b $tag"
  printf '%s-%s %s B\n' "$b" "$tag" "$(stat -c %s "$out/$b-$tag.wasm")"
done
