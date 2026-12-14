# The first reflective call compiles the member tables of every class

Difficulty: High

Filed 2026-12-13 from o29 (the first request of a Spring Boot Worker); rewritten 2026-12-14
after measuring.

The 93 ms the two functions of `%class-members` cost at the first `getDeclaredMethods()`
were their locals, not their arms: V8's baseline compiler takes a time of the locals times
the blocks open, and each arm's `case` temporary was a local of its own. The locals are
coalesced now (`.kb/optimize-dead-code-elimination.md`, "The locals, coalesced"): the
Spring Boot Worker's first `GET /` 402-450 ms where it was 472-556, the `/hello/Spring`
after it 26-28 where it was 116-122 (`.kb/startup-image.md`, "The first request").

What is left is the tables' size, each compiled whole at its first call:
`%class-members%placed%rest` 9 ms of `GET /` (86 KB of body), `%class-generic%placed` 6 ms
at the first `@PathVariable`, its `%2` 2 ms at the first JSON body, some 25 ms over the
first three requests.

## Plan (size first: nothing that grows raw bytes without bytes taken back)

1. The kind tests left as `or` chains of `if`s: 6,272 on the Spring Boot Worker, some 15 B
   each (94 KB), 4,821 in `%class-generic%placed%2` (`.kb/java-frontend.md`, "The tables
   over the class objects are segmented"). Find why `JavaLowering.dispatched` leaves them
   (`memberText`'s single kinds, `armText`'s 256 bodies) and make them a text or a
   `br_table` by the place. A size lever of its own; a table it shrinks compiles faster too.
2. Then an arm a function of its own, paid by step 1's bytes: some 15 B an arm (the call
   passing the parameters, the function's entry and header), and a request compiles only
   the arms of the classes it asks.

Measure each on the Spring Boot Worker (`examples/java/spring-boot-webmvc`, the Worker
execution of its pom), `examples/cloudflare-workers/rest-controller` and the Java examples:
raw, gzip -9, and the first three requests under node 24. The scripts:
`.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm/boot-probe/` (the first
request, the profile) and `.todo/artefacts/o33-the-first-reflective-call-compiles-the-member-tables-of-every-class/`
(`trace-report.py`: what each request compiled, from `--trace-wasm-compilation-times` and the
compiler's `-Drontolisp.wasm.debug-func-sizes=true` listing; `synth.py` and `synth-run.mjs`:
the chain of arms Liftoff compiles in a time of its locals).

## Done when

The first `getDeclaredMethods()` of a request compiles no arm of a class nobody asked, on
the Spring Boot Worker and on `rest-controller`, no module of the Java examples larger in
raw bytes, the bytes and the first requests recorded in `.kb/startup-image.md`, "The first
request".
