#!/bin/sh
# Compiles lib/ with provided/ (one compilation, they name each other), then runs
# app/Main with lib/'s classes but not provided/'s on the class path: gone.G, gone.GI,
# gone.GImpl and gone.GE are absent where the program runs.
set -e
cd "$(dirname "$0")"
out=$(mktemp -d)
javac -d "$out/all" lib/p/*.java provided/gone/*.java
mkdir -p "$out/run"
cp -r "$out/all/p" "$out/run/p"
javac -d "$out/run" -cp "$out/run" app/Main.java
java -version 2>&1 | head -1
java -cp "$out/run" Main
