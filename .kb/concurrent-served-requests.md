# Shared state under concurrently served requests (interpreter + JVM)

Any process-wide mutable state a handler can reach must be thread-safe: `rontolisp:http-handler` /
`serve` runs ONE VIRTUAL THREAD PER REQUEST on the interpreter, the JVM and the Servlet transport
(`.kb/fetch-http.md`). WASM backends are single-threaded and exempt. Only a BURST exposes these
bugs, and each looks like someone else's fault.

- Servlet (`-o app.war`, `.kb/http-server.md`): the container reuses ONE platform thread, so
  `RontoHttpServlet` must `startAsync` onto a fresh virtual thread.
- The handler and restart stacks are each thread's own, so a request leaving its `handler-bind` keeps what
  another pushed (`.kb/threads.md`, "What a thread keeps of its own"; `aRequestsHandlersAreItsOwn` in
  `HttpHandlerTest` and `HttpHandlerJvmTest`; before, on the JVM, that request answered a 500).
- Fixed: special variables (`.kb/dynamic-special-variables.md`); stream-table handle allocation
  (`.kb/read-load-streams.md`); the JVM backend's lazy inits (`_javaInit`, `_objcInit`, `_ffiInit`,
  simd/gpu/geom inits) are emitted `ACC_SYNCHRONIZED` by `JvmLispCompiler` (found when they still
  `defineClass`d: the second of two racing first calls answered `LinkageError: attempted duplicate
  class definition`).
- Clojure `clojure.java.io` (`.kb/clojure-frontend.md`, "`clojure.java.io`"): a literal
  resource's contents are kept by statements at the program's start, not where the call runs;
  the stream and mark registries are read and written under one mutex; the jar reader's cache
  under its own.
- Clojure runtime tables (`clojure.lisp`, 2026-10-10), each made eagerly, never on first use (two
  first requests each made one and lost the other's entries; on the JVM a reader saw a table
  published before its order list, `GETHASH: #<java LinkedHashMap> is not of type HASH-TABLE`):
  metadata (`%clojure-meta-guard`), interned vars (`%clojure-var-guard`), namespaces
  (`%clojure-ns-guard`), and the structural-key classes, representatives and typed kinds
  (`%clojure-key-guard`). The key guard never holds the program's code: a type's own hash or
  equality and a lazy seq run outside it, and a class is made only when its bucket is still
  the one compared against (`%clojure-key-class`), else the newer classes are compared and
  the store retried -- a lock held there could deadlock on a lazy seq waiting for a thread that
  stores a key.
- Clojure `alter-var-root` / `alter-meta!` / `reset-meta!` (2026-10-11): each holds the
  reference's `%clojure-monitor` (the `locking` mutex, reentrant) around the read, the
  function and the store, like the oracle's methods synchronized on the reference; a `#'`
  site decides and stores a var's first metadata under `%clojure-var-guard`, so no
  `alter-meta!` lands between. Without the monitors 48 requests x 20 alterations kept ~75 of
  960 (`ClojureVarRootConcurrentRequestsTest`, interpreter and JVM).
- Clojure atoms (`clojure.lisp` "Atoms across request threads", 2026-10-11): `swap!` is the
  oracle's retry loop `%clojure-atom-swap` (the function outside any lock, re-run when the
  compare fails), `compare-and-set!` `%clojure-atom-cas` and `reset!` `%clojure-atom-reset`
  compare and store under `%clojure-atom-guard`, which holds only an `eql` and a store (no
  program code, so no deadlock); `deref` reads unguarded. Chosen over a core vector CAS: the
  JVM's general vector starts packed in a `long[]` and widens in place (`.kb/core-representation.md`),
  so a slot CAS there is not one `VarHandle` call. All four backends call the same helpers (wasm's
  guard is a no-op), so a function swapping its own atom retries everywhere. Before: 48
  requests x 20 updates counted 250-770 of 960. Volatiles stay plain (the oracle's are).
  A program that can give a reference a validator or a watch calls the aware
  `%clojure-ref-swap`/`-cas`/`-reset` instead (2026-10-12, `.kb/clojure-frontend.md` "State"):
  the same compare and store, the validator ahead of it and the watches after it, both outside
  the guard; `ClojureAtomConcurrentRequestsTest`'s second round pins that path.
- Clojure refs and agents (`clojure.lisp` "Refs and agents across request threads",
  2026-10-11; `.kb/clojure-frontend.md` "State"): a transaction's body runs holding no lock,
  its writes staged; only the commit takes `%clojure-stm-guard`, retrying the body when another
  transaction wrote a ref it read; an agent's queue is appended under
  `%clojure-atom-guard`, and the sender finding the agent idle hands it to the shared pool (on
  wasm runs it itself), actions outside every lock. A validator lives in its cell (the old `C%STM-VALIDATORS` alist, pushed
  unguarded, lost entries and grew forever). Before: 48 requests x 20 rounds counted
  94-129 of 960 alters, 135 of 960 sends, a two-ref transfer drifted by 2-32, and 3-31
  per-request refs lost their validator. A transaction body waiting for another thread's
  transaction does not deadlock (2026-11-25, interpreter and JVM, like `clj` 1.12.6: a body
  blocked on a promise another thread's transaction delivers).
- JVM `gensym` (2026-10-11): the counter is bumped by `ACC_SYNCHRONIZED` `_gensymNext()`
  (`JvmGensymCompiler`), shaken with the last `gensym`. Before: 8 threads x 20000 `gensym`s
  answered ~100k distinct names of 160k. The interpreter's is an `AtomicLong`; WASM is exempt.
- Protocol and interface rows are written only as the program starts: a type's at its
  definition, a `reify`'s once per SITE, hoisted ahead of its top-level datum, the evaluation's
  methods carried in the value (`.kb/clojure-frontend.md`, "`reify`"). Before, every
  evaluation stored rows under a `gensym` tag into the same tables every dispatch reads
  (`The function NIL is undefined` under a burst). Reads stay lock-free. Not covered: an `extend`/`extend-type`
  or `defmethod` executed while requests run (every one in the corpus is top-level).
- Lazy loads (interpreter): `LispEvaluator.libraryLoadLock` guards EVERY load and every read of a
  guarding flag -- `resolveFunction`'s slow path plus the `ensure*Loaded` gates and
  `applyJsonHelper`. Fast path stays lock-free. Inside the lock the flag is set BEFORE evaluating
  (stops a library re-entering its own gate). A new lazy load MUST be
  take-lock / check-flag / set-flag / evaluate.
- The interpreter's `PackageResolver` is a monitor (2026-10-30, `.kb/swank.md`): a resolution
  walk and a printer's `printsBare` keep transient state in fields, so an `eval`, `intern` or
  symbol print on one thread could change another thread's walk mid-way (found by reading, not
  by a failure). The user macro table is a `ConcurrentHashMap` and the macro-time warning sink
  a `ThreadLocal`.
- `Environment.NameMap` promotes a scope outgrowing its 8-entry linear arrays to a
  `ConcurrentHashMap` (the global environment always is one); `LispEvaluator.specialVars` likewise.

- Java subset handlers (`.kb/java-frontend.md`, "com.sun.net.httpserver", 2026-11-19): a
  request thread is no thread the Java run time started, so `%java-http-request` binds
  `%java-carrier` per request (else every request IS the thread the program started on),
  `bind` turns the run time's own tables guarded (`%java-shared`), a served program holds
  monitors with no `Thread` in it, and a server with no executor runs its handlers under
  one mutex. **A table of `java.lisp` is read and written under `%java-guard` once
  `%java-shared` is set, or belongs to wasm alone**: a string-hash table that was neither
  (2026-12-21 to 26) made every request touching its `Headers` an empty 500, or hung it, in
  9 of 143 programs given 60 bursts of 16 requests (`.kb/java-frontend.md`, "A string's hash
  is kept by the string object"). An empty 500 with nothing on the standard error is a
  throwable `HttpServing.Task.work` answered: ask JFR's `jdk.JavaExceptionThrow` for it.
- **What the library's Java source keeps in a static for every thread is read and written
  under a monitor, its class's own**: what a first call makes, a chain, two fields that
  belong together (`java/util/UUID.java`, `java/time/format/ZoneNames.java`). It costs wasm
  nothing where the class is one of `JavaLowering.KEPT_APART`: what holds such a monitor
  reaches no wait, so threads that take turns enter none. What a call is told for itself is
  the thread's own instead (`Logger.calledFrom`: `%java-logger-tell`, a slot of the carrier).
  Measured without (2026-12-26, JVM and interpreter, four threads at once; a JDK none):
  47,298 to 60,910 of 80,000 `nextLong()`s of one `Random` and 67,053 to 77,162 of 80,000
  `UUID.randomUUID()`s distinct; 5,716 to 7,173 of 20,000 log records with another thread's
  source and 9,552 to 11,846 with none; one of eight first `System.setProperty`s kept, every
  run; `CoderResult`s of 92 to 137 of 200 lengths made more than once; 1 to 4 of 12,000
  `zzz zzzz` texts naming another zone in 18 of 25 runs.
- **A `Random` locks as a JDK's** (probes: `nextGaussian()` and `setSeed()` wait for the
  generator's monitor, `nextInt()` does not; four threads' `nextGaussian()`s are one thread's
  sequence): the first two are `synchronized`, a draw steps the state under a mutex in a slot
  each generator has on the hosts alone (`JavaLowering.DRAWING`; a field would cost wasm 10 B).
  JVM, before -> with it: a draw 12 -> 29 to 33 ns; four threads, 2,000,000 draws each of its
  own generator, 0.18 to 0.28 -> 0.29 to 0.42 s; at one generator 270 to 460 ns a draw.
  Rejected: one mutex for all generators (3.9 to 4.3 s), the class's monitor (490 to 1,050 ns
  a contended draw). A Java session's generators have the slot from the first, as a later
  buffer may name `Thread`. On one stack the generator's monitor is entered only in a program that
  can wait holding it: one with a class of its own under `Random`, or a `synchronized` block
  on a value typed so (`JavaLowering.generatorsHeld`; one typed `Object` is not seen).
- Needs none: `ModuleFinder.ofSystem()` (a JDK makes one a call), `Configuration.given` (one
  reference, read once a use), `%java-array-records` only for the rule above (two records of
  one array type are equal, and `%java-array-type` makes the class object of a name once).
  `Throwable.traces` is left: two traces of one exception at once take each other's marks,
  and the text of an exception is the program's code, which no lock may be held around.

## Tests
- `LispEvaluatorTest#concurrentFirstCallsOfALazyLoadedLibraryAllResolve` (5 rounds x 16 threads,
  FRESH evaluator per round -- round 1 alone never reproduces it).
- `HttpHandlerTest#concurrentRequestsGetTheirOwnSocketHandle` + `HttpHandlerJvmTest`; `WarE2eTest`.
- `ClojureIoConcurrentRequestsTest` (48 first requests at once, interpreter 3 rounds, JVM 2,
  fresh program each; every request opens 24 writers: before the guard 17-23 of 24 kept their text).
- `ClojureRuntimeTablesConcurrentRequestsTest` (48 first requests at once, 3 rounds per leg,
  fresh program each; each request checks 40 values for metadata, a reify's protocol and
  interface methods, vector and deftype map keys, `#'x` and `the-ns` identity). Before
  (2026-10-10) every round failed on both legs: 500s from the races above, a lost namespace
  identity; with only the guards, the reify rows still failed.
- `ClojureAtomConcurrentRequestsTest` (48 requests at once, 2 rounds per leg; each request
  updates four atoms 20 times: `swap!` called and as a value, a `compare-and-set!` retry loop
  called and as a value). The single-threaded retry is clojure-spec
  `swap-retries-when-its-function-changed-the-atom`.
- `ClojureRefAgentConcurrentRequestsTest` (48 requests at once, 2 rounds per leg; each
  request runs 20 rounds of an `alter`, an `alter` as a value, a two-ref transfer, a `send`,
  a `send-off` as a value, and a fresh validated ref that must refuse).
- java-spec `threads-are-started-joined-and-hold-monitors` (`hashedApart`: 4 threads x 2000
  strings hashed into maps of their own; `sharedByTheLibrary`: numbers drawn, properties set,
  results made and records logged by 4 threads at once; every leg),
  `threads-wait-for-one-another-again-and-again` and `threads-wait-are-notified-and-interrupted`
  (a generator's monitor held over a wait, by a subclass's draws and by the program), and
  `JavaClassPathCliTest#aJavaProgramReportsReflectionOnUnkeptClassesOnceEach` (4 threads x 500
  names reported).
- `JvmThreadTest#gensymsMadeByRacingThreadsAreAllDistinct` (8 threads x 20000 `gensym`s, all
  names distinct); `JvmDeadMethodEliminationTest#theGensymCounterHelperLivesOnlyWithAGensym`.
- Not in the suite: bursts of 12 concurrent POSTs against `examples/db/postgres-web.lisp`.
