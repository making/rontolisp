#!/usr/bin/env bash
# corpus.sh OUTDIR CLASSPATH [NAME-FILTER]: every program of corpus/corpus.txt compiled to
# OUTDIR/<name>.wasm with the compiler on CLASSPATH, JOBS (default 6) at a time; a line per
# program: name, exit, bytes, gzip -9 bytes, sha-256 (16 hex), seconds.
S=${O99:?a scratch directory holding tools/, req/, ex/, ex-spring/ and corpus/}
W=${CHECKOUT:?the checkout}
out="$1"; cp="$2"; only="${3:-}"
mkdir -p "$out"
run() {
  IFS='|' read -r name file libs flags jvm <<< "$1"
  start=$(date +%s.%N)
  mkdir -p "$out/$name.d"
  case "$file" in /*) src="$file";; sed/*) src="$S/corpus/$file";; *) src="$W/$file";; esac
  abs=$(python3 -c "
import sys
W='$W'
parts=sys.argv[1].split()
out=[]
i=0
while i < len(parts):
    if parts[i]=='--java-source-path':
        out.append(parts[i]); out.append(':'.join(p if p.startswith('/') else W+'/'+p for p in parts[i+1].split(':'))); i+=2
    else:
        out.append(parts[i]); i+=1
print(' '.join(out))" "$libs")
  ( cd "$out/$name.d" && SOURCE_DATE_EPOCH=1767225600 timeout 1500 java --enable-native-access=ALL-UNNAMED -Xmx12g $jvm -cp "$cp" am.ik.rontolisp.cli.RontoLispCli "$src" $abs -o "$out/$name.wasm" $flags </dev/null > "$out/$name.out" 2> "$out/$name.err" )
  code=$?
  end=$(date +%s.%N)
  if [ -f "$out/$name.wasm" ]; then
    printf '%s exit=%s bytes=%s gzip=%s sha=%s %.0fs\n' "$name" "$code" "$(stat -c %s "$out/$name.wasm")" "$(gzip -9 -n -c "$out/$name.wasm" | wc -c)" "$(sha256sum "$out/$name.wasm" | cut -c1-16)" "$(echo "$end - $start" | bc)"
  else
    printf '%s exit=%s FAILED %.0fs\n' "$name" "$code" "$(echo "$end - $start" | bc)"
  fi
}
export -f run
export out cp S W
grep -v '^#' $S/corpus/corpus.txt | grep -E "${only:-.}" | xargs -P ${JOBS:-6} -d '\n' -I{} bash -c 'run "$@"' _ {} | sort > "$out/summary.txt"
echo done > "$out/done.txt"
