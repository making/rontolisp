#!/bin/bash
# cli-worker2.sh JAR OUTDIR NAME [JVM options...]: the CLI's compile of a Worker that `mvn package` built before:
# EXAMPLES names the directory of the examples' built copies, and a copy's target/rontolisp status file names the
# source path and the options, so the module is `mvn package`'s byte for byte. NAME: spring-boot-webmvc,
# spring-boot-webmvc-left (the start-up left to the module), rest-controller, rest-controller-webmvc (its copy
# built -Pwebmvc), mvcfn-spring and mvcfn-spring-size (its copy built -Pspring, the wasm goal at closed and at
# size), hello-mvcfn-spring and hello-mvcfn-spring-size. FORCE_ENTRY=1 writes worker.js where the build did not.
# Writes OUTDIR/NAME/worker.wasm.
examples=${EXAMPLES:?the directory of the examples built copies}
jar=$1; outdir=$2; name=$3; shift 3
out=$outdir/$name
mkdir -p "$out"
export SOURCE_DATE_EPOCH=1767225600
export LANG=C.UTF-8
extra=()
image=
case $name in
  spring-boot-webmvc) ex=spring-boot-webmvc; status=worker.wasm.status; mainrel=com/example/Application.java ;;
  spring-boot-webmvc-left) ex=spring-boot-webmvc; status=worker.wasm.status; mainrel=com/example/Application.java; image=off ;;
  rest-controller) ex=rest-controller; status=worker.wasm.status; mainrel=com/example/Application.java ;;
  rest-controller-webmvc) ex=rest-controller-webmvc; status=worker.wasm.status; mainrel=com/example/WebMvcApplication.java ;;
  mvcfn-spring) ex=mvcfn-spring; status=closed_worker.wasm.status; mainrel=com/example/Application.java ;;
  mvcfn-spring-size) ex=mvcfn-spring; status=size_worker.wasm.status; mainrel=com/example/Application.java ;;
  hello-mvcfn-spring) ex=hello-mvcfn-spring; status=worker.wasm.status; mainrel=HelloMvcfn.java ;;
  hello-mvcfn-spring-size) ex=hello-mvcfn-spring; status=size_worker.wasm.status; mainrel=HelloMvcfn.java ;;
  *) echo "unknown $name"; exit 2 ;;
esac
st=$examples/$ex/target/rontolisp/$status
main=$examples/$ex/src/main/java/$mainrel
roots=$(grep '^sourcePath ' "$st" | cut -d' ' -f2- | paste -sd:)
line=$(head -1 "$st")
level=$(echo "$line" | sed 's/.* optimize=\([a-z]*\) .*/\1/')
case "$line" in *"javaParameters=true"*) extra+=(--java-parameters) ;; esac
case "$line" in *"emitWorkerEntry=true"*) extra+=(--emit-worker-entry) ;; *) [ -n "$FORCE_ENTRY" ] && extra+=(--emit-worker-entry) ;; esac
case "$line" in *"outputTimestamp=null"*) unset SOURCE_DATE_EPOCH ;; esac
if [ -z "$image" ]; then case "$line" in *"startupImage=all"*) image=all ;; esac; fi
[ -n "$image" ] && set -- "$@" -Drontolisp.startup-image=$image
cd "$out"
/usr/bin/time -v -o "$out/time.txt" timeout 3000 java "$@" -jar "$jar" "$main" --java-source-path "$roots" --optimize=$level \
  -o "$out/worker.wasm" --no-wasi --host-output "${extra[@]}" < /dev/null > "$out/out.txt" 2> "$out/err.txt"
status=$?
f=$out/worker.wasm
printf '%-26s exit %s wall %s user %s size %s gz9 %s sha %s\n' "$name" "$status" "$(grep 'Elapsed (wall' "$out/time.txt" | awk '{print $NF}')" \
  "$(grep 'User time' "$out/time.txt" | awk '{print $NF}')" "$(stat -c %s "$f" 2>/dev/null)" "$(gzip -9 -n -c "$f" 2>/dev/null | wc -c)" "$(sha256sum "$f" 2>/dev/null | cut -c1-16)"
