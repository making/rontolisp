# The Spring Boot Worker's closed compile in three minutes

Difficulty: High

Goal: the Worker of `examples/java/spring-boot-webmvc` compiled at `--optimize=closed` by a JVM
in 180 s of wall time on a quiet host, the output the same bytes, no budget raised and no
second JVM.

Measured 2026-12-20 (64 cores, GraalVM 25's JVM; `.kb/startup-image.md`, "The Worker's compile
in stages"). The compile before and after the fold's hand-out of a heap group once, side by
side at load 9-20: 338 -> 273 s wall, 945 -> 862 CPU seconds.

**One build, one table** (2026-12-20 on 1e2e9250d, probe build, Worker by the CLI as the pom's `worker`
execution runs it with `-Drontolisp.startup-image=true`; no JFR, load 10-12, 271.0 s wall /
848.9 CPU s in all, main thread). Under `startupImage` true `startupLeft` is null and
`WasmSourceCompiler.smaller`'s forked compile of the program as it came **does not run**: the
main thread is the whole critical path (a JFR recording of the same build gave 332.8 s /
967.8 CPU s, every stage proportionally larger):

| stage | CPU s | wall s |
| --- | ---: | ---: |
| `Java.read` (the lowering's passes) | 57.2 | 58.6 |
| `(load ...)` inlining | 1.6 | 1.7 |
| user macros | 5.4 | 5.4 |
| library splices (Java, Clojure, ...) | 4.5 | 4.5 |
| prelude and the libraries around it | 8.6 | 8.7 |
| splices after the prelude | 0.7 | 0.7 |
| the pruner | 7.3 | 7.4 |
| the start-up run, by the interpreter | 31.8 | 32.3 |
| `Image` construction (~2.6), the fold (61.0: set-up 5.8, loop 53.8), its scan and rewrite after | 71.0 | 72.4 |
| exit splice | 0.04 | 0.04 |
| the backend (`expandTopLevelDefinitions` 19.1, outliner 2.7; CPU not taken) | - | 68 |

JFR `profile` of the same build (3410 of the start-up run's samples, 5483 of the fold loop's,
7623 of the backend's; the full numbers are in `.kb/startup-image.md`):

- **The start-up run** (31.8-46 s): the interpreted evaluation is ~80% (top exclusive
  `CompiledForms.arguments` ~8 s, `LispEvaluator.apply`, `CompiledForms$Call.eval`,
  `CompiledForms$Lexical.eval`, `Let.bind`); the per-form preamble of
  `Run.evaluate`/`evalSourceForm` ~3 s (`PackageResolver.resolve`, `SpecialVarCollector`,
  `JavaDeclarations.lower`, `resolveStructLiterals`); `Image.<init>` ~2.6 s (`correspond`,
  `indexLambdas`).
- **The fold loop** (53.8 s): map and set calls 1897 of 5483 samples (~20 s): `Readers.add`'s
  `HashSet` (putVal 268, exclusive 126, ...), `itemFor`'s `HashMap.getNode` 194,
  `evalDataCons`'s `getNode` 177 + `containsKey` 40 + `SetN.probe` 114, `recorded`'s
  `IdentityHashMap.get` 165, `imm` 66; `widened` 533 exclusive; `join` inclusive 1715.
- **The backend** (68-84 s): `shakeCore` 2638 of 7623 samples (~29 s: `WasmRefTypeFolder`,
  `WasmOutliner`, `WasmCalleeParams`, `WasmConstantParams`, `decode`, `WasmDataPack`),
  `expandTopLevelDefinitions` ~10 s (scans `isProperList`, `usesSymbol`, `LispNames.isQuote`,
  `toList`, `RuntimeNameProducers.scan`, `rebuildSpine`, ...), the expression/let/if
  compilers ~27 s.

Plan, the largest first, each measured before it is built:

1. **One table of the whole compile on one build** -- done (the table above). The fork is not
   part of the Worker's compile; nothing outside the main thread matters.
2. **The start-up run**: the JFR breakdown is above; no lever built or measured yet. The
   interpreted evaluation dominates and is already the compiled closure tree
   (`.kb/interpreter-compiled-bodies.md`); the preamble (~3 s) and `Image.<init>` (~2.6 s) are
   the smaller, less hot parts. The same answers, the same count of the run's budget.
3. **The fold's loop**: `Readers`' `HashSet` as an open-addressed identity set was tried on
   2026-12-20 (probe builds without JFR, old then new at load 10-12): fold loop 53.8 -> 52.2 s
   CPU (1.6 s, 3%), walks/joins/reached and the module's bytes unchanged; under 3 s, not kept.
   Still open: the other per-walk lookups above (`itemFor`, `recorded`, `evalDataCons`'s
   operator classification, `imm`) and `widened`. The same walks, joins and reached functions.
4. **The backend**: the shake, the outliner, the ref-type fold and the walks of
   `compileProgram`; what runs on one thread and asks nothing of another function can run on
   several, where the output does not depend on the order. Not started.

A step is kept where it cuts the wall time by 3 s or more on this Worker, the modules the same
bytes: the Workers, the Java, Lisp and Clojure examples. Closed when the goal is met or no
stage holds such a step; what was measured goes to `.kb`.
