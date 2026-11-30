# spring-context 7.1.0 DI program: measurement kit

- `probes/Main.java`: `AnnotationConfigApplicationContext` over a `@Configuration(proxyBeanMethods =
  false)` with two `@Bean` methods, one injected by parameter. JDK 25 with spring-context,
  -core, -beans, -aop, -expression 7.1.0, commons-logging 1.3.5, jspecify 1.0.1 on the class path
  prints `Hello, Spring!`.
- `census-2026-12-01.txt`: the census (refusals, where, `NAMED` shell members) taken at
  87c698a97 as below.

## Taking the census

1. Seeds: every `java.*` / `javax.*` import of the sources jars (spring-context, -core, -beans,
   -aop, -expression 7.1.0, commons-logging 1.3.5, micrometer-observation/-commons 1.18.0), plus
   `Outer.Inner` for each missing class's nested types the sources name (`Flow.Subscription`):
   ```
   unzip -p JAR '*.java' | grep -oE "^import (static )?javax?\.[A-Za-z0-9_.]+;" | sed ... | sort -u
   ```
2. Shells: `javac -cp target/classes tools/StubGen.java`, then
   `java -cp OUT:target/classes am.ik.rontolisp.java.StubGen SHELLS SEEDS` (188 seeds missing,
   340 classes in 323 files).
3. `java -Drontolisp.java.census=FILE -cp EXEC_JAR:SHELLS am.ik.rontolisp.cli.RontoLispCli
   probes/Main.java --java-source-dep org.springframework:spring-context:7.1.0` (3.5 min).
   As of 87c698a97 the census stops at `library/java/nio/charset/Charset.java:1:1: cannot find
   symbol: class kotlin.reflect.KFunction` unless `JavaLowering.describedAbsent` stops
   rethrowing under the census (reflection metadata of a method whose parameter type is absent);
   the numbers here were taken with that one condition removed in an overlay class.
4. `-Drontolisp.java.census.go=true` beside it runs what is left on the interpreter: it reaches
   `LogConfigurationException: No suitable Log implementation` (commons-logging's discovery).
