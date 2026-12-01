#!/usr/bin/env bash
# Run the ANSI test suite against the interpreter and rewrite results/interpreter.md.
#
#   ansi-test/measure.sh              # every chapter
#   ansi-test/measure.sh cons numbers # named chapters only
#   ANSI_BACKEND=wasm ansi-test/measure.sh   # each chapter as one wasm-GC program: results/wasm.md
#   ANSI_BACKEND=jvm ansi-test/measure.sh    # each chapter as one JVM program: results/jvm.md
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

[ -d ansi-test/suite ] || ansi-test/fetch.sh

./mvnw -q -o test-compile -DskipTests

exec java -cp "target/test-classes:target/classes" \
  -Drontolisp.ansi.root=ansi-test \
  -Drontolisp.ansi.stall="${ANSI_STALL:-45}" \
  -Drontolisp.ansi.backend="${ANSI_BACKEND:-interpreter}" \
  ${ANSI_WORKERS:+-Drontolisp.ansi.workers="$ANSI_WORKERS"} \
  ${ANSI_REUSE_LOGS:+-Drontolisp.ansi.reuse-logs=true} \
  am.ik.rontolisp.ansi.AnsiCompliance "$@"
