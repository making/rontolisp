#!/usr/bin/env bash
# Compile the Worker's module from examples/java/rest-controller's sources: a controller of
# Spring MVC's annotations behind a DispatcherServlet, over Spring Framework's own
# spring-webmvc 7.1.0 from its sources jar and those of what it depends on, from the local
# Maven repository or Maven Central -- what that project's `mvn package` compiles.
#
# ../../java/rest-controller/target/spring-aot/main/resources: the reachability metadata
#   naming what Spring finds by a name it computes where the program runs -- Commons
#   Logging's java.util.logging logger, and Application's alone: the classes
#   DispatcherServlet.properties lists that its context has no bean in the place of and the
#   two resources Spring reads --, read where the program is compiled, as native-image
#   reads it. The project's `mvn prepare-package` writes it first: the plugin's
#   runtime-hints goal runs the project's RuntimeHintsRegistrar, ApplicationRuntimeHints.
# --java-parameters: javac's -parameters, the pom's maven.compiler.parameters: Spring reads
#   the name of a parameter (`@PathVariable String name`) where the annotation names none.
# The other flags are ../hello-mvcfn-spring's (its build.sh says what each does): one
# thread (--optimize=closed), the log the Worker's (--host-output), the glue and the entry
# written beside the module (--emit-worker-entry).
# -Drontolisp.startup-image=true: the start-up runs where the program is compiled whatever
#   the module it leaves (the one the compiler keeps of the two it compiles without the
#   flag), for an instance's first request, the shorter; and the program is compiled once.
#
# ./build.sh WebMvcApplication compiles the same controller under @EnableWebMvc's
# configuration instead, found by WebMvcApplication's component scan (the project's
# `webmvc` profile): the project's `mvn -Pwebmvc prepare-package` runs Spring's AOT engine
# on it (the plugin's process-aot goal), which reads ApplicationRuntimeHints too, and the
# sources and the metadata it generated under target/spring-aot/main are compiled with the
# program, which starts from them as a native image does.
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

source_path="$project/target/spring-aot/main/resources"
if [[ "$main" == WebMvcApplication ]]; then
  echo "running Spring's AOT engine on com.example.WebMvcApplication -> ../../java/rest-controller/target/spring-aot/main"
  "$repo_root/mvnw" -q -f "$project/pom.xml" -Pwebmvc prepare-package
  source_path="$project/target/spring-aot/main/sources:$source_path"
else
  echo "writing the runtime hints of ../../java/rest-controller -> ../../java/rest-controller/target/spring-aot/main/resources"
  "$repo_root/mvnw" -q -f "$project/pom.xml" prepare-package
fi

echo "compiling ../../java/rest-controller's $main on spring-webmvc 7.1.0 -> src/worker.wasm + src/worker.js + src/index.js"
mkdir -p "$here/src"
java -Drontolisp.startup-image=true -jar "$jar" "$project/src/main/java/com/example/$main.java" \
  --java-source-path "$source_path:$repo_root/servlet-httpserver/src/main/java" \
  --java-source-dep jakarta.servlet:jakarta.servlet-api:6.1.0 \
  --java-source-dep org.springframework:spring-webmvc:7.1.0 \
  --java-source-dep am.ik.json:tiny-json:0.5.0 \
  --java-parameters \
  -o "$here/src/worker.wasm" --no-wasi --host-output --optimize=closed --emit-worker-entry

ls -l "$here/src/worker.wasm" "$here/src/worker.js" "$here/src/index.js"
echo "done. Run it with:  npx wrangler dev"
