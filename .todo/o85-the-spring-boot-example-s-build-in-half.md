# The Spring Boot example's build in half

Difficulty: High

## Why

`mvn package` of `examples/java/spring-boot-webmvc` (Spring Boot's `process-aot`, then two
`wasm` executions: the component and the Worker, each at `--optimize=closed` with its start-up
run where it is compiled) took 526 s wall / 1,852 s user+sys on 2026-12-22 (measured beside
other builds, so a reference; 453 s / 1,650 s before the clock check's second run). A user
waits that long for every change of a controller. The theme is the build experience: size,
build time and start-up of a Spring program on wasm.

## Plan

1. Measure first, alone on the machine or in CPU time and counts: each phase of the build
   (`process-aot`, each execution's front end, lowering, the start-up run, the clock check's
   second run, the fold, the size rule's two compiles, the backend, the writer), and what the
   two executions compute twice (the same program, the same start-up). Write the table into
   `.kb`.
2. Take the largest first. Candidates, to be measured before any is built: one front end and
   one start-up run shared by the component and the Worker; the second run only where the first
   read the clock (already) and on its own thread; the size rule's second compile skipped where
   the image's module is known to win (a recorded margin); caches across `mvn package` runs
   keyed by the inputs (a change of one controller).
3. The modules byte-identical (every Spring Worker and component); the build's answers the same.

## Exit

Done when the build is at most half of the measured base (wall and CPU, same load), or the
phases are measured and the rest recorded as not worth its blast radius.
