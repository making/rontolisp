#!/bin/bash
# oracle.sh DIR: the case extract.py wrote in DIR, run on the JDK by JUnit Jupiter and
# AssertJ themselves through the test tree's JavaTestOracle (as JavaSpecE2eTest's JDK
# leg runs it); prints to DIR/jdk.out.
DIR=$(cd "$1" && pwd)
TOOLS=$(cd "$(dirname "$0")" && pwd)
W=${W:?the checkout, built}
CP=${CP:?the test class path: mvn dependency:build-classpath -Dmdep.includeScope=test}
cd "$DIR" || exit 2
mkdir -p jdk/library-src jdk/library-classes jdk/classes
python3 -I - "$DIR" <<'PY'
import json, os, sys
d = sys.argv[1]
case = json.load(open(os.path.join(d, "case.json"), encoding="utf-8"))
for path, text in (case.get("library") or {}).items():
    base = "jdk/library-src" if path.endswith(".java") else "jdk/library-classes"
    target = os.path.join(d, base, path)
    os.makedirs(os.path.dirname(target), exist_ok=True)
    open(target, "w", encoding="utf-8").write(text)
PY
LIBSRC=$(find jdk/library-src -name '*.java')
if [ -n "$LIBSRC" ]; then javac -d jdk/library-classes $LIBSRC || exit 3; fi
FIRST=$(python3 -I -c "import json; print(json.load(open('case.json'))['file'])")
FURTHER=$(python3 -I -c "import json; print(' '.join(json.load(open('case.json'))['further']))")
TESTS=$(python3 -I -c "import json; print(' '.join(json.load(open('case.json'))['tests']))")
javac -proc:none -d jdk/classes -cp "jdk/library-classes:$CP" $FIRST $FURTHER || exit 4
java -Duser.language=en -Duser.country=US -Drontolisp.oracle.tests="$DIR/jdk/classes" \
  -cp "jdk/classes:jdk/library-classes:$W/target/test-classes:$CP" am.ik.rontolisp.testsupport.JavaTestOracle $TESTS \
  > jdk.out 2> jdk.err
echo $? > jdk.status
