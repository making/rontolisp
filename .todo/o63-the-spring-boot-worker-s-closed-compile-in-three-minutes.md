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

## Measured again 2026-12-20 (third pass; probe pairs, load 10-15, 64 cores)

Base probe vs new probe side by side (`ThreadMXBean` laps on the Worker CLI build,
`-Drontolisp.startup-image=true`): Worker wall 274.9-301.2 s, CPU (user+sys) 893-951 s;
module `d7eb6b36be43be94`, 5,040,949 B. Stages (wall s, base): `Java.read` 59.6; inline 1.7;
user macros 5.5; libraries 4.5; prelude 9.3; splices 0.7; pruner 7.8; start-up run 34.3;
fold 70.3-73.2 (fine set-up 6.0-6.3, fine loop 3.7-3.8, full set-up 5.4-5.5, full loop
52.5-55.5; 1,374,240 walks, 482,279 contexts, 178,971,890 joins, 46,420 of 54,912 reached,
fine abandoned at 10,012,092 joins); `expandTopLevelDefinitions` 10.0-11.5; `AstOutliner`
2.3-2.7. Pre-expand statements (CPU ms, base, `ce` laps): `resolveProgram` 1218-1297,
noWasi block 1098-1136, `DeadTypeBranchPruner` 1198-1320, `FunctionDesignators.dataCalledNames`
698-711, `normalizeBuiltinDesignators` 532-560, `rewriteAsyncSugar` 317-362,
`usesRestartSystem` 256, `needsSignalClauseMatch` 331, `runtimeErrorDispatchReports` 559,
`RedefinedDefuns.names` 215, `OperandArgumentChecks` 363, `CatchTagChecks` 70-76.

### This round (2026-12-20, third pass): nothing kept

- **Fine walk beside the walk without its facts, on two threads: reverted** (commit
  c7ddf020e). Fold 73.2 -> 62.5 s wall on Boot (fine loop 3.8 -> 4.5 beside full loop
  55.5 -> 53.0, the two set-ups 6.1 + 5.5 -> 7.5 parallel, peak RSS +0.3 GB) and Boot's
  module the same bytes; **but `WebMvcApplication`'s Worker changed** 2,443,893 ->
  2,443,932 B (+39 B; sha `379e04bd77814406` -> `17bc1b3f7e0403dd`), while the same
  code with the sequential flag gave the old bytes. Fold decisions were identical (683,602
  walks, 89,316,120 joins, 20,450 of 24,478, 3,938 dropped, 1,723 globals kept); the
  image held 29,094 -> 29,097 objects / 243,625 -> 243,648 B and the fine walk abandoned
  at 10,014,290 -> 10,014,312 joins. Cause (`.kb/startup-image.md`, "The fine walk beside
  the walk without its facts"): the fine walk's class questions (`Run.Questions.ask`) must
  see the sequential state and their side effects (lazily created globals a question
  leaves) must be there before the full walk's heap/`frozen` snapshot and the image; the
  parallel flow ran the full walk's `classObjects()`/snapshot first.
- **A whole-program census for the `LispMacroExpander` scans: reverted.** One table per
  program version cost 420-590 ms on 80-104k forms and was rebuilt 16 times in one Boot
  compile (every rewrite that prepends or appends a form is a new list) = ~7.5 s CPU;
  `expandTopLevelDefinitions` ran 10.0 -> 10.7 s. The scans it replaced mostly
  short-circuit on a match, so a full walk per question loses.
- **Small backend bundle: reverted** (`refreshStructPredicates` off the cons cells, a
  memo for `dataCalledNames`/`functionValueNames`, `collectUnbindable` once): pairs at load
  87 -> 30, module the same bytes; `dataCalledNames` 976 -> 732 ms, `normalizeBuiltinDesignators`
  752 -> 496 ms, `expandTopLevelDefinitions` 11.5 -> 12.0 s (noise): each step under 3 s.
- **Closed Workers and corpus at the reverted tree** (refs not kept): base vs the
  parallel build matched on `rest-controller` `Application` (2,145,196 B,
  `d8f4e0324db798ec`), `hello-mvcfn-spring` (926,861 B, 6,612,382 joins),
  `mvcfn-spring` (1,850,491 B), `hello-servlet`, `hello-session`, `uploads`,
  `hello-blobstore`, `spring-proxies` (2,686,039 B); `spring-boot-webmvc` 5,040,949 B
  (`d7eb6b36be43be94`). Reached sets and per-function counts identical on `Application`,
  `WebMvcApplication`, `spring-proxies` and Boot (the line order differs run to run:
  closure order). Corpus 1-222 of 831 same until stopped; the reverted tree differs from
  the merge base in no source file.

## What is left, measured 2026-12-20 (merged tree, probe pairs, load 10-15)

1. **Backend pre-expand + `expandTopLevelDefinitions` (~18-22 s)**: not by a census;
   parallelize the independent read-only scans on the same list (as the shake does in
   `am/ik/wasm/WasmParallel`), with results merged in order and the earliest failure
   rethrown. Clusters: (a) after the async lowering: `usesP1Streams` 150-180,
   `restartMode` 256, `signalClauseMatch` 331, `runtimeErrorDispatchReports` 559,
   `redefinedDefuns` 215, `unreadReports` (~1.5 s total); (b) inside
   `expandTopLevelDefinitions` before the first `closRegistry` mutation (~20 scans of
   `usesAnySymbol`/`referencesFunction`/`usesSymbol`: `usesGenericFunctionProtocol`,
   `asksApplicableMethods`, `slotProtocol`, `usesMetaclassProtocol`, `namesMopBaseSuperclass`,
   `definesCloserMopFunction`, `JAVA_EXCEPTION_NAMES`, `mayCreateStreamValues`,
   `INTERACTIVE_INTERRUPT_NAMES`, `FUNCALLABLE_CLASS_SPELLINGS`, `needsFindClassRuntime`,
   `needsClassDirectSubclassesRuntime`, `usesRuntimeSetfFindClass`, `referencesClassOf`,
   `slot-unbound`/`slot-missing`, `needsAllocateInstanceRuntime`, `needsCompileRuntime`,
   `referencesMakeInstanceValue`, `needsClassSlotDefsRuntime`, `needsChangeClassRuntime`,
   `runtimeSignalSites`, `needsRuntimeSubtypep(Valid)`, `needsRuntimeTypep`,
   `callsMakeArrayWithAnyRuntimeElementType`, `usesSymbolFunctionWrite`, `namesSystemGeneric`;
   fall back to the sequential body where a protocol flag is true and it would prepend
   forms); (c) the post-expand runtime builder's pure scans over `program`/`wrappers`
   (`programUsesSort`/`CopyList`/`Subseq`/`SeqConversion`/`SequenceCheck`/`StreamCheck`,
   `collectStreamCheckOperators`, `programUsesSet`, `programCallsProgv`,
   `programUsesComputedSymbolValue`, `appliesArrayAccessor`, `computesMakeSequenceType`,
   `sharesPositionRuntime`, `sharesParseIntegerRuntime`, `functionDesignatorNames`,
   `designatedValueProducers`, `takesStringFunction`, `usesRuntimeFunctionBox`).
   Individual rewrites, unchanged: `DeadTypeBranchPruner` 1.1-1.2, `PackageResolver.resolveProgram`
   1.2-1.4, the noWasi block 1.1, `injectMvSpillGlobal` 1.75, `LambdaLists.desugarProgram`
   0.6, `WasmArityBundler.bundle` 0.78 + `bundleLambdas` 0.66 + `widestDispatchArity` 0.61,
   `SpecialVarCollector.collect` 0.58.
2. **The start-up run** 30.8-35 s: `CompiledForms.arguments` (~8 s under JFR; an array and
   an `ArgList` per call; a zero-arg shared empty list needs no array, one or more need a
   fresh array because `CompiledBody.bind` reuses it as the scope's values), per-form
   preamble ~3 s (`PackageResolver.resolve` 1.8 s under JFR, `SpecialVarCollector`,
   `JavaDeclarations.lower`, `resolveStructLiterals`), `Image.<init>` ~2.6 s.
3. **The shake's rest** (`shakeCore` 25.5 s): `WasmRefTypeFolder` + `WasmCallForwarding`
   5.6 s (whole-module fixpoint), `WasmConstantParams` + `WasmCalleeParams` 4.8 s (4 rounds
   max), size-level `WasmOutliner` + `WasmI31Arguments` + `WasmIndexOrder` 4.0 s (greedy
   selection and index orders sequential), `WasmDeadGlobalStores` 2.1, `WasmLocalSink` 1.1,
   `WasmPeephole` 1.1, `WasmInliner` 1.1, `WasmDataPack` 0.9.
4. **`Java.read`** 45-70 s depending on load (`o54`'s merged lowering included); the Java
   lowering is outside this item's scope.

A step is kept where it cuts the wall time by 3 s or more on this Worker, the modules the same
bytes: the Workers, the Java, Lisp and Clojure examples. Closed when the goal is met or no
stage holds such a step; what was measured goes to `.kb`.
