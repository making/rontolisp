#!/bin/bash
# sizes.sh OUT JAR...: each program below compiled by each jar to a Preview 1 module, a
# component and a JVM class; writes OUT/<program>.<jar>.<kind> and prints the sizes.
# Run from the worktree root (the paths of the programs are its).
OUT=$1
shift
mkdir -p "$OUT"
PROBES=${PROBES:?the probes directory of these artefacts}
SMALL=$PROBES/small
PROBE=$PROBES/lines
DEP="--java-source-dep org.junit.jupiter:junit-jupiter-params:6.0.3"
declare -A PROGRAMS
PROGRAMS[shop]="examples/java/shop/Main.java"
PROGRAMS[small]="test --java-source-dep org.junit.jupiter:junit-jupiter-api:6.0.3 $SMALL/p/SmallTest.java"
PROGRAMS[lines]="test --java-source-path $PROBE/src/main/java $DEP $PROBE/src/test/java"
PROGRAMS[urlcodec]="test --java-source-path servlet-httpserver/src/main/java $DEP servlet-httpserver/src/test/java/am/ik/servlet/httpserver/UrlCodecTest.java"
PROGRAMS[sql]="test --java-source-path jdbc-postgresql/src/main/java $DEP jdbc-postgresql/src/test/java/am/ik/jdbc/postgresql/SqlTest.java"
PROGRAMS[scram]="test --java-source-path jdbc-postgresql/src/main/java $DEP jdbc-postgresql/src/test/java/am/ik/jdbc/postgresql/ScramTest.java"
for jar in "$@"; do
  name=$(basename "$jar" .jar)
  for p in shop small lines urlcodec sql scram; do
    java -jar "$jar" ${PROGRAMS[$p]} -o "$OUT/$p.$name.wasm" 2> "$OUT/$p.$name.wasm.err"
    java -jar "$jar" ${PROGRAMS[$p]} -o "$OUT/$p.$name.comp.wasm" --component 2> "$OUT/$p.$name.comp.err"
    mkdir -p "$OUT/$p.$name.jvm"
    java -jar "$jar" ${PROGRAMS[$p]} -o "$OUT/$p.$name.jvm/T.class" --class-name T 2> "$OUT/$p.$name.jvm.err"
    echo "$p $name wasm $(stat -c %s "$OUT/$p.$name.wasm" 2>/dev/null) comp $(stat -c %s "$OUT/$p.$name.comp.wasm" 2>/dev/null) class $(stat -c %s "$OUT/$p.$name.jvm/T.class" 2>/dev/null)"
  done
done
