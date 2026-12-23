#!/usr/bin/env bash
# build-ex.sh OUTDIR EXAMPLE [MVN-ARGS...]: a copy of examples/java/EXAMPLE of the checkout
# under $O99/OUTDIR, packaged with the compiler and plugin of the private repository $O99/repo.
set -u
S=${O99:?a scratch directory holding tools/, req/, ex/, ex-spring/ and corpus/}
W=${CHECKOUT:?the checkout}
out="$1"; ex="$2"; shift; shift
mkdir -p "$S/$out"
if [ ! -d "$S/$out/$ex" ]; then cp -r "$W/examples/java/$ex" "$S/$out/$ex"; fi
cd "$S/$out/$ex"
MAVEN_OPTS="-Xmx12g" /usr/bin/time -v "$S/tools/mvn.sh" -B -o -nsu --no-transfer-progress -DskipTests "$@" package \
  </dev/null >"$S/logs/$out-$ex.log" 2>&1
echo "$out/$ex exit=$?" > "$S/logs/$out-$ex.done"
grep -E "BUILD (SUCCESS|FAILURE)|Total time|Elapsed \(wall|User time|Maximum resident" "$S/logs/$out-$ex.log" >> "$S/logs/$out-$ex.done"
cat "$S/logs/$out-$ex.done"
