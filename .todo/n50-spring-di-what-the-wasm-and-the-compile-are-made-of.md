# spring-di: what its 12 MB and its compile are made of, and cutting them

Difficulty: High

`examples/java/spring-di` (2026-12-01, `.kb/java-frontend.md`, "Spring Framework's
spring-context"): Preview 1 12,114,283 B, the component 12,133,259 B, the JVM jar some 4.1 MB,
`--native` some 82.5 MB; the compile legs 130-148 s on 64 cores (lowering ~60 s, the backend
the rest), the module 7 s under wasmtime (mostly Cranelift's compile of it). A JDK runs 1,433
methods of the libraries for the same program; the subset lowers what is statically reached,
the 318 warned statements that never run (Kotlin, Reactor, CGLIB, `java.beans`,
`Proxy.newProxyInstance`) among it. `.todo/n49` owns only the CI cap; `.todo/n45` bounds the
static reach for a nested class under an absent supertype; take their results as they land.

Goal: the example's outputs and compile time as small as a rule stated against a JDK's
behaviour allows, every other program byte-identical where it uses none of the change, the
four backends and `--native` still printing `Hello, Spring!`.

1. Measure first, numbers into the `.kb` passage: what the wasm is made of (functions and
   bytes by origin: Spring and its dependencies by package, the JDK library, runtime,
   reflection metadata, class tables, data); how many of the lowered methods a JDK run calls
   (the 1,433 of the JFR measurement) against those lowered; the compile's profile per phase
   (lowering, `expand`, backend; JFR `settings=profile`).
2. From those numbers, rank the cuts by bytes and seconds. Candidates to check, not to assume:
   reach through a class no path initializes, reflection metadata for classes nothing reflects
   on, the per-class tables that grow with the class count, code behind a statement that only
   throws, duplicated shapes (`.kb` notes 71 same-shaped lambdas in pgjdbc).
3. Make them one at a time, re-measuring after each. A cut whose measured gain does not pay for
   its blast radius is not made; record why.

Partial progress is expected: rewrite this file with what is left and the numbers.
