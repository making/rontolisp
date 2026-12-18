# The component's resumable analysis runs twice

Difficulty: Medium

A program whose threads are suspended and resumed (a component that serves) is rewritten by
`JavaResumable` on its kept pass (`JavaLowering.resumed`), and the whole-program analysis
(`JavaResumable.analyse`: the flow fixed point, the suspension one, the marking walks) runs
twice there: over a probe of the program in which each arm of `%jdk-methods` is a function of
its own (`jdkSuspending`, which splits the arms that can suspend from the rest), then over the
split program it rewrites.

## Measured (2026-12-18, the Spring Boot example's component)

Each analysis walks again only the functions whose readings changed (`.kb/java-frontend.md`,
"A round walks only the functions whose readings changed"), and the discarded pass of a
program of many annotation classes no longer runs it. Per analysis now: 16.2M forms visited
(flows 5.8M, suspensions 7.1M, the two marking walks 3.3M; a walk of every function is 1.66M).
JFR samples a build: `JavaResumable.analyse` 1,735 (the two analyses about half each),
`Java.read` 9,917, the compile 21,666.

## Plan

- Seed the rewrite's analysis with the probe's settled facts: flows and statuses of the
  functions whose `defun` is the same form in both programs, of the lambdas, locals and blocks
  by their forms, of slots and static fields by name, the held regions and locks. The split
  program's facts are no smaller than the probe's (its segmented tables and dispatchers read
  less precisely), so the seed stays below its least fixed point; a test asks the seeded and
  the unseeded analysis for the same census, as `Census.unsettled` checks the rounds. Expected:
  the second analysis's flow and suspension rounds (12.9M visits) down to about their first
  walks (3.3M).
- Output byte-identical: the Spring Boot example's component, the corpus's components
  (`hello-servlet-component`, `http-client`, `shop-component`), the threads' cases of
  `src/test/resources/java-spec.yaml`.
