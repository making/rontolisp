# The Spring Boot Worker's closed compile in three minutes

Difficulty: High

Goal: the Worker of `examples/java/spring-boot-webmvc` compiled at `--optimize=closed` by a JVM
in 180 s of wall time on a quiet host, the output the same bytes, no budget raised and no
second JVM.

Measured 2026-12-20 (64 cores, GraalVM 25's JVM; `.kb/startup-image.md`, "The Worker's compile
in stages"). The compile before and after the fold's hand-out of a heap group once, side by
side at load 9-20: 338 -> 273 s wall, 945 -> 862 CPU seconds.

**One build, one table** (2026-12-20 on f2f486ca6, the merged tree with the fine walk; probe
build without JFR, Worker by the CLI as the pom's `worker` execution runs it with
`-Drontolisp.startup-image=true`; load 8-10; 275.8 s wall / 866.4 CPU s / 5.6 GB RSS in all,
main thread). Under `startupImage` true `startupLeft` is null and `WasmSourceCompiler.smaller`'s
forked compile of the program as it came **does not run**: the main thread is the whole critical
path:

| stage | CPU s | wall s |
| --- | ---: | ---: |
| `Java.read` (the lowering's passes) | 55.0 | 56.1 |
| `(load ...)` inlining | 1.7 | 1.7 |
| user macros | 5.2 | 5.2 |
| library splices (Java, Clojure, ...) | 4.0 | 4.0 |
| prelude and the libraries around it | 8.6 | 8.7 |
| splices after the prelude | 0.7 | 0.7 |
| the pruner | 7.3 | 7.4 |
| the start-up run, by the interpreter | 32.4 | 32.8 |
| the fine walk, given up at 10,012,092 joins (set-up 5.7, loop 4.2) | 9.9 | 10.0 |
| the full walk (set-up 5.1, loop 53.4; 1,374,240 walks, 178,971,890 joins) | 58.6 | 59.1 |
| `Image` construction (~2.6), the fold (70.2), its scan and rewrite after | 79.8 | 80.5 |
| exit splice | 0.04 | 0.04 |
| the backend (`expandTopLevelDefinitions` 17.3, outliner 2.7; CPU not taken) | - | 45.9 |

On 1e2e9250d, before the fine walk: 271.0 s wall / 848.9 CPU s / 4.7 GB; fold 61.0 (set-up
5.8, loop 53.8). Both trees' modules are the same bytes (5,040,949 B, gzip -9 -n 2,456,291).
The fine walk is the o64 worker's to change, not this item's.

JFR `profile` of 1e2e9250d (4427 samples of the start-up run, 5483 of the full walk's loop,
7623 of the backend; recordings made the build 332.8 s / 967.8 CPU s, backend 47.8 -> 84 s;
the full numbers are in `.kb/startup-image.md`):

- **The start-up run**: the interpreted evaluation is ~80% (top exclusive
  `CompiledForms.arguments` ~8 s, `LispEvaluator.apply`, `CompiledForms$Call.eval`,
  `CompiledForms$Lexical.eval`, `Let.bind`); the per-form preamble of
  `Run.evaluate`/`evalSourceForm` ~3 s (`PackageResolver.resolve`, `SpecialVarCollector`,
  `JavaDeclarations.lower`, `resolveStructLiterals`); `Image.<init>` ~2.6 s (`correspond`,
  `indexLambdas`).
- **The full walk's loop** (53.8 s): map and set calls 1897 of 5483 samples (~20 s):
  `Readers.add`'s `HashSet` (putVal 268, exclusive 126, ...), `itemFor`'s `HashMap.getNode`
  194, `evalDataCons`'s `getNode` 177 + `containsKey` 40 + `SetN.probe` 114, `recorded`'s
  `IdentityHashMap.get` 165, `imm` 66; `widened` 533 exclusive; `join` inclusive 1715.
- **The backend** (45.9 s): `shakeCore` 2638 of 7623 samples (~29 s under JFR:
  `WasmRefTypeFolder`, `WasmOutliner`, `WasmCalleeParams`, `WasmConstantParams`, `decode`,
  `WasmDataPack`), `expandTopLevelDefinitions` ~10 s (scans `isProperList`, `usesSymbol`,
  `LispNames.isQuote`, `toList`, `RuntimeNameProducers.scan`, `rebuildSpine`,
  `GlobalVarCollector`, `BuiltinFunctionWrappers`), the expression/let/if compilers ~27 s.

**Where the 33 s the table missed went** (2026-12-20, `ThreadMXBean` laps on the same build;
`.kb/startup-image.md`): the backend was **83.1 s**, not 45.9 -- the table's row held only the
pre-`AstOutliner` scans (`expandTopLevelDefinitions` is 6.5 s of its 18.6: the other 12 are
the statements of `compileProgram` before it) and the outliner. JVM start to `run()` 1.1 s.
Backend, wall: pre-expand scans 18.6, `AstOutliner` 2.2-3.1, `CrossLambdaExitLowering` 0.4,
statements before Pass 2a 19.3, Pass 2a defuns 8.6-9.2, lambdas 1.7-2.0, emit 0.1, narrow and
host-import injection 0.7, `shakeCore` 31.2.

## Kept 2026-12-20 (this worker; commits 4b8c04d54, c01b77f2c, acff425d9)

- **The shake's per-function scans and per-body rewrites on threads** (`am/ik/wasm/WasmParallel`,
  up to 8 threads, results merged in ordinal order; determinism pinned in
  `WasmOutlinerTest`, `WasmConstantParamsTest`, `WasmCalleeParamsTest`; `.kb/startup-image.md`):
  `shakeCore` 31.2 -> ~25.5 s wall, backend 81.3 -> ~76 s. `WasmOutliner`'s window counts stay
  one sequential table (per-range tables doubled a program's tens of millions of keys; the
  ci-spec corpus at 6 concurrent compiles and `-Xmx6g` ran out of heap, passes with one).
  Still single-threaded and largest: `WasmRefTypeFolder` + `WasmCallForwarding` 5.6 s (whole-
  module fixpoint), `WasmConstantParams` + `WasmCalleeParams` 4.8 s (rounds; candidate scans
  already parallel), the size-level `WasmOutliner` + `WasmI31Arguments` + `WasmIndexOrder`
  4.0 s (outliner's `analyze` and place scan parallel; its greedy selection and the index
  orders sequential), `WasmDeadGlobalStores` 2.1, `WasmLocalSink` 1.1, `WasmPeephole` 1.1,
  `WasmInliner` 1.1, `WasmDataPack` 0.9, `WasmI31Constants` 0.8, `WasmLiteralTable` 0.9,
  `WasmLocalCopies`/`Coalesce`/`Order` 0.9, `WasmTreeShaker` 0.8, `WasmUnusedParams` 0.6,
  `WasmNullTests` + `WasmCheckedReads` 0.6. A `WasmRefTypeFolder` decoded-body cache was tried
  and reverted: no visible gain, and the corpus test's 6 concurrent compiles ran out of heap.
- **The fold's full walk inner loops**: `Readers`' open-addressed identity set, `Code.items`
  open-addressed identity map, `recorded` without a lambda, `imm` identity cache, one operator
  kind lookup in `evalDataCons`, `El.kind` for `widened`. Worker probe, load 10-19: fold loop
  53.4 -> 44.9 s CPU (45.4 wall), fine loop 4.2 -> 3.8, fold 70.2 -> 60.9 wall; walks
  1,374,240, contexts 482,279, joins 178,971,890, reached 46,420/54,912 and the module bytes
  (`d7eb6b36be43be94`, 5,040,949 B, gzip -9 -n 2,456,291) all the same.

The three kept changes bring the probe build from ~275.8 s to ~260 s (measurements were not
side by side at one load; fold1 at load 19->9 was 4:29.43 = 269.4 s with read 58.9). The goal
(180 s) is not met.

## What is left, measured 2026-12-20 on the merged tree (probe builds, load 2-19)

1. **The scans of `compileProgram` around `expandTopLevelDefinitions`** (18.6 s: 6.5 s in
   `expandTopLevelDefinitions`, 12 s in the statements before it): `packageResolver.resolveProgram`
   1.24, the `noWasi` block 1.1, `StreamOperandChecks` 0.51, `OperandArgumentChecks` 0.45,
   `rewriteAsyncSugar` 0.48, `CompileTimeBoundp.fold` 0.31, `rewriteTopLevelAsyncDefuns` 0.25,
   `RedefinedDefuns.names` 0.20, `usesAsync` scans 0.19; inside
   `expandTopLevelDefinitions`: `refreshStructPredicates` 1.15, its form loop 1.13,
   `withFormatRenderer` 0.47, `PureBuiltinFolder.foldProgram` 0.45, `hoistLoadTimeValues` 0.32,
   `renameNestedSetfDefuns` 0.32, `NestedClassDefinitions` 0.28 + 0.22, `needsSignalClauseMatch`
   0.24, then ~20 scans of 0.1-0.2 s each (`program.stream().anyMatch(...)` with `usesAnySymbol`
   / `referencesFunction`). Not started.
2. **The statements before Pass 2a** (19.3 s; each 0.1-0.9 s: `LambdaLists.desugarProgram` 0.61,
   `WasmArityBundler.widestDispatchArity` 0.61, `SpecialVarCollector.collect` 0.58, the two
   `anyNameResolvable` / `charvecFreeProgram` conditions 0.56 + 0.45, `namesReadLine` scans
   0.35, `collectUnbindable` 0.29 (called twice with the same arguments: line 4402 and 5254),
   the defun/decl collection loop 0.24, `collectFreeAssigned` 0.24, `makeArrayElementTypeCodes`
   0.21, `collectProbedValueless` 0.19, `takesStringFunction` 0.19, `usesRuntimeFunctionBox`
   0.18, ...). Most are independent read-only scans of one program version: candidates for
   threads or a shared census. Not started.
3. **Pass 2a defuns** 8.6-9.2 s (one body compiled per defun; Ctx shares module-level state,
   so not parallel as it stands) and lambdas 1.7-2.0 s.
4. **The start-up run** 30.8-32.8 s: the JFR breakdown above; `CompiledForms.arguments` (~8 s,
   an array and an `ArgList` per call) remains the top candidate; the preamble (~3 s) and
   `Image.<init>` (~2.6 s) are smaller. The same answers, the same count of the run's budget.
5. **`Java.read`** 55-58 s: o54's measurements (rounds over the class objects ~10 s upper bound
   to reuse arms; the 64-annotation-class rebase throws away a 14-15 s lowering; no way yet
   seen to decide it before lowering). Not started; output bytes must stay identical.
6. **The rest of the shake** listed above: `WasmRefTypeFolder` (5.6 s), `WasmConstantParams` +
   `WasmCalleeParams` (4.8 s, rounds over 4 max), `WasmInliner`, `WasmTreeShaker`,
   `WasmDataPack`, the outliner's greedy selection.
7. **The fine walk** is o64's, not this item's.

A step is kept where it cuts the wall time by 3 s or more on this Worker, the modules the same
bytes: the Workers, the Java, Lisp and Clojure examples. Closed when the goal is met or no
stage holds such a step; what was measured goes to `.kb`.
