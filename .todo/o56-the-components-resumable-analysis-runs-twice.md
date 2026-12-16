# The component's resumable analysis runs twice

Difficulty: Medium

Filed 2026-12-16 from o54. A program whose threads are suspended and resumed (a component that
serves) is rewritten by `JavaResumable` on its kept pass (`JavaLowering.resumed`), and the
whole-program analysis (`JavaResumable.analyse`: the flow fixed point, then the suspension one)
runs twice there: over a probe of the program in which each arm of `%jdk-methods` is a function
of its own (`jdkSuspending`, which splits the arms that can suspend from the rest), then over
the split program it rewrites.

## Measured (2026-12-16, `mvn package` of `examples/java/spring-boot-webmvc`, JFR)

The component's `JavaLowering.resumed` is 44-46 s of its 104-108 s front end (the Worker's 0.1
s: one thread); by samples the probe's analysis 50.8 % of it, the rewrite's 48.7 %
(`JavaResumable.walk`/`visit`, `flowOf`, `Flow.add`).

## Plan

- One analysis: read which arms suspend off the analysis of the program whose arms are one
  function (the calls in each arm that may suspend), or rewrite with the probe's analysis, the
  three `%jdk-methods*` functions analysed against its fixed facts.
- Or a cheaper analysis: its fixed points walk every node each round (`flowWalks`,
  `suspensionWalks` of `-Drontolisp.java.resumable=<file>`); a worklist of the nodes whose
  inputs changed walks fewer.
- Output byte-identical: the Spring Boot example's component, the corpus's components
  (`hello-servlet-component`, `http-client`, `shop-component`), the threads' cases of
  `src/test/resources/java-spec.yaml`.
