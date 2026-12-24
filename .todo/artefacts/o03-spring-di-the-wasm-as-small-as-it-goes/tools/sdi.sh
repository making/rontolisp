#!/bin/bash
# sdi.sh JAR OUTDIR NAME [flags...]: compile examples/java/spring-di of the checkout in $ROOT (default .) with
# JAR into OUTDIR/NAME.wasm, and print its bytes and gzip -9. $JVMOPTS go to the compiler's JVM.
jar=$1; outdir=$2; name=$3; shift 3
mkdir -p "$outdir"
export LANG=C.UTF-8
cd "${ROOT:-.}" || exit 1
/usr/bin/time -v -o "$outdir/$name.time" timeout 1200 java ${JVMOPTS} -jar "$jar" --java-source-path examples/java/spring-di/src/main/resources \
  --java-source-dep org.springframework:spring-context:7.1.0 \
  examples/java/spring-di/src/main/java/com/example/spring/Application.java "$@" -o "$outdir/$name.wasm" \
  < /dev/null > "$outdir/$name.out" 2> "$outdir/$name.err"
st=$?
f=$outdir/$name.wasm
printf '%-22s exit %s wall %s user %s rss %s size %s gz9 %s sha %s\n' "$name" "$st" \
  "$(grep 'Elapsed (wall' "$outdir/$name.time" | awk '{print $NF}')" \
  "$(grep 'User time' "$outdir/$name.time" | awk '{print $NF}')" \
  "$(grep 'Maximum resident' "$outdir/$name.time" | awk '{print $NF}')" \
  "$(stat -c %s "$f" 2>/dev/null)" "$(gzip -9 -n -c "$f" 2>/dev/null | wc -c)" "$(sha256sum "$f" 2>/dev/null | cut -c1-16)"
