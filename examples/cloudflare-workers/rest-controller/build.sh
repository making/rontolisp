#!/usr/bin/env bash
# Compile the Worker's module from examples/java/rest-controller's sources: a controller of
# Spring MVC's annotations behind a DispatcherServlet, over Spring Framework's own
# spring-webmvc 7.1.0 from its sources jar and those of what it depends on, from the local
# Maven repository or Maven Central -- what that project's `mvn package` compiles.
#
# ../../java/rest-controller/src/main/resources: the reachability metadata naming what
#   Spring finds by a name it computes where the program runs -- the classes
#   DispatcherServlet.properties lists, three handlers Spring's handler mapping finds a
#   method of by name, Commons Logging's java.util.logging logger, the JDK proxies of the
#   annotations Spring synthesizes and of a generic type it wraps, and the two resources
#   Spring reads --, read where the program is compiled, as native-image reads it.
# --java-parameters: javac's -parameters, the pom's maven.compiler.parameters: Spring reads
#   the name of a parameter (`@PathVariable String name`) where the annotation names none.
# The other flags are ../hello-mvcfn-spring's (its build.sh says what each does): one
# thread (--optimize=closed), the log the Worker's (--host-output), the glue and the entry
# written beside the module (--emit-worker-entry).
# -Drontolisp.startup-image=true: the start-up runs where the program is compiled whatever
#   the module it leaves (0.1 MB smaller, some 6 KB larger compressed: the one the compiler
#   keeps of the two it compiles without the flag), for an instance's first request, the
#   shorter; and the program is compiled once.
#
# ./build.sh WebMvcApplication compiles the same controller under @EnableWebMvc's
# configuration instead (the project's `webmvc` profile), its start-up where the compiler
# decides: run where the program is compiled it leaves no smaller a module.
set -euo pipefail

main="${1:-Application}"

here="$(cd "$(dirname "$0")" && pwd)"
repo_root="$(cd "$here/../../.." && pwd)"
project="$repo_root/examples/java/rest-controller"

jar="$repo_root/target/rontolisp-0.1.0-SNAPSHOT-exec.jar"
if [[ ! -f "$jar" ]]; then
  echo "JAR not found: $jar" >&2
  echo "Build it first from the repo root: ./mvnw clean package" >&2
  exit 1
fi

compiler=()
if [[ "$main" == Application ]]; then
  compiler=(-Drontolisp.startup-image=true)
fi

echo "compiling ../../java/rest-controller's $main on spring-webmvc 7.1.0 -> src/worker.wasm + src/worker.js + src/index.js"
mkdir -p "$here/src"
java ${compiler[@]+"${compiler[@]}"} -jar "$jar" "$project/src/main/java/com/example/$main.java" \
  --java-source-path "$project/src/main/resources:$repo_root/servlet-httpserver/src/main/java" \
  --java-source-dep jakarta.servlet:jakarta.servlet-api:6.1.0 \
  --java-source-dep org.springframework:spring-webmvc:7.1.0 \
  --java-source-dep am.ik.json:tiny-json:0.4.1 \
  --java-parameters \
  -o "$here/src/worker.wasm" --no-wasi --host-output --optimize=closed --emit-worker-entry

ls -l "$here/src/worker.wasm" "$here/src/worker.js" "$here/src/index.js"
echo "done. Run it with:  npx wrangler dev"
