#!/bin/bash
# worker.sh JAR OUTDIR NAME LEVEL [flags...]: hello-mvcfn-spring's Worker by the CLI from the checkout in $ROOT
# (an absolute path), into OUTDIR/NAME/worker.wasm; LEVEL is closed, size or default.
jar=$1; outdir=$2; name=$3; level=$4; shift 4
R=${ROOT:?the checkout, an absolute path}
out=$outdir/$name
mkdir -p "$out"
export SOURCE_DATE_EPOCH=1767225600
export LANG=C.UTF-8
cd "$out" || exit 1
/usr/bin/time -v -o "$out/time.txt" timeout 1800 java ${JVMOPTS} -jar "$jar" "$R/examples/java/hello-mvcfn/src/main/java/HelloMvcfn.java" \
  --java-source-path "$R/examples/java/hello-mvcfn/src/main/resources:$R/servlet-httpserver/src/main/java" \
  --java-source-dep jakarta.servlet:jakarta.servlet-api:6.1.0 \
  --java-source-dep org.springframework:spring-webmvc:7.1.0 \
  -o "$out/worker.wasm" --no-wasi --host-output --optimize=$level --emit-worker-entry "$@" < /dev/null > "$out/out.txt" 2> "$out/err.txt"
st=$?
f=$out/worker.wasm
printf '%-26s exit %s wall %s user %s rss %s size %s gz9 %s sha %s\n' "$name" "$st" "$(grep 'Elapsed (wall' "$out/time.txt" | awk '{print $NF}')" \
  "$(grep 'User time' "$out/time.txt" | awk '{print $NF}')" "$(grep 'Maximum resident' "$out/time.txt" | awk '{print $NF}')" "$(stat -c %s "$f" 2>/dev/null)" "$(gzip -9 -n -c "$f" 2>/dev/null | wc -c)" "$(sha256sum "$f" 2>/dev/null | cut -c1-16)"
