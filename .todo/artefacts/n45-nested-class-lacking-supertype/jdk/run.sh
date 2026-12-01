#!/bin/sh
# JDK 25: compiles p/OwnTest.java and Run.java against AssertJ 3.27.7, JUnit Jupiter 6.0.3
# and opentest4j 1.3.0 and runs Run with Byte Buddy 1.18.3 on the class path, logging the
# classes loaded (loaded*.txt) and the methods of AssertJ's configuration invoked
# (timing*.txt); then again with service/'s configuration registered (*-service.txt).
set -e
cd "$(dirname "$0")"
M=$HOME/.m2/repository
CP=$M/org/assertj/assertj-core/3.27.7/assertj-core-3.27.7.jar:$M/net/bytebuddy/byte-buddy/1.18.3/byte-buddy-1.18.3.jar:$M/org/opentest4j/opentest4j/1.3.0/opentest4j-1.3.0.jar:$M/org/junit/jupiter/junit-jupiter-api/6.0.3/junit-jupiter-api-6.0.3.jar:$M/org/junit/platform/junit-platform-commons/6.0.3/junit-platform-commons-6.0.3.jar:$M/org/apiguardian/apiguardian-api/1.1.2/apiguardian-api-1.1.2.jar
OUT=$(mktemp -d "${TMPDIR:-/tmp}/n45-jdk.XXXXXX")
mkdir -p "$OUT/plain" "$OUT/service"
javac -d "$OUT/plain" -cp "$CP" p/OwnTest.java Run.java
javac -d "$OUT/service" -cp "$CP" service/q/Custom.java
cp -r service/META-INF "$OUT/service/"
CONF="org.assertj.core.configuration.Configuration;org.assertj.core.configuration.ConfigurationProvider;org.assertj.core.api.Assumptions"
jfr configure "method-timing=$CONF" --output "$OUT/timing.jfc" > /dev/null
for leg in plain service; do
  case $leg in plain) EXTRA="";; service) EXTRA=":$OUT/service";; esac
  java -Xlog:class+load=info:file="$OUT/classload-$leg.txt" -Xlog:jfr+startup=off \
    -XX:StartFlightRecording:settings="$OUT/timing.jfc",filename="$OUT/t-$leg.jfr" \
    -cp "$OUT/plain:$CP$EXTRA" Run > "run-$leg.out" 2> /dev/null
  awk '{print $2}' "$OUT/classload-$leg.txt" | grep -E '^org\.assertj|^net\.bytebuddy' | sort -u > "loaded-$leg.txt"
  jfr print --events jdk.MethodTiming "$OUT/t-$leg.jfr" | grep -E '^  (method|invocations) = ' | paste - - \
    | sed -E 's/^  method = //; s/\t  invocations = / /' | sort > "timing-$leg.txt"
done
