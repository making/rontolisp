#!/bin/bash
# mkprof.sh <checkout> <work-dir> : the instrumented classes of a built checkout, in <work-dir>/classes.
# Run a program with them ahead of the build's:
#   java -Dg87.prof=<out-prefix> [-Dg87.prof.count=1] [-Dg87.macros=1] [-Dg87.pending=1] \
#     -cp <work-dir>/classes:<checkout>/target/classes am.ik.rontolisp.cli.RontoLispCli probe.clj
# <out-prefix>.txt holds the samples by the function the interpreter runs (self, inclusive, calls),
# <out-prefix>.folded the stacks of program functions; standard error the CPU of each pass, of each
# macro by name and of the namespace mappings.
W=$(readlink -f "$1"); OUT=$(readlink -f "$2"); HERE=$(dirname "$(readlink -f "$0")")
JSP=$(ls ~/.m2/repository/org/jspecify/jspecify/*/jspecify-*.jar | tail -1)
mkdir -p "$OUT/src/am/ik/rontolisp" "$OUT/classes"
cp "$HERE/Prof.java" "$OUT/src/am/ik/rontolisp/Prof.java"
python3 "$HERE/instr.py" "$W" "$OUT/src" || exit 1
cd "$OUT/src" && javac -nowarn -proc:none -cp "$W/target/classes:$JSP" -d "$OUT/classes" $(find am -name '*.java')
