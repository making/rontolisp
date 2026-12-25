#!/bin/bash
# fuzz.sh CLASSPATH SEED N OUTDIR: N random integer trees (fuzz.py), the interpreter's output against wasm at the
# default and the size level. CLASSPATH: target/classes, or a jar with patched classes in front of it.
cp="$1"; seed="$2"; n="$3"; o="$4"; mkdir -p "$o"; f="$o/f$seed"
python3 -B "$(dirname "$0")/fuzz.py" "$seed" "$n" "$f.lisp" || exit 1
run() { timeout 900 java -cp "$cp" am.ik.rontolisp.cli.RontoLispCli "$@" </dev/null; }
run "$f.lisp" > "$f.interp" || { echo "seed $seed: the interpreter failed"; exit 1; }
for level in default size; do
  opt=""; [ $level = size ] && opt="--optimize=size"
  run "$f.lisp" -o "$f.$level.wasm" $opt || { echo "seed $seed $level: compile failed"; exit 1; }
  timeout 300 wasmtime run "$f.$level.wasm" </dev/null > "$f.$level.out" 2>&1 || echo "seed $seed $level: exit $?"
  if cmp -s "$f.interp" "$f.$level.out"; then echo "seed $seed $level: $(grep -c . "$f.interp") lines agree"
  else echo "seed $seed $level: DIFFERS at"; diff "$f.interp" "$f.$level.out" | head -6; fi
done
