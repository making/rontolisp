#!/usr/bin/env bash
# Compile the Worker's module from examples/java/hello-mvcfn's HelloMvcfn.java, the same
# file ../hello-mvcfn-one-source compiles, over Spring Framework's own spring-webmvc in the
# place of webmvc-fn-lite: its sources jar and those of what it depends on (spring-web,
# spring-context, spring-beans, spring-core, spring-aop, spring-expression, Commons
# Logging, Micrometer's observation API), from the local Maven repository or Maven
# Central.
#
# ../../java/hello-mvcfn/target/spring-aot/main/resources: the reachability metadata naming
#   what Spring finds by a name it computes where the program runs -- the classes
#   DispatcherServlet.properties lists, Commons Logging's java.util.logging logger and the
#   two resources Spring reads --, read where the program is compiled, as native-image reads
#   it. The project's `mvn -Pspring prepare-package` writes it first: the plugin's
#   runtime-hints goal runs the RuntimeHintsRegistrar of its src/spring, as
#   `mvn -Pspring package` there does.
# The flags are ../hello-mvcfn-one-source's (its build.sh says what each does), but
# --optimize=closed for --optimize=size: the program runs on one thread, so no function is
# compiled a second time to be suspended (a request's thread runs to its end on the
# host's call).
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
repo_root="$(cd "$here/../../.." && pwd)"

jar="$repo_root/target/rontolisp-0.1.0-SNAPSHOT-exec.jar"
if [[ ! -f "$jar" ]]; then
  echo "JAR not found: $jar" >&2
  echo "Build it first from the repo root: ./mvnw clean package" >&2
  exit 1
fi

project="$repo_root/examples/java/hello-mvcfn"
echo "writing the runtime hints of ../../java/hello-mvcfn -> ../../java/hello-mvcfn/target/spring-aot/main/resources"
"$repo_root/mvnw" -q -f "$project/pom.xml" -Pspring prepare-package

echo "compiling ../../java/hello-mvcfn/src/main/java/HelloMvcfn.java on spring-webmvc 7.1.0 -> src/worker.wasm + src/worker.js + src/index.js"
mkdir -p "$here/src"
java -jar "$jar" "$project/src/main/java/HelloMvcfn.java" \
  --java-source-path "$project/target/spring-aot/main/resources:$repo_root/servlet-httpserver/src/main/java" \
  --java-source-dep jakarta.servlet:jakarta.servlet-api:6.1.0 \
  --java-source-dep org.springframework:spring-webmvc:7.1.0 \
  -o "$here/src/worker.wasm" --no-wasi --host-output --optimize=closed --emit-worker-entry

ls -l "$here/src/worker.wasm" "$here/src/worker.js" "$here/src/index.js"
echo "done. Run it with:  npx wrangler dev"
