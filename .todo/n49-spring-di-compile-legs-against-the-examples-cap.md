# spring-di's compile legs against the examples suite's 240 s cap

Difficulty: Medium

`examples/java/spring-di` compiles in 130-148 s a leg on the exec jar of a 64-core machine
(`ExamplesE2eTest`, 2026-12-01; `.kb/java-frontend.md`, "Spring Framework's
spring-context"): the lowering about 60 s, the backend the rest, some 2.6 cores busy. CI's
examples job runs the released native binary on a 4 vCPU runner under the same 240 s a
process, which nobody has measured.

1. Measure the four legs there (or on 4 cores with the native binary).
2. If a leg is near the cap, profile the compile (JFR `settings=profile`, as the
   measurements in that `.kb` passage did) and cut what dominates; else record the numbers
   and close.
