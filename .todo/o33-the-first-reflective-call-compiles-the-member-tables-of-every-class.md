# The first reflective call compiles the member tables of every class

Difficulty: Medium

Filed 2026-12-13 from o29 (the first request of a Spring Boot Worker); rewritten 2026-12-14,
2026-12-18 and 2026-12-19 after measuring.

## Done

- 2026-12-14: the 93 ms the two functions of `%class-members` cost at the first
  `getDeclaredMethods()` were their locals; coalesced (`.kb/optimize-dead-code-elimination.md`,
  "The locals, coalesced").
- 2026-12-18: a chain over integer keys is a `br_table` (`KeyDispatch`), the constructor makers
  test the place.
- 2026-12-19: tests of a few of the places are a text of those places (`%java-text-sparse`), and
  an arm of a table is a function of its own where that text's saving pays
  (`JavaLowering.armFunctions`; `.kb/java-frontend.md`, "Tests of a few of the places are a text
  of those places", "An arm is a function of its own where the texts pay for it";
  `.kb/startup-image.md`, "The first request"). Spring Boot Worker (`mvn package`) 5,121,877 /
  2,470,740 -> 5,102,488 / 2,476,464 (gzip grows: the texts' digits); its `GET /` compiles
  527,313 B of body against 673,306, `rest-controller`'s 353,411 against 372,122 (its tables
  29,456 B -> 9,705 with the arms it asked); no module of the Java examples larger.
- 2026-12-19 (2nd): a sparse-text table of more than 256 bodies (`segmented` cuts its
  `cond` under the `%arm` `let` into 256-clause functions), and a method's defaults grouped
  by class at 64 annotation classes or more (`methodDefaultFunction`, `armFunctions` makes
  the arm a function of `%n`). Spring Boot Worker 5,063,853 / 2,462,290 (base) ->
  5,060,479 / 2,461,661; `GET /` 3,226 functions and 502,997 B of body -> 3,218 and
  492,961 (`%class-annotations%placed` and `%2`, 4,718 and 4,517, the dispatch alone),
  `/hello/Spring` 449 and 53,515 -> 451 and 53,313, `/greeting/Spring` 1,121 and 97,131 ->
  1,121 and 97,186; `rest-controller` Application, the other nine Workers (spring-di's
  four too), the 31 Java examples at default and size identical; size-report 37 of 39
  identical, its two full tiny-routes Workers differing 5 and 12 B across runs and the same
  bytes rebuilt with each jar.
  Plan 1 done: `%class-annotations%placed`'s 511 arms are a 3,417-character sparse text and
  a dispatch over its number in two 256-clause functions.
  Plan 2 partly, by measurement: grouping grew rest-controller `Application` (32 classes,
  111 elements) +2,439 B raw (+1,139 with its arms kept inline) for 1,142 B less body, so
  it is done only at `TEXT_TABLE` (64) classes; the Worker's 115 classes use it. Below 64
  the arms keep the old test of kind and name.
  Plan 3 measured: `ARM_FUNCTION_BYTES` 1 on the Worker splits 1,436 arms against 1,313,
  5,057,047 / 2,461,842 B (raw -3,432, gzip +181), `GET /` 493,876 B of body (+915); the
  cost moves with packing, so 8 stays as the budget's bound (`java-frontend.md`).

## Plan (size first: nothing that grows raw bytes without bytes taken back)

1. `%class-annotations%placed` of the Spring Boot Worker: 511 arms, more than the 256 `armText`
   reads off a text (`TABLE_SEGMENT`), so a chain of 683 kind tests (9.2 KB) and the calls of its
   arms, its two segments 7.8 and 7.5 KB compiled at `GET /`. A sparse text and a dispatch over
   the number of no more than 256 clauses a `cond` (the compile passes recurse a clause a level,
   and `segmented` cuts no `cond` under the `%arm` `let`): some 3.4 KB of text and 3.1 KB of
   arms against the 9.2 KB of tests, and the first call compiles the dispatch alone.
2. `%method-default%placed`, 6.5 KB compiled at `GET /` (rest-controller 2.6 KB): each arm tests a
   kind and a name, `(and (eql %kind K) (equal %n "value"))`, 141 of them, which `dispatched`
   does not read. As a table over the kinds whose arms test the names, it is dispatched and
   its arms are functions like the others'.
3. The budget (`ARM_FUNCTION_BYTES` 8 an arm against what the texts saved) left the Worker's
   smallest arms inline; what an arm costs moves with the dispatch pages' packing (every arm:
   +539 B, the 581 largest: +3,560, over the texts alone), so the 8 is a bound, not a measure.

Measure each on the Spring Boot Worker (`examples/java/spring-boot-webmvc`, the Worker
execution of its pom), `rest-controller`'s two mains, hello-mvcfn-spring, mvcfn-spring,
spring-proxies, spring-di's four modules, the 31 Java examples at default and size and
size-report: raw, gzip -9, and the first three requests under node 24 by the functions and
bytes compiled (`trace-report.py`; a build that lists its functions twice names them by the
first listing) and CPU time, not the wall clock. The scripts:
`.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm/boot-probe/` (the first request,
the profile) and `.todo/artefacts/o33-the-first-reflective-call-compiles-the-member-tables-of-every-class/`
(`trace-report.py`; `synth.py` and `synth-run.mjs`: the chain of arms Liftoff compiles in a
time of its locals).

## Done when

The first `getDeclaredMethods()` of a request compiles no arm of a class nobody asked, on
the Spring Boot Worker and on `rest-controller`, no module of the Java examples larger in
raw bytes, the bytes and the first requests recorded in `.kb/startup-image.md`, "The first
request".
