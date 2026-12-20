# The Spring Boot Worker's closed compile in three minutes

Difficulty: High

Goal: the Worker of `examples/java/spring-boot-webmvc` compiled at `--optimize=closed` by a JVM
in 180 s of wall time on a quiet host, the output the same bytes, no budget raised and no
second JVM.

Measured 2026-12-20 (64 cores, GraalVM 25's JVM). The compile before and after the fold's
hand-out of a heap group once, side by side at load 9-20: 338 -> 273 s wall, 945 -> 862 CPU
seconds. The main thread runs the stages one after the other; their CPU seconds, from probes
of three builds of that day (`.kb/startup-image.md`, "The run" and "An escaped heap group's
members are handed out once"; `.kb/java-frontend.md`, "The lowering's passes"):

| stage | CPU s |
| --- | --- |
| the Java lowering's passes (`generatedFunctions` 15.1 of the first full one) | 46 |
| the start-up run, by the interpreter | 31-35 |
| the fold (set-up 5.9, loop 56.2) | 63.6 |
| the rest of the front end (the pruner 7.3, the user's macros 5.5, the prelude 5.7) | 25-30 |
| the started program's backend (`expandTopLevelDefinitions` 10) | 80 |

Plan, the largest first, each measured before it is built:

1. **One table of the whole compile on one build**: wall and CPU of every stage, on the main
   thread and on the fork that compiles the module as it came, and which of them the wall time
   waits for. Nothing the wall time does not wait for is worth cutting.
2. **The start-up run**: what the interpreter spends its time in (JFR, and calls counted by
   function). The same answers, the same count of the run's budget.
3. **The fold's loop**: what is left after the hand-out (0.32 us a join, 42 us a walk on
   `WebMvcApplication`). The same walks, joins and reached functions.
4. **The backend**: the shake, the outliner, the ref-type fold and the walks of
   `compileProgram`; what runs on one thread and asks nothing of another function can run on
   several, where the output does not depend on the order.

A step is kept where it cuts the wall time by 3 s or more on this Worker, the modules the same
bytes: the Workers, the Java, Lisp and Clojure examples. Closed when the goal is met or no
stage holds such a step; what was measured goes to `.kb`.
