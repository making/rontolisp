# Test execution: how the suite actually runs

## Sequencing

- `src/test/resources/junit-platform.properties` sets `parallel.mode.default` and
  `parallel.mode.classes.default` to `same_thread`. A class opts its OWN methods into
  concurrency only with class-level `@Execution(ExecutionMode.CONCURRENT)` (`@Inherited`,
  and it reaches a `@TestFactory`'s dynamic tests too): today
  `WasmLispCompilerIntegrationTest`, `RoveTestCommandE2eTest`, every subclass of
  `AsdfLibraryE2eSupport` (Ironclad, Jose, Rove, Sxql, ...), `ClPostgresE2eTest`,
  `SchemeSpecE2eTest`, `StarlarkSpecE2eTest`, `JavaSpecE2eTest`, `UnclosedOutputFileE2eTest`,
  `eval.LinalgGpuDeclineTest` (its flag-on runs take a lock when a device answered the probe:
  `DeviceResidency` is not thread-safe), `WasmLispCompilerTest`, `cli/RontoLispCliTest`,
  `WasmTreeShakerCorpusTest`, `JvmDeadMethodEliminationCorpusTest` ("Concurrent methods"
  below) and the in-process JVM-backend classes of "Running a compiled class in process,
  concurrently". The price of admission is that no two legs share a file, a table or a
  process-global: a compiled `main` run in process goes through `ThreadStdio`; the
  `ql:quickload` cache every `ClPostgresE2eTest` leg fills is safe because installs are atomic
  (`.kb/dists.md`).
  Everything else -- including all of `am.ik.gpu` / `eval.LinalgGpuTest` -- runs one method
  at a time in one thread. `eval.LinalgGpuTest` costs MINUTES that way on a Mac and carries a
  `@Timeout` so that a run which is merely slow cannot be mistaken for one that stopped
  (`.kb/gpu.md`, "What `eval/LinalgGpuTest` costs").
- Inside ONE method, independent evaluations (own evaluator, own streams) run at once
  through `testsupport/Concurrently`, one thread per core at most: `LinalgGpuDeclineTest`,
  `SimdParallelTest`, `QuantizedMatrixTest`.
- **Trap: `[rontolisp] JUnit parallelism = N` at the start of a run is NOT evidence of
  parallel test execution.** It is `CoreCountParallelismStrategy` printing the value it
  derived for `junit.jupiter.execution.parallel.config.custom.class`, which governs
  intra-class parallelism only for a class that opted in.
- `pom.xml` surefire runs `reuseForks=true` with a fork count sized at test time from the
  FREE cores (processors minus the 1-minute load average, eight per fork, floor 2; the
  `size-test-forks` execution prints it, `-Drontolisp.test.forkCount=N` pins it).
  `CoreCountParallelismStrategy` subtracts the load the same way. With the heavy classes
  concurrent, more forks lose on a saturated box (each fork pays its own JIT warm-up). A fork
  is a separate JVM PROCESS, so nothing in one process's heap (a weakly-keyed cache, a static
  counter, `am.ik.gpu.DeviceResidency`'s live set) is visible across forks; surefire
  guarantees neither which fork nor what order.
- Each fork's heap is `-Xmx6g` in surefire's `argLine`, not the JVM default: the CI runner's
  ergonomics heap (~4 GB on the 16 GB runner) died with `OutOfMemoryError: Java heap space`
  from cumulative pressure, not one bad test. Two forks times 6 GB is the most the 16 GB
  runner affords beside Maven itself and the wasmtime host compiles.

## One standalone case of `java-spec.yaml`

`-Dtest='JavaSpecE2eTest#standalone' -Drontolisp.java.spec.standalone=a-file-of-tests,soft-assertions`
runs only the standalone cases whose names hold one of the texts: the corpus case of
`rontolisp test` alone is 75 s of its five legs (2026-11-28), the 130 standalone cases far
more.

## YAML test resources

Every test's `YAMLMapper` is made by `YamlResources.mapper()` / `mapperBuilder()`, whose
snakeyaml-engine `codePointLimit` is 64 MiB: the default 3,145,728 code points sat some
10,000 below `java-spec.yaml` (measured 2026-12-31). Its settings keep
`allowDuplicateKeys(true)` because `YAMLFactoryBuilder.loadSettings` turns on
`STRICT_DUPLICATE_DETECTION` for settings that disallow duplicates, which the default
factory (no settings) never does; parsed documents are otherwise the default factory's.

## CI shards

The CI test job is two jobs, `test-e2e` and `test-rest`, each on its own 16 GB runner with
its own 2-fork heap budget. The cut is the `am.ik.rontolisp.e2e` package (subprocess-spawning,
wasmtime compiles, network) versus everything else. The split is CI-only: a local
`./mvnw test` runs the whole suite in one reactor.

`test-e2e` also installs wasm-tools: `JavaSpecE2eTest`'s host-log leg builds a host of
`wasi:logging` from WAT and composes it with a component, and skips without the tool.
`test-rest` has none, so the compositions of `NoGcWasmComponentImportE2eTest` skip there.

Selection is two property-activated surefire profiles in `pom.xml`
(`-Drontolisp.test.scope=e2e` narrows `includes` to `**/e2e/*Test.java`, `=rest` narrows
`excludes` by the same pattern); the base configuration (`forkCount`, `argLine`,
`reuseForks`) is untouched. The profiles exist because `-Dtest` cannot express the cut: an
exclusion-only `-Dtest` resolves every non-test class on the test classpath and died in
discovery on `Bf16NarrowBench` (`NoClassDefFoundError: jdk/incubator/vector/Vector`).
**Both sides use the SAME single-level pattern deliberately**: `**/e2e/**/*Test.java` as an
`includes` entry matches NOTHING (the shard ran 0 tests and passed vacuously), while as an
`excludes` entry it works. Single-level on both sides also fails safe: a future `e2e`
SUBPACKAGE's tests match neither side's pattern, so they run in `test-rest` instead of
silently dropping out of CI -- extend both patterns together if a subpackage ever appears.
Every test class is `*Test.java`, so the two shards partition the classes exactly.

Fork heap peaks (jstat, `forkCount` 2) reach ~5.7 GB in both shards, as one-sample
allocation bursts that are collected: the floor stays `-Xmx6g`, and no shard's heap moves
until its own numbers say so. On CI `test-e2e` runs ~470 fewer tests than locally:
`ClojureDifferentialParityTest`'s factory aborts without `clj` on PATH (environment gating,
not a sharding artifact).

Partition safety: the shards share no checkout, port space or `/tmp`; the only coupling is
the caches. The wasmtime module cache is keyed per module and content-identical for one tree;
the shards still save under separate lineages (`wasmtime-modules-*`, `test-e2e` under
`wasmtime-e2e-modules-*` with a restore-key into the warm full cache) so no save races. Both
shards install OpenBLAS and the same pinned wasmtime, because each owns classes needing them.
The module cache accumulates earlier trees' modules through that restore-key and once evicted
every other cache from the repository's 10 GB budget, so both shards trim the directory to the
newest 3 GiB before the save, and `native-stubs` does not cache its Rust build. `exec-jar`,
`release` and `examples` chain through the native binary's jobs (`native-image` builds,
`native-image-verify` tests, both `fail-fast: false`, so a failed verify re-runs without a
rebuild); both shards run on pull requests; `examples` never runs on a PR, nor on a release's tag.

**A runner out of memory leaves no report.** The log ends in `Killed` (the `/bin/sh -c`
surefire wraps a fork in, its fork SIGKILLed) and, milliseconds later, `The runner has
received a shutdown signal`: no failed test, no surefire report, the other jobs skipped. So
every `[rontolisp] JUnit parallelism` line, one per class start, carries `memory available`.
The known case: a generated dispatch grew a module eightfold in wasmtime's peak
([clos.md](clos.md), "`change-class`"), the two wasm legs of `AsdfMetaobjectsE2eTest` compiled
at once (4.4 + 7.2 GB) beside `ClPostgresE2eTest`'s CLI JVMs. Surefire's class order differs
run to run, so **a single green run says nothing about the margin**.

### The binary's memory in a test

**A test starts the native binary through `testsupport/NativeBinary`**, which tells it how
much memory the machine has (`-XX:MaxRAM=`) and so bounds its heap, 80% of that: 2 GB, or 1
GB for a leg of `FetchSpecE2eTest`, whose served programs compile up to seven legs at once
(4 GB where a pom's profile brings Spring). The binary's own bound is 80% of the machine,
one process's share; both collectors take `-XX:MaxRAM=`. A process past its bound fails its
own leg with an `OutOfMemoryError`: with no bound a compile grows for what it holds
([native-binary-heap.md](native-binary-heap.md)), and nothing else would report one that
holds more.

Without it CI's Linux `native-image-verify` died four times on 2026-12-29, 53 to 70 s after
`FetchSpecE2eTest` started beside the corpus in the three that left a log (memory available
14.0, 11.9, 9.3, 7.2 GB, then nothing). Reproduced in a cgroup of 16 GB without swap, 4
processors, 2 forks (`systemd-run --user --scope -p MemoryMax=16G -p MemorySwapMax=0 -p
OOMPolicy=continue` around `taskset` and the job's command):

| 2026-12-29, the binary of that day | no bound | bounded |
| --- | --- | --- |
| the job, the cgroup's peak | OOM-killed 131 s into `CiSpecE2eTest` and `FetchSpecE2eTest` | 9,931 MB, its six classes green (15,246 tests) |
| `FetchSpecE2eTest`'s `servlet` and `guestbook` alone | 16,384 MB, OOM-killed | 4,440 MB |
| `guestbook`'s six compiles at once, RSS each | 0.8 to 5.6 GB, 17.6 s, 68 CPU s | 0.7 to 1.0 GB, 17.4 s, 66 CPU s |
| the corpus to wasm | 8.1 GB, 149 s, 175 CPU s | 2.3 GB, 154 s, 233 CPU s |
| the corpus to a class | 6.6 GB, 101 s, 104 CPU s | 1.7 GB, 100 s, 126 CPU s |
| `rest-controller`'s closed Worker, 4 GB | 6.5 GB, 104 s, 250 CPU s | 3.3 GB, 103 s, 258 CPU s |

The same bytes either way; half of each bound still compiles (`guestbook` in 512 MB, the
corpus in 1 GB at 162 s). The bounded peak is the fetch corpus's legs, each 2.1 to 2.9 GB for
ten seconds over a 16 MiB body; the corpus's compile at its own peak beside them makes 11 GB.
**2026-12-30**: after `concatenate` to a packed vector copies directly
([concatenate-result-families.md](concatenate-result-families.md)) the whole fetch-spec
corpus on four legs at once (`FetchSpecE2eTest#e2e`, native binary, load 25-95) peaks at
0.49 GB (interpreter), 0.66 GB (JVM), 1.11 GB (native executable) and 1.20 GB (component
wasmtime) -- 2.69 GB together -- and took 9.4 s of test time at load 95.
The build's profile is not the reason: the tree's binary without one grows alike. The serial
collector (macOS) grows less: the corpus 2.9 GB to wasm and 1.9 GB to a class, bounded 2.2 and
1.6 in the same times. The job was near the limit before (the binary of 2026-12-22 took 10.7
GB for `servlet` and `guestbook` alone), and nothing showed a week's growth: a `native-image`
build that fails on one platform skips `native-image-verify` on all three, and macOS's failed
on every run from 2026-12-23 on.

`ExamplesE2eTest` starts the binary unbounded: its legs run one after another with nothing
beside them.

The NEXT split, decided, not built: when a shard fills its runner again, split `test-rest` by
package -- the `codegen.*` wasmtime-compile owners versus everything else -- as a third scope
value on the same profile mechanism. Class-name-hash sharding is rejected (surefire ordering
is unspecified and cache keys multiply). If `test-e2e` overflows instead, quarantine its
single heaviest class by name into a third job. `forkCount=3` is not on the path: two 6 GB
forks already fill the runner.

## Running a compiled class in process, concurrently

`JvmLispCompilerTest`, `JvmLinalgSimdAccelCompilerTest`, `JvmSimdAccelCompilerTest`,
`JvmLinalgGpuAccelCompilerTest`, `JvmSimdParallelCompilerTest`, `JvmBFloat16ArrayTest` and
`JvmQuantizedMatrixTest` load each compiled class into its own `URLClassLoader` and call its
`main` in the test JVM, with methods CONCURRENT. What makes that safe:

- **Standard streams: `testsupport/ThreadStdio`.** A compiled class reads
  `System.out`/`err`/`in` with a `getstatic` at every use, so `System.setOut` around
  `main.invoke` is process-wide and two concurrent methods read each other's output.
  `try (var _ = ThreadStdio.out(baos)) { main.invoke(...); }` points the calling thread's
  slot at a target. The slots are `InheritableThreadLocal`s: a thread the program STARTS
  (the sized-stack main, `make-thread`, the `--parallel` workers) writes where its creator
  does. A REUSED thread does not -- the ForkJoin common pool's workers inherit nothing -- and
  its output reaches the process's real stream: missing from the capture, never in another
  test's. **A `System.setOut`/`setIn`/`setErr` in a concurrent class is the bug.**
- Per-method state: scratch files go through the `@TempDir` field (per method under the
  default lifecycle; a full run leaves nothing in the project root), and each program's
  statics -- `_stdinReader`, the embedded SIMD pool, the embedded GPU residency -- live in
  its own loader.
- Process-wide state, locked: `TlsTestSupport.withTrustStore` sets `javax.net.ssl.trustStore*`,
  so its callers hold `@ResourceLock(Resources.SYSTEM_PROPERTIES)` and every other TLS run
  holds it `READ`. A `--gpu` run takes `testsupport/GpuDeviceLock`, a provider that
  serializes while `LinalgGpu.available()` and hands out nothing without a device:
  concurrent use of one device from several embedded `am.ik.gpu` copies is unmeasured.
- Socket tests: `.kb/tcp-sockets.md`, "Socket tests".

**A static field on a supertype that constructs a subtype deadlocks class initialization**
under concurrent tests: `LispFloatArray` (a sealed interface with default methods, so
initialized before any permit, JLS 12.4.2) once held a `WIDTHS` field constructing its permits,
and two threads entered the cycle from opposite ends. Now `LispFloatArray.widths()` over a
holder class, pinned by `LispFloatArrayInitTest`. A hang in a concurrent class is a `jstack`
away from its cause.

## What `WasmLispCompilerIntegrationTest` spends its CPU on

Its ~3,100 `WasmLispCompiler.compile` calls, not wasmtime; the compile-path CPU work is in
`.kb/wasm-ref-type-fold.md`, `.kb/optimize-dead-code-elimination.md`,
`.kb/adding-primitives.md`. **A hot method past 8,000 bytes of bytecode runs interpreted**
(`HugeMethodTest`); that alone was a sizable share of a WASM compile.

## Two builds on one machine: every shared constant collides

Several sessions build this repo at once, one worktree each, and `/tmp` and the port space
belong to the MACHINE. A name built from a constant -- a directory, a file, a port number
-- is therefore shared with every other build running the same test, and the failure looks
like a broken feature rather than a broken harness (seen: dozens of failures in one class
only, each a real feature answering another run's program; `Address already in use`; a
wasmtime **Bus error** reading a module file another run was overwriting).

The rules, and which device to reach for:

- **Every staged file goes through the per-thread, per-PID scratch directory**
  (`WasmLispCompilerIntegrationTest#path`). A `/tmp/...` literal in a test is the bug.
  The per-PID root is `testsupport/ProcessScratch`: deleted at JVM exit, and a killed
  JVM's leftovers are swept by the next one (unswept, they once filled the disk: 6.7 GB).
- **A fixture's Lisp is no exception**: `asdf-metaobjects-demo/classes-tool.lisp`'s `generate-op`
  writes into `target/classes-generated/<random>/`, one directory per load (one per backend leg),
  located from the fixture's `*load-truename*`; `AsdfMetaobjectsE2eTest` deletes the tree after
  the class. Not `/tmp` (shared with every build, and nothing swept it), and not deleted by the
  Lisp itself: the compile path reads the generated file after the load-op returns.
- **A listening port is the kernel's to choose, not the test's.** `wasmtime serve --addr
  127.0.0.1:0` binds an ephemeral port and prints `Serving HTTP on http://127.0.0.1:PORT/`;
  the script reads the port back out of the log (`#awaitServePort`) and nothing is ever
  guessed. Use this wherever the port only has to reach a curl in the same script.
- **Reserving a port with `new ServerSocket(0)` and closing it is the WEAKER device** and
  belongs only where the number must exist before the server does: compiled into a guest
  program, or probed by the Java side after the script exits. The window between the close
  and the real bind spans a whole compile and is wide enough to lose (once in 45 cases
  under three concurrent runs). Such cases go through `#overAReservedPort`, which re-runs on
  a fresh port when the output says `Address already in use`. The script must also WAIT FOR
  ITS OWN BIND (`#awaitServeBound`, the server's `Serving HTTP on` line) before any readiness
  curl: wasmtime compiles before it binds, a loaded suite outlasts any fixed sleep, and the
  port's new owner answers the curl instead.
- A server whose bind failure is not checked turns this into something worse than a red
  test: the losing run connects to the WINNER's server and asserts against it. The TLS
  case did exactly that until its `openssl s_server` log was read back.

Still on the weaker device without a retry: `e2e/ServeComponentE2eSupport#freePort`, and
the `ServerSocket(0)` helpers the Clack / Ningle / Lack E2Es each carry. They reserve much
closer to the bind, so the window is small rather than absent.

## A test that runs a program in the project root

The working directory is a shared constant too, and the worst one: a Java process cannot
change its own, so a test that runs a program IN PROCESS runs it in the project root, where
both surefire forks, every other build on the box and every orphaned one already live.

What it cost on `JvmDeadMethodEliminationCorpusTest`, which compiles the ci-spec corpus twice
and compares the two runs' stdout: one in-process corpus run writes dozens of top-level entries
into the project root (ci-spec cases use RELATIVE paths); its snapshot/delete-what-is-new
cleanup deleted files another process created there meanwhile; and in the other direction
another process deleting the harness-staged `./wpc-sub/` made the second run's
`wild-pathnames` answer `NIL` -- a flake that passed in isolation. `%list-directory` is
`File.list()`, which answers `null` for anything unreadable and never signals
(`.kb/directory-listing.md`), so a vanished directory reads as an empty answer rather than an
error.

**The rule: a test that RUNS a program gives it a working directory that run owns.** In
process that is impossible, so the program goes in a SUBPROCESS with `ProcessBuilder#directory`
-- which is what `JvmDeadMethodEliminationCorpusTest` does, one fresh `@TempDir` child per run
(`CiSpecE2eTest` always did). Both runs then start from the same staged state, the verifier
check is a real JVM launch rather than a `URLClassLoader`, and there is nothing to clean up:
the class asserts the project root gained nothing, and `CorpusFixtures` carries no
remove-what-is-new pair for anyone to reach for.

## Concurrent methods

The slowest classes were each one long method, so neither fork could overlap their work:

- `WasmTreeShakerCorpusTest`: a parameterized method per WASI mode, concurrent; the three
  levels compile side by side (`COMPILE_THREADS`, a quarter of the cores, 1..2) and every
  `wasm-tools` check is its own child process. **Trap: a compile of the corpus holds a
  gigabyte live** (2026-12-23): six at once in 6 GB made 65 and 68 full collections, a median
  of 6.1 and 5.9 GB left behind them, and died of `OutOfMemoryError` in three runs of four,
  alone in the fork too; four at once made one full collection.
- `JvmDeadMethodEliminationCorpusTest` absorbed the OSR backedge guard (it compiled the
  identical program at the identical two levels): one front end, the two compiles side by
  side, the two runs side by side (each owns its directory).
- `cli/RontoLispCliTest`: concurrent; the methods that capture `System.err`/`System.out` live
  in `cli/RontoLispCliStreamsTest`, which stays sequential.
- `WasmLispCompilerTest`: concurrent (in-memory compiles only).

Traps:

- **`System.err` is one slot.** A capture by `setErr` in a concurrent method sees every other
  method's output and restores over another's capture. `testsupport/ThreadStdio` (and
  `UndefinedWarnings` on it) routes by THREAD instead. A method that must read the process
  stream belongs in a sequential class of its own.
- **`@Isolated` on a `@Nested` class serializes the WHOLE enclosing class**, not just the nested
  one: JUnit moves the global read-write lock to the top-level class and forces its
  descendants to `SAME_THREAD` (wall time becomes the sum of the methods). Class-level `READ`
  locks with method-level `READ_WRITE` on `System.err` convoyed nearly as badly. A separate
  top-level class costs nothing: classes run one at a time per fork.
- **A `@TempDir` FIELD under `@TestInstance(PER_CLASS)` is re-injected and deleted per method.**
  Concurrent methods share the field, so one method's cleanup deletes the directory another is
  running in (seen as `NoSuchFileException` on a file the test had just created). Take it as a
  method parameter.
- **A leg's directory named after something two cases share is a shared file.** Spec E2E
  tests key a case's directories by its unique name, never by its file: `JavaSpecE2eTest`
  named them by the file, three standalone cases are `app/Main.java`, and a JDK leg ran
  another case's program once in a full run (the class alone passed). Its `standalone`
  factory asserts the stems are distinct.

## No test reads a clock to judge cost

No pin bounds one elapsed time by another or by a constant: on a loaded 4-vCPU runner with
methods CONCURRENT such a ratio was in effect a ~500 ms absolute budget, failed CI 22 times
with no product change, and several could not fail on the regression they named
(`.kb/character-sequence-io.md`). A cost invariant is pinned by something the machine cannot
move:

- the mechanism's own state or shape -- the memory slots of the compiled class
  (`.kb/string-index-cost.md`), a helper call counted in the bytecode or the module
  (`ownCallsIn`, `WasmLispCompilerTest#storeCalls`), a library defun's source shape, a
  table's order slots (`RontoHashTableTest`);
- a wasmtime FUEL budget (`WasmLispCompilerIntegrationTest#compileAndRunWithFuel`): an
  instruction count, identical on every machine. Size the program so the fixed cost sits
  several times under the budget and the regression orders of magnitude over it, and write
  the measured fuel beside the budget. Blind spot: one `array.copy` / `memory.copy` costs the
  same fuel whatever its length;
- an allocation budget (`com.sun.management.ThreadMXBean#getCurrentThreadAllocatedBytes`
  around one call on the current thread);
- for concurrency, a latch or a thread's state (`Thread.getState`, `ThreadMXBean`'s locked
  monitors), never "finished within N ms". A timeout is a generous hang guard only.

Lower bounds on a sleep (`(sleep 0.05)` took at least 40 ms) stay: the platform guarantees
them.

**`ExamplesE2eTest`'s per-process cap (`TIMEOUT_SECONDS` = 240) stays a hang guard: a leg that
is slow with nothing hung declares `timeoutSeconds` in `examples/examples.yaml`** (pinned by
`ExamplesE2eTest#theLegsOptionsGoAheadOfACommandLineAndAfterAFile`). One does, at 600: the
scalar interpreter leg of
`examples/deep-learning-from-scratch/ch06/weight-init-activation-histogram.lisp` (2026-12-23,
64 cores, load 8-60: native binary 180-203 s wall = CPU, one thread; exec jar 129-147 s wall,
234 s at load 70-85). The cost is `linalg.lisp` interpreted without `--simd`: a 1000x100 .
100x100 `matmul` ~10 s (22 s the first), a 1000x100 `randn` ~5 s; the program runs 15
products.

Longest legs under the default (exec jar, 2026-12-23, whole legs, compile and run; only
`java/`, `deep-learning-from-scratch/` and `llm/` timed): `java/spring-di` component 184 s,
JVM 115 s, Preview 1 108 s at load 60-160; then `java/reflection` 52 s, `java/mustache` 48 s;
the next outside `java/` 22 s. The suite prints no leg's time: read the `testcase` times of its
surefire XML.

## Determinism a test assumes but the JVM does not owe it

- **A test asserting an exact `residentBytes()` must KEEP ITS ARRAYS REACHABLE**
  (`aCollectedHostArrayTakesItsResidentCopyWithIt`): `Reference.reachabilityFence` on every
  array the total counts, after the last assertion, and never pass an array anonymously
  (`Gpu.map(op, a, 0, new float[n], 0, n)`).
- **A PROCESS-WIDE counter's diff around one call is not that call's own effect.**
  `DeviceResidency.dirtyCount()`/`backingCount()` are live-set sizes over a shared weakly-keyed
  cache; `System.gc()` is a hint, not a guarantee. Use the PER-HANDLE predicate
  `DeviceResidency.dirty(Object)`/`.backed(Object)`, exposed as
  `GpuThresholds.isDirty(Object)`/`.isBacked(Object)`.

## In-process program work runs on the CLI's stack, not JUnit's

The CLI runs the whole command line -- the interpreter AND the compile path's passes and
backend -- on a thread of 16 MiB (`SizedThread.WORKER_STACK_BYTES`,
[interpreter-stack.md](interpreter-stack.md)). A JUnit worker carries the JVM default, 1 MiB
on linux-x64, so a test that interprets or compiles IN PROCESS would measure the harness's
ceiling instead of the product's. `testsupport/CliStack` runs a body on a thread of
`CliStack.BYTES` and rethrows what it threw as itself (`call`; `callWithin` adds a wall-clock
cap and abandons a body still running); `testsupport/CliStackExtension`
(`@ExtendWith(CliStackExtension.class)`) moves every test method body of a class there, with
lifecycle methods and resource locks left on the JUnit worker. `RontoLispCliTest` pins
`CliStack.BYTES` to the CLI's default. A `StackOverflowError` from a leg on this stack is a
real depth regression, not a stack-size accident.

Users: the interpreter legs of `AsdfLibraryE2eSupport` (cl-mustache's spec suite alone
recurses past 1 MiB), `SchemeSpecE2eTest`, `StarlarkSpecE2eTest` and `SicpCorpusE2eTest`, and
-- by the extension -- the in-process JVM-backend classes `JvmLispCompilerTest`,
`JvmBFloat16ArrayTest`, `JvmLinalgGpuAccelCompilerTest`, `JvmLinalgSimdAccelCompilerTest`,
`JvmQuantizedMatrixTest`, `JvmSimdAccelCompilerTest` and `JvmSimdParallelCompilerTest`.

**How much stack a depth costs depends on the JIT, so the failure is order-dependent.** With
parallel execution enabled every test, `SAME_THREAD` or not, runs on a ForkJoin worker of the
default size; a wide program meeting a recursing pass before the JIT has compiled it overflows
(an interpreted frame is several times a compiled one) in a full run and passes alone
(`JvmLispCompilerTest#compileAndRunABranchSpanningPastTheSigned16BitOffset`, one `progn` of
2,800 forms, overflowed in `CompileTimeBoundp.scan`). Walks
that recurse on the cdr make the depth the LIST's LENGTH, not the program's nesting: such walks
loop down the spine and an embedder compiles on the CLI's stack
([interpreter-stack.md](interpreter-stack.md), "Depth is NESTING"); `WideListStackTest`
compiles 50,000-element lists on 1 MiB.

## A test that never ran the mechanism it asserts on

A test exercising a THRESHOLD-gated mechanism must build a shape clearing the threshold
**gating the mechanism under test**, on the machine it runs on. Otherwise nothing errors: the
gated path declines, the fallback computes the same answer, every assertion passes, and the
test pins nothing. Three spellings (all found in the `--gpu` suites; per-test detail in
`.kb/gpu.md`, "Tests"): a shape sized off threshold A while mechanism B is under test; a
`Long.MAX_VALUE` sentinel put through arithmetic (`2 * threshold` wraps NEGATIVE, and a
following `Math.max(floor, ...)` hands back the caller's own floor); a hard-coded dimension
predating a second backend.

- Best proof: a RUNTIME census -- a counter only the accepted path moves
  (`GpuThresholds.residencyHits()`/`.residencyMisses()`). Where the mechanism runs in another
  loader/process, assert the SHAPE against the threshold via
  `GpuThresholds.acceptedForSize(threshold, elements)`.
- A census over a TABLE of cases wants both bounds -- `accepted > n` AND `declined > n`;
  `codegen/jvm/GpuOfferDifferentialTest` is the model.
- **The census must not sit downstream of the sizing it checks.**
- **Deriving a shape from the threshold accessors is right and not enough**
  (`am/ik/gpu/MetalGpuTest` is one-backend). **Every threshold you read is either a size or a
  `never`, and the expression must answer sensibly for both** -- branch on the sentinel, or
  clamp before multiplying, and never let `Math.max` with a floor disguise the result.
- `am/ik/gpu/GpuDeclineTest` is "what every machine must do, with a GPU or without", so its
  shapes are deliberately hard-coded; which of its enumerations become free device-present
  pins and which go vacuous differs between Metal and CUDA (`.kb/gpu.md`). When writing a
  device-present sibling, **assert an accepted baseline at the same shape first**.
- Whose arrays the baseline uses is a per-backend fact: SIZE-derived declines need a baseline
  over its OWN arrays with the enumeration operand left fresh (`GpuTest`); STRUCTURE-derived
  declines need the enumeration operand made resident ON PURPOSE (`MetalGpuTest`). CUDA's
  `CudaGemm.stage()` `put`s an input into the residency unconditionally on first sight; an
  accepted Metal `gemm` leaves `isBacked` false on both inputs.
- **Proving a test vacuous takes a mutation, not an argument**: restore the old constant with
  the new census in place; if the value assertions still pass and only the census fails, the
  test was pinning nothing.

## Decoded text and the argmax alarm

A model's decode is the one output a value, a shape or a length assertion cannot police.
One moved argmax -- from a reduction order, an accumulator boundary or a routing decision
-- is a different sentence that still reads like English, while every count and every
tensor shape around it stays exactly as it was. The alarm has to be the TEXT.

Three pins, in the order a lane reaches them:

- **`ci-spec.yaml`: `transformer-greedy-decode-text-cross-backend` and
  `gated-delta-rule-greedy-decode-text-cross-backend`.** Seeded synthetic models -- a
  1-layer dim-128 transformer over a KV cache, and a 2-head gated delta rule whose state
  is carried across tokens -- decoded greedily, printing the token ids, the words and the
  top-2 logit margin in thousandths. Four backends x scalar/`--simd`, on every push AND
  every pull request, and the corpus's only `vec:` shapes above the SIMD length gates
  (`.kb/vec.md`). Untrained, so the words are garbage; garbage that changes when a
  reduction order moves is the same alarm a trained model gives. All eight legs agree on
  every id, word and printed margin, with ample headroom at the printed thousandth.
- **`examples/examples.yaml`: `llm/llm.lisp` over the checked-in stories260K** (and
  stories15M when it has been downloaded), `equals` against `run.c`'s own text. This is
  the REAL-checkpoint pin, and the reason the synthetic ones exist rather than replace it
  -- `ExamplesE2eTest` `needs: release`, so it never runs on a pull request, it is the one
  job allowed to be red, and `./mvnw test` skips it. The real decode is far too slow on the
  scalar interpreter for an always-run lane, and the ci-spec driver cannot stage its 1 MB
  checkpoint.
- **`examples/llm/deltanet-check.lisp` and `shortconv-check.lisp`**: the layer arithmetic
  against a float64 transcription of the PyTorch reference, same job and same caveats.

**What none of them covers**: no published checkpoint's decode is pinned anywhere CI can
run -- TinyLlama, SmolLM2, Qwen3-0.6B and Qwen3.5-0.8B are gigabytes and outside the repo
by design. Qwen3.5-0.8B's greedy answer is written down in `examples/llm/README.md`, which
is findable by someone who thinks to look and is strictly weaker than detectable. A
synthetic Gated DeltaNet fixture is the closest the repo gets, and it pins the
recurrence's SHAPE, not a trained model's weights.

## A single-backend test the corpus already pins

`ci-spec.yaml` runs every case on all four backends (x `--simd`) in CI's native job (and the
scalar INTERPRETER and JVM legs in every plain test job, "The corpus in the plain test job"),
so a `JvmLispCompilerTest` / `WasmLispCompilerIntegrationTest` / `LispEvaluatorTest` method
whose whole program sits inside one case's `source` and whose expected output inside its
`expected` pins nothing the corpus does not. Keep: methods a `.kb` file or a source comment
names, a case with `expectedByBackend`, any other assertion. A regression the cheap legs do
not cover (WASM output, `--simd`, standalone cases) surfaces in CI's native run or in the
native E2E run (`.kb/running-backends.md`). Add a case to the corpus rather than a
per-backend method.

## The corpus in the plain test job

Without `-Drontolisp.binary`, `CiSpecE2eTest` runs the scalar `INTERPRETER` leg of the shared
corpus (1,429 cases) through an always-present stand-in: `java -Xmx6g -cp <test classpath>
am.ik.rontolisp.cli.RontoLispCli`, a child process because the corpus needs a working
directory of its own (`@TempDir`). The rest of the legs -- JVM, WASM, WASM_COMPONENT,
`--simd`, the standalone cases -- report themselves skipped; the native legs keep the
full check. The JVM leg's per-case expected output is pinned in the plain test job by
`JvmDeadMethodEliminationCorpusTest` (it already compiles and runs the corpus at two levels,
so it passes `alpha beta` and slices the run against each case's `jvm` lines at no compile
cost). WASM output is not pinned there: one corpus WASM compile costs 463 s CPU through
the JVM and a wasmtime run of the module peaks ~4.4 GB.

Measured 2026-12-23 through the classpath stand-in on a 64-core box at load ~80 (wall /
user+sys CPU; a fresh JVM for every command):

- INTERPRETER shared corpus: 28 s / 133 s.
- JVM shared corpus: compile 120 s / 452 s, run 47 s / 122 s.
- WASM shared corpus: compile 98 s / 463 s, wasmtime run 44 s / 231 s.
- WASM_COMPONENT shared corpus: compile 97 s / 448 s, wasmtime run 48 s / 233 s.
- 91 standalone cases on the INTERPRETER: 158 s / 536 s (a JVM start each).

The native leg spends ~7 min on all 8 legs in `native-image-verify`; CI `test-e2e` takes
~32 min, so only the INTERPRETER line joined the plain test job.

Moving a method into the corpus, the rules:

- The corpus is ONE program per backend, so a moved case must define no name another case
  defines: a compiled backend resolves a `defun` across the whole program, and a collision
  breaks EARLIER cases on every leg (`Function expects 1 argument, got 0`). Also stays in
  Java: a name an existing case already has, output depending on global counters (`gensym`),
  programs a WASM target cannot build or run (threads, TCP, TLS servers, `getenv`,
  `(set nil 1)`), and output that changes only inside the whole corpus.
- A YAML `expected` that ends in a blank line needs `|+`; plain `|` drops it.

## The corpus against SBCL

Every backend is compared to the same hand-written `expected`, so an expectation that is itself
wrong passes on all four. `CiSpecE2eTest#sbcl` runs the corpus under SBCL (one process, in order,
through `src/test/resources/ci-spec-sbcl.lisp`) and compares each case with its `expected`
(the interpreter's). It needs no native binary and runs in `./mvnw test` whenever `sbcl` is on the
`PATH`; CI has none, so it is a local check. About 13 s for the 945 compared cases.

- **A case SBCL legitimately does not match says why in `sbcl:`** and is left out of the run (not
  run at all, so a case that crashes or hangs SBCL costs nothing). The reason starts with
  `extension:` (rontolisp-only names, syntax, bundled libraries), `deviation:` (documented; names
  the page), `implementation-dependent:` (CLHS leaves it open), `SBCL:` (its limit, lock, crash
  or hang) or `harness:` (the driver's setup). A NEW case either matches SBCL or carries one.
- **What the driver applies first**, all documented rontolisp behavior: `print` is `prin1` plus a
  newline, no line breaks (`*print-right-margin*` infinite), `*read-default-float-format*`
  `double-float`, float traps masked. Each case gets standard streams of its own over `dup`ed
  descriptors (a standard stream survives `close` in rontolisp) and `*terminal-io*` writes to
  the captured output. Only a condition that reaches the debugger ends a top-level form
  (`*invoke-debugger-hook*`): a `handler-case` around each form would also catch a plain `signal`.
- Pretty-printing code as rontolisp does (a flat `cons` dispatch entry) changed no case; not kept.
- Measured 2026-12-04 (SBCL 2.2.9, 1,423 cases): 945 match; 478 carry `sbcl:` -- extension 186,
  deviation 103, implementation-dependent 167, SBCL 16, harness 6. Two expectations were wrong
  and are fixed: `map-into` stopped at a result's fill pointer, and loop's `it` replaced every
  `it` inside a conditional's clauses ([sequence-op-runtimes.md](sequence-op-runtimes.md),
  [loop-iteration-heads.md](loop-iteration-heads.md)).
- 49 case names repeat in the corpus, so the SBCL leg keys a case by its position.

## A case that ends the corpus, a case that leaks into the next

The corpus is one program, so a case that ends it -- a `quit`, an uncaught error, an upstream
`restore-image` -- fails every case after it on every leg (half the corpus, once), and only a
native run showed it. **`JvmDeadMethodEliminationCorpusTest` asserts the JVM run printed the
spec's line count**: it already compiles and runs the whole corpus in `./mvnw test`, so the
check costs nothing. It sees the ending, not a wrong line: cases still pin output only in
`CiSpecE2eTest`.

A case that leaves global state another case reads (`*modules*`, a package, a feature) is not
caught that way: the interpreter leg runs `cases:` in one process and the compiled legs see the
whole program (seen: a `provide` reaching a later `(print *modules*)`; an order that exposed a
real two-argument `intern` bug, [symbol-runtime-api.md](symbol-runtime-api.md)). Running each
case alone (one process per case) is rejected as too dear. The rules instead: a case undoes
what it adds to a shared registry, and reads a registry by the entry it cares about
(`(member "SWANK-INDENTATION" *modules* ...)`), never whole. To find which case broke a later
one, drop leading cases off the concatenated program until the later one passes: the last
dropped is the culprit.

## One served program of the HTTP server corpus

`FetchSpecE2eTest#javaHttpServer` runs every program of `java-http-server-spec.yaml` on six
legs; `-Drontolisp.fetch-spec.only=<name>` runs one, names with a comma between them several
(`peers`: 12 s against the whole factory's minutes). No other factory of the class reads it.
`-Drontolisp.fetch-spec.legs=<leg>` (a comma between several) runs the legs named and lists
no other: a Spring Boot program's nine legs, each compiling Spring Boot at once, do not fit
ten minutes on a shared machine. `spring-boot-webmvc` a group a run (2026-12-22, load
15-100, the JVM's command line compiling but for `native`, the binary's): `jdk,jdk-aot` 24
tests in 304 s, `interpreter` 12 in 438 s, `jvm` 12 in 684 s, `component,component-closed`
24 in 719 s, `reactor,closed` 24 in 465 s, `native` 12 in 406 s -- 108, no failure, none
skipped.
A request's path may name the test's origin (`@ORIGIN@`): what a program that relays is
asked to ask (`spring-boot-rest-client`).
**`buildClock`** (seconds since the epoch) is the `SOURCE_DATE_EPOCH` of a `startupImage`
program's closed legs' compiles: a module that still holds what its start-up read of the
clock answers with a time of then, one that made it again where it started with a time of
now (`started-at`; [startup-image.md](startup-image.md), "The run"). A `startupImage` leg whose
compile says its start-up was left to the module fails.
A program's directories are named by the program: four mains of the corpus are
`com/example/Application.java`, and with one directory a file name an example's other files
were compiled with the next one's (`spring-boot-webmvc` after `mvcfn-spring`, 2026-12-15).

**A program's `profiles` run only where `-Drontolisp.fetch-spec.profiles` names them**
(2026-12-08): `hello-mvcfn-spring` and `mvcfn-spring`, the two on Spring Framework, whose
every leg compiles it from its sources jars in a JVM of its own (2-3 GB each, legs at once).
Kept out of CI by its cost ([webmvc-fn-lite.md](webmvc-fn-lite.md), "Spring Framework
itself, compiled"), so a full local run is where it runs: pass
`-Drontolisp.fetch-spec.profiles=spring` to the periodic one, and after a change to what
the Java front end makes of a library.

**A main in `aotMains` gets Spring's AOT engine first** (2026-12-12): the test javacs the
program, runs the plugin's `SpringAot.java` driver on it, adds the generated sources and
resources to every compiled leg's source path, and serves a `jdk-aot` leg beside the JDK's
(`-Dspring.aot.enabled=true`, the generated classes first on the class path). An engine
failure is one failing test of its own. An example whose pom runs `spring-boot-maven-plugin`'s
`process-aot` gets Spring Boot's `SpringApplicationAotProcessor` instead, with the arguments
that goal gives it (`ExampleProject.springBoot`): `spring-boot-webmvc`, 85 tests (12
requests x seven legs, native skipped without a binary) in 559 s, legs at once on 64 cores
(2026-12-15); with `-Drontolisp.binary`, every leg compiled by the binary and its native
executable served too, 96 in 584 s. Its JVM leg's compile was the longest, some 8 min. A leg
of any program with a `profile` has 1,200 s to compile and 600 to listen, the others 300 and
120 (`Served.compileLimit`): under a load of 100-160 legs of all three that had 300 ran out
of it (2026-12-31).
`ExampleProject` reads a pom as Maven does -- its parent's `pluginManagement` (the compiler
plugin's `parameters`), each dependency's exclusions down the tree -- and refuses
`coordinates()` for a library declared with exclusions, which `--java-source-dep` cannot
carry; the harness resolves `libraries()` itself.

A request that got no response says why in its failure: the client's exception
(`ConnectException`, which a JDK's client gives no message: nothing took the connection where
it was asked) and the last ten lines of the server's standard error.

## A hosts file like CI's

CI's runners answer `::1` first for `localhost`; a stock Ubuntu install maps it to 127.0.0.1
alone. So a server bound by that name passed here and listened on `[::1]` on CI (`files` of
`java-http-server-spec.yaml` on the three native legs, 2026-12-05: reproduced exactly under a
hosts file mapping `localhost` to both; [java-frontend.md](java-frontend.md),
"com.sun.net.httpserver"). A program or a test runs under another hosts file as yourself,
without root (the inner namespace gives the own uid back, so `user.home` and `~/.m2` are the
usual ones):

```bash
unshare --user --map-root-user --mount sh -c "mount --bind HOSTS /etc/hosts &&
  exec unshare --user --map-user=$(id -u) --map-group=$(id -g) ./mvnw test -Dtest=..."
```

`FetchSpecE2eTest` whole under such a file: 1,504 tests, 168 s (2026-12-06).
