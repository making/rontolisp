# The first reflective call compiles the member tables of every class

Difficulty: High

Filed 2026-12-13 from o29 (the first request of a Spring Boot Worker); rewritten 2026-12-14
and 2026-12-18 after measuring.

The 93 ms the two functions of `%class-members` cost at the first `getDeclaredMethods()`
were their locals, not their arms; the locals are coalesced
(`.kb/optimize-dead-code-elimination.md`, "The locals, coalesced"). What is left is the
tables' size, each compiled whole at its first call.

## Done (2026-12-18)

Step 1 of the 2026-12-14 plan, measured first: 6,398 kind tests were left in the tables of the
Spring Boot Worker (5,239 of them `ref.eq` and its `if` in the module, 71 KB), not the
6,272 / `%class-generic%placed%2` of 2026-12-14 (`.kb/java-frontend.md`, "Left on the Spring
Boot Worker", which says why `dispatched` leaves them). A chain over integer keys is a
`br_table` on wasm-GC where fewer bytes (`KeyDispatch`, `WasmKeyDispatchCompiler`;
`.kb/optimize-dead-code-elimination.md`, "A chain over integer keys, a table"), and the
constructor makers test the place: the Worker 5,194,985 / 2,485,950 -> 5,138,310 / 2,476,697
B, no module of the Java examples, the Spring Workers, spring-di or size-report larger.

## Plan (size first: nothing that grows raw bytes without bytes taken back)

1. The `or`s of few bodies as a text of their entries, not of the 7,432 places: 2,767 kind
   tests are left (35 KB), the places of each table spread over all the places, so a table by
   place is larger than the tests. `%class-constructor%placed%rest`'s `or` of 328 for two
   bodies is 5.0 KB, `%class-proxied%placed`'s 87 for one 1.3 KB, `%class-members%placed%rest`'s
   222 `or` links of 327 tests 4.5 KB: a sorted text of places (two or three base-64 digits
   each, the arm number after) read by a binary search, `dispatches` by that text's own size.
   Some 6 KB; the reader is the cost of a program of few such tables.
2. An arm a function of its own where the table is compiled at a first request, paid by the
   bytes above: some 15 B an arm (the call passing the parameters, the function's entry and
   header), and a request compiles only the arms of the classes it asks. Compiled at the
   Worker's `GET /` (2026-12-18, node 24, `trace-report.py`): `%class-members%placed%rest`
   63 KB of body (7-10 ms, 107 arms), its `%2` 27 KB (136), `%class-method%placed` 40 KB (243
   arms), `%class-annotations%placed` and `%2` 36 KB (511); `%class-generic%placed` 17 KB at the
   first `@PathVariable`. The dispatch is a table where the keys are dense (the `%arm` numbers
   of a text), so the arms' calls cost no test each. Check that `WasmInliner` and the
   single-call-site move (`MAX_MOVED_BODY`) leave an arm of its own.

Measure each on the Spring Boot Worker (`examples/java/spring-boot-webmvc`, the Worker
execution of its pom), `rest-controller`'s two mains, hello-mvcfn-spring, mvcfn-spring,
spring-proxies, spring-di's four modules, the 31 Java examples at default and size and
size-report: raw, gzip -9, and the first three requests under node 24 by the functions and
bytes compiled (`trace-report.py`) and CPU time, not the wall clock. The scripts:
`.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm/boot-probe/` (the first request,
the profile) and `.todo/artefacts/o33-the-first-reflective-call-compiles-the-member-tables-of-every-class/`
(`trace-report.py`; `synth.py` and `synth-run.mjs`: the chain of arms Liftoff compiles in a
time of its locals).

## Done when

The first `getDeclaredMethods()` of a request compiles no arm of a class nobody asked, on
the Spring Boot Worker and on `rest-controller`, no module of the Java examples larger in
raw bytes, the bytes and the first requests recorded in `.kb/startup-image.md`, "The first
request".
