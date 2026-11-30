# spring-context 7.1.0 DI program: measurement kit

- `probes/Main.java`: `AnnotationConfigApplicationContext` over a `@Configuration(proxyBeanMethods =
  false)` with two `@Bean` methods, one injected by parameter. JDK 25 with spring-context,
  -core, -beans, -aop, -expression 7.1.0, commons-logging 1.3.5, jspecify 1.0.1 on the class path
  prints `Hello, Spring!`. Now `examples/java/spring-di`.
- `probes/Members.java`: the public and protected members a JDK declares for each class named
  (the signatures of the classes added to the library).
- `probes/path/`: JDK 25's answers for the members the path runs (`Path1.java` all of them,
  `Path2.java` those the subset answers alike, `.out` each; `Members2.java` the order of
  `getDeclaredClasses`, `LoadFactor.java` the refusals of a capacity and a load factor,
  `Locales.java` the available locales).
- `probes/annotations/`: what reflection answers of a library's annotation interface and of a
  library's class with no reachability metadata, under JDK 25 (`jdk.out`) and Oracle GraalVM
  `native-image` 25.0.5.1 (`native-image.out`): `lib/` is the library, `app/` the program.
- `jdk-invoked-methods.txt`: the methods of the libraries JDK 25 invokes for the program, with
  their counts (JFR `jdk.MethodTiming` over the classes `-Xlog:class+load` lists).
- `census-2026-12-01.txt`: the census at 87c698a97; `census-2026-12-01-after.txt` with the
  library's `InvocationHandler` and the deferrals made (179 refusals; each `NAMED` line ends
  with the bodies naming the member).

## Taking the census

1. Seeds: every `java.*` / `javax.*` import of the sources jars (spring-context, -core, -beans,
   -aop, -expression 7.1.0, commons-logging 1.3.5, micrometer-observation/-commons 1.18.0),
   the class of each static import, `java.lang.<Name>` for each capitalized word of the
   sources (StubGen drops what is no class), plus `Outer.Inner` for each imported class's
   nested types the sources name (`Flow.Subscription`):
   ```
   unzip -p JAR '*.java' | grep -oE "^import (static )?javax?\.[A-Za-z0-9_.]+;" | sed ... | sort -u
   ```
2. Shells: `javac -cp target/classes tools/StubGen.java`, then
   `java -cp OUT:target/classes am.ik.rontolisp.java.StubGen SHELLS SEEDS` (199 seeds missing,
   330 files).
3. `java -Drontolisp.java.census=FILE -cp EXEC_JAR:SHELLS am.ik.rontolisp.cli.RontoLispCli
   probes/Main.java --java-source-dep org.springframework:spring-context:7.1.0` (3.5 min).
4. `-Drontolisp.java.census.go=true` beside it runs what is left on the interpreter.

## What the JDK runs

```
java -Xlog:class+load=info:file=classload.txt -cp CLASSES:JARS demo.Main
awk '{print $2}' classload.txt | grep -E '^org\.springframework|^org\.apache\.commons|^io\.micrometer|^demo' | sort -u > loaded.txt
jfr configure "method-timing=$(paste -sd';' loaded.txt)" --output timing.jfc
java -XX:StartFlightRecording:settings=timing.jfc,filename=t.jfr -cp CLASSES:JARS demo.Main
jfr print --events jdk.MethodTiming t.jfr    # invocations of each method, 0 for those not run
```
