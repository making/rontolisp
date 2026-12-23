#!/usr/bin/env bash
# cicorpus.sh TAG CLASSPATH: the ci-spec corpus as one program (cicorpus/ci-corpus.lisp) compiled at
# the default level, at size, as a component at size and --no-wasi at size, into
# cicorpus/TAG-NAME.wasm; the first three run under wasmtime, their output kept.
S=${O99:?a scratch directory holding tools/, req/, ex/, ex-spring/ and corpus/}
v=$1; cp=$2
cd $S/cicorpus
one() {
  name=$1; run=$2; shift 2
  SOURCE_DATE_EPOCH=1767225600 LANG=C.UTF-8 timeout 2400 java -Xmx12g -cp $cp am.ik.rontolisp.cli.RontoLispCli ci-corpus.lisp -o $v-$name.wasm "$@" </dev/null > $v-$name.log 2>&1
  rc=$?
  lines=-; sha=-
  if [ "$run" = run ]; then
    timeout 900 wasmtime run -W exceptions=y --dir . $v-$name.wasm </dev/null > $v-$name.out 2> $v-$name.err
    lines=$(wc -l < $v-$name.out); sha=$(sha256sum < $v-$name.out | cut -c1-12)
  fi
  echo "$v $name exit=$rc $(stat -c %s $v-$name.wasm 2>/dev/null) gzip $(gzip -9 -n -c $v-$name.wasm 2>/dev/null | wc -c) sha $(sha256sum $v-$name.wasm 2>/dev/null | cut -c1-16) lines $lines out $sha"
}
one default run --optimize &
one size run --optimize=size &
one component-size run --component --optimize=size &
one nowasi-size norun --no-wasi --optimize=size &
wait
