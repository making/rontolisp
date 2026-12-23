#!/usr/bin/env bash
# recompile.sh CLASSPATH EXAMPLE-DIR WHICH OUTDIR [KEY=VALUE...]: the worker (WHICH=worker) or the
# component (WHICH=<finalName>) execution of a built example again, with the compiler of
# CLASSPATH, into OUTDIR (WHICH.wasm with its glue); parameters of the execution's status line
# replaced by KEY=VALUE (optimize=size, startupImage=off, ...). JAVA_FLAGS adds JVM options.
set -u
S=${O99:?a scratch directory holding tools/, req/, ex/, ex-spring/ and corpus/}
cp="$1"; ex="$2"; which="$3"; out="$4"; shift 4
mkdir -p "$out"
status="$out/$which.wasm.status"
cp "$ex/target/rontolisp/$which.wasm.status" "$status"
for kv in "$@"; do
  key="${kv%%=*}"; value="${kv#*=}"
  sed -i "1s/\(^\| \)$key=[^ ]*/\1$key=$value/" "$status"
done
/usr/bin/time -v timeout 3000 java -Xmx12g ${JAVA_FLAGS:-} \
  -cp "$S/tools/drv:$cp" Recompile "$status" "$ex/src/main/java" "$out/$which.wasm" </dev/null >"$out/$which.log" 2>&1
echo "exit=$? $out/$which.wasm [$*] $(stat -c %s "$out/$which.wasm" 2>/dev/null) B, gzip -9 $(gzip -9 -n -c "$out/$which.wasm" 2>/dev/null | wc -c) sha $(sha256sum "$out/$which.wasm" 2>/dev/null | cut -c1-16); $(grep -E 'Elapsed|User time|Maximum resident' "$out/$which.log" | tr -s ' \t' ' ' | tr '\n' ';')" | tee "$out/$which.done"
