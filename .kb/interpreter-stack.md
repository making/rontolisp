# A program's depth ceiling is the product's, not the launcher's

**Invariant: `RontoLispCli.main` NEVER interprets on the thread the launcher called it on.**
It reads `--stack`, then runs the whole command line on a thread of its own
(`SizedThread.WORKER_STACK_BYTES`, 16 MiB) and waits for it. The interpreter's recursion depth is the
PROGRAM's, so a ceiling inherited from the platform is a different product on each one.

## The numbers (measured 2026-09-11, aarch64)

| stack | what the first thread gets |
| ----- | -------------------------- |
| macOS | ~8 MiB |
| linux-x64 | **1 MiB** |

- cl-mustache's spec suite through `asdf:load-system` renders ~**800 KiB** down: measured on
  the product BEFORE this change, where `-Xss` still sized the thread the program ran on,
  `-Xss768k` died and `-Xss832k` ran it (194 cases, `pass=158 fail=36`). An ordinary vendored
  library's own test suite therefore sat INSIDE Linux's default margin, and CI duly went red on
  `ClMustacheSpecE2eTest » StackOverflow` while every local box stayed green. The same jar
  today runs it at `-Xss512k` and at `--stack 1`: the launcher's stack no longer reaches the
  program (re-measured 2026-09-11, linux-x64).
- Interpreter frames cost roughly 1.5 KiB of Java stack per Lisp call: `(defun depth (n)
  (if (= n 0) 0 (+ 1 (depth (- n 1)))))` at 1500 overflows 1 MiB, at 4000 overflows 4 MiB
  and survives 8. **Since `.todo/912` (2026-09-19) a non-tail call is two Java frames
  where it was thirteen, and a tail call is none**: `depth` reaches 35,726 on the 16 MiB
  worker where it reached 10,435, and a tail-recursive chain has no ceiling at all
  (`.kb/interpreter-tail-calls.md`). The frame counts below are the pre-loop ones unless
  dated later; the mechanism -- the worker thread, `--stack`, the overflow report and the
  REPL's recovery -- is unchanged. Since `.todo/i80` (2026-11-06) a function called twice
  runs compiled, in frames of its own: `depth` reaches 47,251 warm where the walk reached
  42,198, and 17,323 on a process's first deep recursion where the walk reached 30,149-32,093
  ([interpreter-compiled-bodies.md](interpreter-compiled-bodies.md), "Frames, tails and the
  stack").
- **That cost is the JIT's, not the program's.** The deepest `depth` a 1 MiB thread holds,
  one JVM per row (2026-09-17, linux-x64, Oracle GraalVM 25.0.4, binary search per round):

  | JIT state | calls |
  | --------- | ----- |
  | `-XX:TieredStopAtLevel=1` (C1 frames only) | 337 |
  | `-Xint` | 373 |
  | first round, default | 511 |
  | warm, C2 (`-XX:-UseJVMCICompiler`) | 997-998 |
  | warm, Graal (default) | 1131-1132, dipping to 1055 |

  16 MiB holds 5986 under C1 only and 20430 warm. CI run 34637528638 held more than 1500 in
  1 MiB. So a depth that overflowed once can fit later in the same JVM, and a test must not
  reuse one (below).

## Mechanics

- `LaunchStack.of(args)` reads `--stack <MiB>` / `--stack=<MiB>` off the RAW arguments
  (the thread must exist before anything parses a command line on it) and CONSUMES the
  option, so no parser downstream sees it (its `CliOptionTable` entry is for `--help`). The
  scan stops at the first bare `--`: everything after it is the interpreted program's own
  argument vector. Refuses anything but 1..65536 MiB.
- **`--stack` is the knob that replaces `-Xss`**: a `java -jar`'s `-Xss` sizes thread 0,
  which no longer runs the program, and the native binary never had one.
- Two arms in `main`. On the native binary on macOS
  (`ObjcInterop.mainThreadHandOverRequired()`, [objc.md](objc.md)) thread 0 parks in the
  AppKit run loop and never returns, so the worker ends the process with `System.exit`
  whatever the code. Everywhere else `joinLaunch` waits and carries the outcome out of
  main: `exit(code)` (0 returns normally, so an embedded caller is not killed), and what
  the worker THREW is rethrown on thread 0 -- an `Error` the CLI does not handle
  (`OutOfMemoryError`) keeps its trace and its failure exit exactly as when launch ran on
  thread 0. An interrupt aimed at thread 0 is remembered and re-asserted, never an excuse
  to stop waiting.
- **A `StackOverflowError` is not one of those.** `runReporting` turns it into ONE line,
  `error: stack overflow (--stack <MiB> raises the limit)`, exit 1 (the trace -- one call
  repeated thousands of times -- only under `RONTOLISP_DEBUG`). `RontoLispCli.run` still
  throws it, so an embedder keeps the `Error`.
- **The REPL survives one** (`ReplBuffer.eval`): it takes `LispEvaluator.controlState()`
  before the buffer and `restore()`s it after catching the overflow. The unwind does run
  every `finally`, but the deepest run with no stack left and can overflow again before
  restoring: without the restore, `(let ((*level* n)) (let ((*b* n)) (+ 1 (sink (+ n 1)))))`
  left `*level*` bound to 1 at the next prompt in one run of three (2026-09-17) -- the
  outermost value, because every pop above the lost one removed its neighbour's binding.
  The leak depends on where the overflow lands, so no test can force it. The state is what binding forms push and pop -- special
  binding depths, `handler-case` frames, the load package stack and
  current package, the load directory and system stacks, the mute flag. Nothing a program
  ASSIGNED is rolled back, as after any error.
- **An in-program landing catches one too** (2027-01-01): `handler-case` (and `ignore-errors`,
  Clojure `try`, Scheme `guard`) and the `handler-bind` pad catch a raw `StackOverflowError` as
  the JVM backend's format-control-less `simple-error`, restoring the control stacks with
  `ControlState.restoreAfterCatch` first (an `in-package` the protected form ran stands; the
  REPL's `restore()` still resets the package). No matching clause rethrows the original
  error. WASM still traps; a self tail call never overflows on any backend.
  [error-handling.md](error-handling.md), "A stack overflow is a simple-error on the
  interpreter and the JVM backend".
- Non-daemon threads a program started (the embedded HTTP server) still hold the JVM open
  after main returns: joining the worker changed nothing about that.

## Threads a program starts (2027-01-01)

**Invariant on the interpreter: a thread a program starts runs on a platform thread of
the CLI's stack -- `--stack`, default 16 MiB (`LispEvaluator.DEFAULT_THREAD_STACK_BYTES`)
-- never on the host's 1 MiB.** `rontolisp:make-thread` (a Lisp program's, Clojure's
`future`/`agent` pool, bordeaux-threads) and a Java program's `Thread`, pool, executor,
`ForkJoinPool` and `CompletableFuture` threads all go through `AsyncRuntime.spawnThread`
with `LispEvaluator.threadStackBytes` (`RontoLispCli` calls `setStackBytes` from
`launch`; an embedder gets 16 MiB). A Java virtual thread (`Thread.ofVirtual`,
`startVirtualThread`) cannot be given one: the interpreter lowering of `Thread.start0`
reads `Thread.virtual` (`JavaBoundary.interpreter` + `libraryField`) and calls
`%java-thread-start-virtual` -> `%make-virtual-thread` -> the host's
`Thread.ofVirtual()`, as before. Measured 2027-01-01 (fresh JVM, linux-x64): an ordinary
recursive method reaches **1,266** calls on the interpreter's virtual thread and
**18,047** on a JDK 25 virtual thread; on a platform thread of `--stack` 1 it dies
between 1,000 and 2,000, and 16 MiB holds 8,000 and overflows 16,000 cold.

- **Overflow boundary**: g11's overflow `simple-error` stays one to Common Lisp, but at
  the Java front end's boundary (`%java-exception-of` / `%java-thrown-text`, interpreter
  only, `%overflow-condition-p` reads the thread's `overflowConditions` values by
  identity) it becomes `java.lang.StackOverflowError`; the interpreter's `%lisp-error`
  gets an arm asking the enclosing library for a `StackOverflowError` object. So a raw
  thread writes `Exception in thread "<name>" java.lang.StackOverflowError` (no frames,
  exit 0), a `Future.get` throws `ExecutionException` with that cause, `invokeAll`,
  `CompletableFuture.exceptionally`, an uncaught handler and `catch (Throwable)` see it
  as a JDK does, and `catch (RuntimeException)` no longer takes it. A Clojure `future`
  deref (`clojure.lisp`) still reports its `ExecutionException` message through
  `%clojure-http-text` (RuntimeException simple-error) -- Clojure's mapping is separate.
- **Memory** (2027-01-01, `MALLOC_ARENA_MAX=1`, `-Xmx256m -Xms256m`, /proc deltas over
  the same process, 100 / 1,000 `new Thread` sleeping):

  | threads | before (virtual) VmSize / RSS | after (platform 16 MiB) VmSize / RSS |
  | --- | --- | --- |
  | 100 | +3 MiB / +2 MiB | **+1,602 MiB / +10..23 MiB** |
  | 1,000 | +3 MiB / +3 MiB | **+16,009 MiB / +86..90 MiB** |

  Reservation scales with `--stack`: 4 MiB gave +402 / +4,010 MiB, 1 MiB +103 / +1,009
  MiB (100 / 1,000). OS threads: 46 -> 149 (100) and 46 -> 1,049 (1,000), where virtual
  threads parked on the carrier pool (46 -> ~51). Repeated runs without
  `MALLOC_ARENA_MAX=1` add glibc's per-thread arenas to VmSize (~30 MiB a thread).
- **No depth guard**; a program starting no thread takes no new code path (compiled
  JVM/wasm outputs byte-identical, checked on the 12 r24 programs plus Java and JVM class
  cases, 2027-01-01).
- Pins: `ThreadTest#makeThreadUsesTheEvaluatorsStackSize`,
  `#aJavaThreadGetsTheStackSizeAndAVirtualThreadItsOwn`,
  `#aStackOverflowInAJavaProgramsThreadIsReportedAsTheJdkReportsIt`,
  `RontoLispCliStreamsTest#aProgramThreadUsesTheStackOptionAndItsOverflowIsReportedAsTheJdkReportsIt`,
  java-spec standalone `threads-started-use-the-stack-the-program-was-given`.

## Compiled JVM output runs on the same size of worker

Until 2026-09-19 a compiled `main` ran the program on the JVM's first thread, sized by `-Xss`
and the platform. Now the emitted `main` is a launcher (`codegen/jvm/JvmSizedMainBuilder`):
`new Thread(null, new Prog(), "main", Integer.getInteger("rontolisp.stack", 16) << 20)`,
start, join, rethrow on thread 0 what the worker threw. The old `main` body is emitted
unchanged as `private static _main$body(String[])`; the class itself is the `Runnable`
(`run()` -> `_main$run(this)`, which catches `Throwable` into the instance field
`_main$thrown`), so no second class file travels.

- **`-Drontolisp.stack=<MiB>` is the compiled twin of `--stack`.** `0` or less hands the size
  back to the JVM (`-Xss`); an unparsable value is the default (`Integer.getInteger`).
- What stays the same: the uncaught-condition report and the `Exception in thread "main"`
  echo (the SAME throwable is rethrown on thread 0; `JvmUncaughtHandler` lives in the body),
  exit codes, `System.exit`/`uiop:quit` from the program, argv, stdin, `java:` seeing a thread
  named `main`, a reflective `main` call observing the throw. An interrupt aimed at thread 0
  is remembered and re-asserted after the join, as in `joinLaunch`.
- A class that also carries the async runtime already has a `run()`: its head dispatches the
  launcher instance, told apart by its null `_asyncLatch` (`JvmAsyncRuntimeBuilder.build`'s
  `launcherRun`). `run` is a tree-shaker root whenever the launcher exists.
- **NOT emitted** -- and the output is byte-identical to before -- when there is no `main`
  (`--no-main`, `-o app.war`) and when the top level runs in `<clinit>` (any
  `rontolisp:jvm-export`, a war: the JVM initializes the class on the caller's thread before
  `main` could move anything). Checked 2026-09-19 by compiling a jvm-export class and a
  `--no-main` class with the jars before and after: identical.
- **A program that reaches `objc:`** (raw or through the spliced `appkit`/`metal`/`scene` layers)
  gets the launcher too, headed by the thread-0 hand-over a native image needs
  ([objc.md](objc.md), "AppKit belongs to thread 0"). Until 2026-09-27 it got none and kept the
  program on the calling thread; the macOS GUI check of the change is recorded there.

### The launcher's footprint (2026-09-19, linux-x64, Oracle GraalVM 25)

- A tail call through a procedure value recurses to the launcher thread's full depth, for the
  Scheme `(define (g self n) (if (= n 0) 'done (self self (- n 1))))` shape and its CL
  `(funcall self self ..)` twin alike; `-Drontolisp.stack` scales how far. The interpreter's
  worker gained the same when the loop in `eval` landed
  (`.todo/912`, [interpreter-tail-calls.md](interpreter-tail-calls.md)): a tail call has no
  ceiling there now -- so on a tail call compiled output is the shallower one again, and on a
  non-tail recursion the two are level.
- Non-tail `(defun depth (n) (if (= n 0) 0 (+ 1 (depth (- n 1)))))`: C1 frames are the fattest,
  and the interpreter's are fatter still -- which is why
  `JvmSizedMainTest` pins depth in a child JVM under `-Xint` (one frame size, 4x margin each
  side) instead of pairing a control as the interpreter's test must.
- Startup and artifact size: the extra thread costs neither to speak of -- every `bench-report`
  benchmark within run-to-run noise, every artifact with a `main` a hair of class and jar.
  `size-report` measures wasm only, so none of its numbers move.

## An embedder compiles on the same stack

`JvmSourceCompiler.compile` / `compileIfExported` (the Maven plugin's `LispSourceSet`) hand
the front end and the backend to a thread of `WORKER_STACK_BYTES` through `cli/SizedThread`
-- the same helper `joinLaunch` uses -- and wait: before 2026-09-24 they ran on the caller's
thread, 1 MiB for Maven's main thread on linux-x64. What crosses: the context class loader
and inheritable thread locals (the `Thread` constructor copies both); `SourceProvenance` and
`CompileWarnings` state is opened and closed inside the body; an `Error` or
`RuntimeException` is rethrown as itself. There is no WASM embedder seam; the playground runs
no threads. `compileProgram` (the CLI's `-o` path) stays on the CLI's own worker.

## Depth is NESTING, never a list's length

Every walk over program forms -- the front end's passes and splice detectors, the reader's
label patch and backquote expanders, the Scheme front end, both WASM backends' scans and
`WasmQuoteCompiler`, `LispEquality.equal` -- recurses on the car and LOOPS down the cdr. A
predicate or collector turns its tail call into a loop by hand, keeping every head check
the recursion applied to each sub-tail; a rewrite goes through `LispTrees.rebuildSpine`
(identity per cell as `LispCons.rebuilt`, the recursive walk's call order). Before
2026-09-24 ~216 walks recursed per element: through `JvmSourceCompiler` on 1 MiB a
`(progn ...)` of 1,400 forms compiled and 2,800 overflowed (`JsonLibrary$Walker.rewrite`);
on the CLI's 16 MiB a quoted list of 100,000 numbers overflowed even interpreted (60,000
ran) and a 400,000-form `progn` overflowed the compile path. After: 50,000 elements on
1 MiB, every backend (`WideListStackTest`).

A list whose tail closes into itself would now loop where it overflowed:
- A `#n=` circle in PROGRAM SOURCE, through a tail, a car, an array or a `#S`, reaches the passes as
  one atom (`LispTrees.shieldProgramForm`, [reader-features.md](reader-features.md)), as does one a
  macro's expansion holds.
- At run time (`compile` of a circular constant) `rebuildSpine` and `equal`
  run Brent's check and throw `LispTrees.CircularListException`, a program-error a
  `handler-case` catches -- the overflow before was not catchable. `(eval (list 'quote x))` of a
  circular `x` answers `x`, as SBCL does (measured 2026-11-05): the quoted datum walk keeps
  sharing and cycles (`LispTrees.rewriteDatumSymbols`).

What still recurses per element, by design: `LispEquality.equalpKey`/`hash` (capped at depth
64), the fdlibm tables, `JvmRuntimeBuilder`'s halving dispatch trees. Nesting still costs a
frame per level: `(g (g ... x))` 2,000 deep overflows `--stack 1` in the reader and 4,000
compiles on 16 MiB in ~6 s.

## Pinning tests

`WideListStackTest` runs the whole command line in process on a 1 MiB thread over
50,000-element lists (a `progn`, quoted numbers, quoted symbols on interpret / `.class` /
`.wasm` / `--component`; a backquote template interpreted and on `.wasm`; a 50,000-form defun body on
`--no-gc`), the source refusal, the run-time `CircularListException`, and
`anEmbedderCompilesOnTheCliStackNotItsOwn` (the CLI on 1 MiB must overflow on the nesting the
embedder then compiles from a 1 MiB caller). `LispTreesTest` pins `rebuildSpine`'s identity
and order and the cycle checks.

`RontoLispCliStreamsTest#mainRunsTheProgramOnItsOwnStackNotTheLaunchersOne` calls `main` on a
1 MiB thread and, right after at the same depth, the CONTROL: `run` on the same thread, which
must overflow, so the test cannot pass on a stack it never needed. A control that fits
doubles the depth and pairs again. The pair used to be two tests sharing a depth searched
once per JVM; the depth was found cold and asserted on warm, and the control failed once under
parallel load (2026-09-17). In the same JVM after warm-up, 200 re-runs at the found depth
all overflowed locally -- the failure needs a JIT whose warm limit crosses the found depth,
which is why the pairing, not a margin, is the fix. `RontoLispCliTest#theStackOptionIsReadOffTheRawArgumentsAndConsumed`
and `RontoLispCliTest#theStackOptionRefusesASizeNoThreadCanBeGiven` pin the flag;
`RontoLispCliStreamsTest#anUncaughtStackOverflowInAFileIsOneLineAndExitOne` the report and
`#aStackOverflowAtTheReplIsReportedAndTheSessionKeepsItsDefinitions` the recovery, in both
languages. `LispEvaluatorTest#aStackOverflowIsCaughtAsASimpleErrorAndRestoresTheControlStacks`,
`#aStackOverflowNoClauseTakesIsRethrownAsItself` and `#aThousandStackOverflowsInARowAreCaught`
(1 MiB threads) pin the in-program catch, the restored control stacks and the rethrow.

`JvmSizedMainTest` pins the compiled launcher: depth under `-Xint` in a child JVM at the
default and at `-Drontolisp.stack=1`/`=0`, the one-line report and exit 1 from thread 0, the
thread's name, the ABSENCE of the launcher from a jvm-export class, and an `objc:`/`appkit:`
class's hand-over (macOS: simulated on the JVM under `-XstartOnFirstThread`).

The in-process test legs mirror the constant rather than the mechanism:
`testsupport/CliStack.BYTES` must track `WORKER_STACK_BYTES` (`RontoLispCliTest` pins it), or
a leg measures JUnit's ceiling instead of the product's ([test-execution.md](test-execution.md)).
