#!/bin/bash
# run.sh LEG DIR [FLAG...]: the case extract.py wrote in DIR, run on one leg (interp,
# jvm, wasm, comp) with the jar $J; prints the run's output to DIR/LEG.out, the
# module's size to DIR/LEG.size.
LEG=$1
DIR=$2
shift 2
J=${J:?the executable jar of a build}
TOOLS=$(cd "$(dirname "$0")" && pwd)
cd "$DIR" || exit 2
python3 -I "$TOOLS/library.py" case.json library-sources.jar
FIRST=$(python3 -I -c "import json; print(json.load(open('case.json'))['file'])")
FURTHER=$(python3 -I -c "import json; print(' '.join(json.load(open('case.json'))['further']))")
SP=""
if [ -f library-sources.jar ]; then SP="--java-source-path library-sources.jar"; fi
T="test $SP --java-source-dep org.junit.jupiter:junit-jupiter-params:6.0.3 $FIRST $FURTHER"
mkdir -p out
case $LEG in
  interp) java -jar "$J" $T "$@" > $LEG.out 2> $LEG.err; echo $? > $LEG.status ;;
  jvm) java -jar "$J" $T -o out/Tests.class --class-name Tests "$@" 2> $LEG.cerr && stat -c %s out/Tests.class > $LEG.size \
       && (cd out && java -cp . Tests > ../$LEG.out 2> ../$LEG.err; echo $? > ../$LEG.status) ;;
  wasm) java -jar "$J" $T -o out/tests.wasm "$@" 2> $LEG.cerr && stat -c %s out/tests.wasm > $LEG.size \
       && wasmtime run --dir .::. --dir /tmp::/tmp out/tests.wasm > $LEG.out 2> $LEG.err; echo $? > $LEG.status ;;
  comp) java -jar "$J" $T -o out/tests-comp.wasm --component "$@" 2> $LEG.cerr && stat -c %s out/tests-comp.wasm > $LEG.size \
       && wasmtime run --dir .::. --dir /tmp::/tmp out/tests-comp.wasm > $LEG.out 2> $LEG.err; echo $? > $LEG.status ;;
esac
