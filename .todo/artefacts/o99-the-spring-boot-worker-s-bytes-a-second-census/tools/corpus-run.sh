#!/usr/bin/env bash
# corpus-run.sh BEFORE-DIR AFTER-DIR NAME...: each named corpus module of both directories run
# under wasmtime (stdin empty, 60 s), the two outputs and exit codes compared.
S=${O99:?a scratch directory holding tools/, req/, ex/, ex-spring/ and corpus/}
before="$1"; after="$2"; shift; shift
mkdir -p "$S/corpus/runs"
for name in "$@"; do
  for side in before after; do
    dir="$before"; [ "$side" = after ] && dir="$after"
    ( cd "$dir/$name.d" 2>/dev/null || cd "$dir"; timeout 60 wasmtime run -W gc=y,function-references=y,tail-call=y,exceptions=y -S cli=y "$dir/$name.wasm" </dev/null > "$S/corpus/runs/$name.$side.out" 2> "$S/corpus/runs/$name.$side.err"; echo "exit=$?" >> "$S/corpus/runs/$name.$side.out" )
  done
  if cmp -s "$S/corpus/runs/$name.before.out" "$S/corpus/runs/$name.after.out"; then
    echo "same $name: $(wc -c < "$S/corpus/runs/$name.after.out") bytes of output, $(tail -1 "$S/corpus/runs/$name.after.out")"
  else
    echo "DIFFERENT $name"
  fi
done
