#!/bin/sh
# Compiles lib/ against provided/, then runs app/Main with lib/ but not provided/ on the
# class path: org.marks.Trust and org.marks.Base are absent where the program runs.
set -e
cd "$(dirname "$0")"
out=$(mktemp -d)
javac -d "$out/provided" provided/org/marks/*.java
javac -d "$out/lib" -cp "$out/provided" lib/p/Outer.java lib/p/Other.java
javac -d "$out/app" -cp "$out/lib" app/Main.java
java -version 2>&1 | head -1
java -cp "$out/lib:$out/app" Main
