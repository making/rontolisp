# Jackson's bytes in the Spring Boot Worker

Difficulty: High

Filed 2026-12-14 from o34, which made `examples/java/spring-boot-webmvc` keep Jackson (the
starter's default): the example answers and reads JSON as on a JDK on every target. The
Worker grew with it, and the size is what a Worker pays on every instance.

Measured 2026-12-14 (`mvn package` of the example; the same compiler without Jackson by the
CLI; `.kb/servlet-httpserver.md`, "Jackson on the compile paths"):

| | raw | gzip -9 |
| --- | --- | --- |
| the Worker with Jackson | 7,838,265 | 2,813,242 |
| the example without Jackson | 6,048,134 | 2,197,027 |
| Jackson's share | +1,790,131 | +616,215 |

The free plan's 3 MiB of gzip left 332,486 B; with logback, the starter's logging since
2026-12-14, the Worker is 8,380,022 / 3,012,396 and leaves 133,332 B. Of the growth: code +1,150,726 -- Jackson's
own functions +601,832 (`tools.jackson.databind` 404,596 in 4,156 functions,
`tools.jackson.core` 196,933 in 1,263), the reflection tables (`%class-*`) +193,618, the
top-level chunks that make the start-up's heap +169,921, dispatch pages and `%v` dispatchers
+52,321, the rest +123,866 --; data, the start-up's heap, +612,545.

Plan, each step measured before the next:

1. Which of Jackson's functions a request runs: the fold's reached set
   (`-Drontolisp.startup-image.fold.reached=FILE`) against what the example's requests run
   (on the JDK, JFR's `jdk.MethodTiming` or a trace of the interpreter). What is kept that no
   request runs, and the chain that keeps it.
2. The heap: what Jackson's start-up leaves (the mapper, its factories and caches) and what a
   request reads of it.
3. The reflection tables: the classes Jackson asks, against what a native image registers
   for Jackson (the GraalVM reachability metadata repository's entry, the jar's own
   `META-INF/native-image` where it ships one; licences checked first).

No Worker may grow; the other Java examples' modules the same or smaller.
