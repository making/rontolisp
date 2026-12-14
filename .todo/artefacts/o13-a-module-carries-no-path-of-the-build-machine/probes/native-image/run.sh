#!/usr/bin/env bash
# Runs the probes on a JDK and as native images: run.sh <scratch directory>.
# Urls: what a resource's URL says. Escapes: how it escapes a name, what its connection
# answers (the files' names are made here: some are no names on every file system; a name past
# U+FFFF is left out: native-image 25.0.5.1 stops its build on it, "Error decoding percent
# encoded characters", as a JDK's connection does).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
work="$1"
mkdir -p "$work/classes" "$work/escapes/esc"
javac -d "$work/classes" "$here/app/Urls.java" "$here/escapes/Escapes.java"
cp -r "$here/app/data.txt" "$here/app/sub" "$here/app/META-INF" "$work/classes/"
(cd "$work" && jar cf app.jar -C classes . && jar cf lib.jar -C "$here/lib" .)
for n in 'a b.txt' $'é.txt' 'h#x.txt' 'p%y.txt' 's;e=q.txt' 'q[1].txt' 'c:d.txt'; do
  printf '%s\n' "$n" > "$work/escapes/esc/$n"
done
cp -r "$here/escapes/META-INF" "$work/escapes/"
(cd "$work" && jar cf escapes.jar -C escapes . )
cd "$work"
echo "== JDK"; java -cp app.jar:lib.jar Urls </dev/null; java -cp classes:escapes.jar Escapes </dev/null
native-image -cp app.jar:lib.jar -o urls Urls </dev/null >/dev/null
native-image -cp classes:escapes.jar -o escapes-image Escapes </dev/null >/dev/null
echo "== native image"; ./urls </dev/null; ./escapes-image </dev/null
