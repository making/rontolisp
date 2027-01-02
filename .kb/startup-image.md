# A Java program's start-up run where it is compiled (`eval/StartupImage`, 2026-12-10)

**Invariant: a lowered Java program with a `%java-thread-main` entry (or the
`%java-thread-ending` one of a program registering something for its end), compiled to a `--no-wasi`
core module at `--optimize=closed` (`Features.ONE_THREAD`), has its top-level forms, static
initialization and `main` run in the interpreter at the end of `CompileFrontend.expand` (after the
pruner, before the exit splice), and the module starts from the heap they left: the definitions,
every global the program defines set from `startup-image.lisp`'s decoder, what the start-up wrote
written again in order, and the code that runs after the start-up folded over that heap ("The
fold"). A start-up that asks its host anything, leaves a value the image cannot make again, or
runs or folds past its budget is not run there: the program compiles as it came
(`StartupImage.Outcome.declined`, printed under `-Drontolisp.startup-image.debug=true`). One that
ran is kept only where its module is the smaller one ("The image": the size rule).**
**A component of a WASI world at `closed` has one too ("A component" below).**
`-Drontolisp.startup-image=false`, or `CompileFrontend.Options.startupImage(false)` (the tests'
`CompileFrontendAccess.closedReactorFile`, which reads the forms the image is given), leaves
every start-up to its module; `=true` keeps the one run there whatever its module's size.
The option is three-valued (2026-12-13): `null` is the rule and the system properties, `true`
and `false` are one compile's whatever the properties say (`WasmSourceCompiler.startupImage`,
the Maven plugin's `startupImage`, an execution's: a pom has no system property per
execution, and both are read once per JVM). Pinned in `StartupImageTest`: the size rule's
program, asked for its image, keeps the larger module.
User-facing: `doc/*/compiling/wasm.md`, "The Start-Up Run Where the Program Is Compiled".

## The run

- **Phases of Boot's compile-time start-up** (2026-12-21, `spring-boot-webmvc` component with
  `-Drontolisp.startup-image=true`, `SOURCE_DATE_EPOCH=1767225600`, main-thread CPU / wall, JFR
  1 ms samples of 256,164): `Run.evaluate` 24.2 / 25.6 s -- the entry form 15.7 / 16.5 s;
  definitions evaluated 6.2 / 6.5 s (61,050 forms); top-level forms 0.93 / 0.95 s (14,013);
  prescan 0.51 / 0.52 s; globals 0.41 / 0.42 s; `foreignLibrary` 0.17 s. `Image` constructor
  2.7 / 2.9 s. `rewrite` 78.6 s wall: fold 71.0 s wall (68,781 samples, 26.9% of the compile),
  then on the main thread 9.8 s CPU -- reach 0.34, cutStrings 1.12, order 1.03, writeBytes 0.92,
  emit 0.46, finish 3.45. JFR top: `StartupFold.widened` 6,848 self, `union` 2,225,
  `indexTexts` 1,970; in `Run.evaluate`'s 5,651 samples: expressions 3,213
  (`PackageResolver.operatorMember` 101, `resolveOperatorForm` 81, `splitQualified` 64;
  `SpecialVarCollector` 177; `JavaDeclarations$Walk.mentionsJava` 96), defstruct 1,312 (802 in
  `computeDescendantStructTags` and set probes), defun 1,098 (`LispAsync.checkAll` 159).
  Boot's start-up wall on the merged tree (`68163ce8e`, single runs, base2
  `a0a0eef2d`): 30,082 -> 20,781 ms (-30.9%); fold 64,656 -> 67,653 ms (the joins the same);
  module 5,154,190 / 2,496,566 -> 5,154,353 / 2,496,636 raw / gzip -9; compile 294.1 -> 263.1 s
  wall, 647.1 -> 605.2 s CPU. Before the descendant index the string's hash alone took
  26,952 -> 23,232 ms (pre-merge), the index 23,232 -> 22,161. The remaining tops noted, not
  changed.

- The interpreter evaluates the module's own forms (`evalTopLevel`, no `BuiltinMacroLowering`:
  it copies forms and the interpreter lowers built-ins itself), with the module's answers where
  the two differ: `mutex-acquire`/`mutex-release` are nothing (both wasm backends compile them
  so; the interpreter's own refuse a release on another Java thread); `%host-getenv`,
  `%host-environ` and `%host-argv` answer nothing (a `--no-wasi` module's `environ_sizes_get`
  and `args_sizes_get` stubs report none); `%host-getcwd` and `%read-link` answer nil and
  `%file-stat` the fixnum 1, "nothing is there", whatever the compiling machine has (the
  module's bodies: `WasmEmitHelper.buildNilBody`, `WasmIoRuntimeBuilder.buildNothingThereBody`)
  -- Spring Boot's start-up asks 74 times whether a file is there (its configuration's
  locations) and 17 times for the working directory (2026-12-13). The host's zone is no
  question of a `--no-wasi` module (java-frontend.md, "The default zone of a module with no
  WASI"). Opening a file still ends the run. Output goes to two recorders (`Environment.recordProcessError` for handle 2).
- **What a program registered for its end runs as in its module**: the entry form of a program
  with a shutdown hook is `%java-thread-ending`, whose end the run time calls unless the program
  serves (java.lisp, one thread), so a server's hooks run neither here nor in its module and
  another program's run here, their output replayed. Spring Boot registers one in every
  application. Test: `StartupImageTest`, the clock's test.
- **The built-ins are an allowlist, fail-closed (`StartupBuiltins.SAME`)**: of the interpreter's
  721 built-in functions the run may call 327 (and the `%CHECK-KEYWORDS-` checks); every other is
  replaced before the run by one that ends it. A built-in is on the list when it reads its
  arguments and the heap and nothing of its host (clock, entropy, file, socket, environment,
  thread), answers on the interpreter what a `--no-wasi` module answers, and leaves only heap or
  text on a standard stream. **A built-in added to the interpreter is barred from a start-up
  until someone lists it** -- the safe default: a denylist had let a new host reader through
  unseen. **Barred unseen it is a size regression nothing else reports**: `(map 'string ..)`
  expanding into an unlisted `%reversed-chars-to-string` had every Spring start-up run by its
  module, hello-mvcfn-spring's Worker 652,670 -> 1,506,426 B (2026-12-24); the program's forms do
  not name it, the run expands a macro where it meets one. A name a printing form was rewritten
  from does it too: once the interpreter decided in the function how a value prints,
  `write-to-string` (`Integer.toHexString`) was called itself, 623,420 -> 1,431,849 B
  (2026-12-25). So `StartupImageTest` fails at an internal one (`%..`), or one `java.lisp` names,
  in neither `SAME` nor its `startup-barred-builtins.txt`.
  The run ends too at a function an import directive names (`Run.hosted`, the names
  `ReadBeforeStore.hostFunctions` reads: `hello-config`'s `Config$Wit.get%raw`) and at an
  undefined function. Ended, a run is a `Barrier` (an `Error`) and a sticky `Run.barrier`, so a
  program's `handler-case` or `catch (Throwable)` cannot swallow it and go on to an image.
- **The printer's fast path is listed** (2026-12-14, SnakeYAML's start-up writing a number in a
  radix): `%print-package-raw-p` (the module reads the heap's package,
  `LispMacroExpander.expandPrintPackageRawP`) and `%pc-raw` (the interpreter's runs the
  readable half's `%print-readable-raw`; the module's is that defun where the program prints
  readably, else `%prin1-to-string`, the same text with `*print-readably*` nil). Test:
  `StartupImageTest`, the clock's test.
- **Octets on a standard stream are listed** (2026-12-31): `write-byte`,
  `%write-sequence-packed` and the `quantized-matrix-p` its bounds check asks. `System.out`'s
  byte writes became these when they stopped going through a string, and logback writes its
  lines so: every Spring Boot start-up ended there, seen only as `FetchSpecE2eTest#javaHttpServer`'s
  "compiled without its start-up image". The run records them as it records text; octets that
  are no UTF-8 decline the image. No other stream of octets is a start-up's, since opening one
  ends the run. Test: `StartupImageTest`, the heap's test.
- **A constant variable of a number has the module's value in the run** (`StartupBuiltins.constant`,
  2026-12-31): `most-positive-fixnum` and the limits are the backend's (`ClConstants.value`), and
  naming one ended the run as naming any global of the interpreter does. `inflate.lisp` did, so every
  program with the HTTP client lost its image. Test: `StartupImageTest`, the heap's test.
- **`type-of` is not a start-up's to call**: `%class-designator` is the interpreter's own
  dispatch. The Java library reached it from `Object.toString()` of a
  class with none (`%java-structure-name`), which ended the run of every start-up printing such
  an object (`@EnableWebMvc`'s); the name is read off the instance's tag now (`%obj-tag`,
  listed), on every backend (java-frontend.md, "The decisions").
- **The names scan (`Run.foreign`)**: the interpreter evaluates some operators itself, calling
  no built-in function (`java:new`/`call`/`static`/`field`, `with-arena`, ..:
  `StartupBuiltins.NATIVE`), and has globals of its own a program may read without a call
  (`*default-pathname-defaults*`, `*random-state*`, ..). A program naming one of the first, or a
  global the interpreter bound before the run that is not in `StartupBuiltins.VARIABLES`, is
  declined before it runs. **Trap**: the prelude keeps a function a program names in any
  position, so a variable of a Lisp library named as one keeps it and the globals it reads:
  `uri.lisp`'s local `directory` kept the pathname functions and `*default-pathname-defaults*`
  in every program resolving a `java.net.URI`, which declined each such start-up (and cost
  http-client 181 B). `JavaLoweringTest#theLoweringTable` reads the bound names of `java.lisp`
  and of the libraries it calls (`uri`, `regex`, `unicode-normalization`, `localtime`).
- **The clock is the build's, and a second run checks it (2026-12-21)**: `%nano-time` and
  `%unix-nano-time` answer one reading for the whole run (the `--no-wasi` clock is the epoch
  nanoseconds its host set and does not move inside `_initialize`), `%nano-time` 1 on a
  component: the time `SOURCE_DATE_EPOCH` names (reproducible-builds convention, whole
  seconds; any other value fails the build: `StartupImage.buildClockMillis`, pinned in
  `StartupImageTest`), else the compiling machine's. The Maven plugin passes
  `project.build.outputTimestamp` through `WasmSourceCompiler.sourceDateEpoch` /
  `Options.sourceDateEpoch` (`OutputTimestampTest`). Levels (`StartupImage.Level`):
  `-Drontolisp.startup-image`, `Options.startupImage`, `WasmSourceCompiler.startupImage`, the
  plugin's `startupImage`; `true`/`false` parse as `all`/`off`. **AUTO** (default): stop at
  `%host-getenv`, `%host-environ`, `%host-argv`, `%host-getcwd`, `%file-stat`, `%read-link`
  on a component; a `--no-wasi` module's are answered as at CONFIG at every level (its
  `environ_sizes_get`/`args_sizes_get` are stubs of its own: no host gives it any).
  **CONFIG**, **ALL**: answer them as a host
  granting nothing (env/argv nil, cwd nil, file-stat 1, read-link nil; component `OPEN`
  `:if-does-not-exist nil` -> nil). ALL keeps a clock-dependent image with a warning and is
  not sized; `sized(level) = FOLD && (AUTO || CONFIG)`. **The check**: only a start-up that
  read the clock runs again (`Run.clockRead`); `Run.atAnotherClock` uses `otherClockNanos`,
  differing in year, month, day, weekday, hour, minute, second, millisecond (UTC), the year
  `max(year + 2, 2039)` (more than a year apart: `year + 1` with December -> January left the
  last millisecond of a year 1 ms apart; past 2^31 seconds, so an `int` of seconds wraps), its
  ms, us and ns digits the first's + 567, 345, 123 (each mod 1000, 2026-12-22: with +1 ms and
  no sub-ms digits, `ofEpochMilli`'s nanos and `Instant.now()`'s were both 1,000,000, and
  `ms % 2 * 1e6` was too; **trap**: +789 ms made a component's `ofEpochMilli` nanos also
  `ofSecond(OTHER_MONO_NANOS, ms)` -- the monotonic reading's ms digits are 789 and its first
  reading 1 gives 0 like a whole-second epoch one -- so both clocks matched and the value was
  declined; the component case of the test pins it), and
  monotonic 1 -> `OTHER_MONO_NANOS` (3.217e18, past 2^31 s, above any epoch difference in
  every unit) on a component. Heaps equal (the recorded output is not heap) -> image
  kept. **Re-stamps** (`Restamp`, 2026-12-22): a differing integer at an instance slot, a
  cons's car (a boxed `long`) or a global whose two values differ by exactly the readings'
  difference in ns, ms or s (`CLOCK_UNITS`), or, both of 32 bits, by it modulo 2^32 (a Java
  `int`, written back through `%mask-signed-field 32`), is the reading plus `offset`; one that
  is in each run exactly `ofSecond(R, p)` -- the nanoseconds of the reading's second at
  precision p of `SECOND_PRECISIONS` (ns, us, ms: `Instant.now()`, a truncated instant,
  `ofEpochMilli`), offset 0 only (an offset carries into the seconds: `Ahead` in the test) --
  is an `Instant`'s nanos (its seconds the s re-stamp). Exactly one clock and form (a
  `--no-wasi` module's two clocks are one cell: epoch only), else declined. The image writes
  each again after decoding (`restamped`: per clock one reading -- a clock of one form is
  `(let ((r (floor (clock) unit))) ...)`, the bytes before the forms; of several, the raw
  reading bound and an inner `let` per form, so an `Instant`'s seconds and nanos are of one
  time --, `%obj-set` / `rplaca` on `%startup-objects`, `setq` of a global
  defined nil), and the fold reads such a slot, car or global as `OTHER` / unknown
  (`StartupFold.restamped`, `frozenGlobal`). Any other difference -> up to 3 named
  `global -> Class.field` (simple class names, repeated steps counted, 240 characters),
  decline with warning on AUTO/CONFIG, kept with warning on ALL with no re-stamp.
  `-Drontolisp.startup-image.debug=true` walks on past 3 and says every difference and every
  re-stamp (the warning keeps 3). `ClockCheck` walks program globals with the runtime's
  `RONTOLISP::%JAVA-*`
  tables last, pairs objects by identity (aliasing counts), compares cons lists, arrays,
  instance slots, hash table entries, closure body and captured bindings, packed/double
  arrays; a class the image declines is skipped. **Invariant: a closure whose scope is the
  global environment is not walked** (a `defun`'s lambda, the last continuation of a
  compiled regex, `%REGEX-FINAL-ACCEPT`): the globals are the walk's own roots, each at
  its place. Walking them named a difference under another global's path
  (`Regex.P -> Pattern.program -> [0] -> NEXT (x2) -> Regex.started`) and turned a
  re-stamp into a difference (declined). Pinned in `StartupImageTest`'s clock test (`Regex`,
  `Shadow`). Not re-stamped (declined): an array element,
  a hash table's key or value, a captured binding, a double, an `Instant` a constant away
  from the reading, a formatted date, the replayed output (log lines keep the build's time).
  What integer operations made of a reading, and a calendar of one: the next entry.
  **Trap**: a packed vector's differing element was compared as the vector again, which the
  pairing answered "seen": a `char[]` of the time passed the check (fixed 2026-12-22,
  `Digits` in `StartupImageTest`). **Trap**: names and paths never call
  `print()` on a structure: a cons of Boot's heap threw `OutOfMemoryError: Required length
  exceeds implementation limit` through `LispInstance.render` (2026-12-21). The module reads
  its clock as it starts where it re-stamps, so a `--no-wasi` build prints the load-path
  warning (`NoWasiLoadPathRefusals`: set the time before `_initialize`, which the Worker glue
  does). **Measured**
  (2026-12-21): Spring Framework's start-up keeps
  `StaticWebApplicationContext.startupDate` / `GenericWebApplicationContext.startupDate`;
  `hello-mvcfn` lite and `hello-servlet` read none. Second start-up run: ~the first's cost
  (Boot first run 20.8 s; second 16.6-18.1 s, 25.6-31.7 s on a loaded machine). Boot's whole
  list: "Spring Boot's clock values" below.
- **The second run runs beside the first** (`SecondRun`, 2026-12-22): on a thread of its own
  from the first run's start, before one is known to be wanted, joined where the first has
  ended having read its clock. **Invariant: the outcome and the program are those of one run
  after the other.** What makes it so:
  - The thread's stack is the compile thread's (`Options.startupStackBytes`, from
    `WasmSourceCompiler.stackBytes` and the CLI's `--stack`): on a smaller one a deep
    start-up ends in `StackOverflowError`, a second run "stopped". 0 (the tests' and the
    playground's: no thread there) is the second run after the first on the calling thread,
    and so is a thread that cannot be made.
  - It runs under forks of the compile thread's source positions (`SourceProvenance.fork`: a
    copy of the table, 254 ms on Boot), warning count and name counters, and the calling
    thread counts the names it numbered where it joins (`NameCounter.Fork.countHere`): what
    is expanded after the runs is numbered as after two runs in a row.
  - A first run declined, or ended having read no clock, leaves the second to end by itself:
    a daemon, told to stop at its next top-level form or clock read (`Run.abandoned`), its
    budget otherwise, and none of its names counted. **The cost of starting it unasked**: a
    start-up that reads no clock is run twice, the second for nothing on another thread
    (`hello-servlet`'s closed Worker: 1.9 s of 175 CPU s, 0.1 s of wall for the positions'
    copy). Started where the first run first read its clock it ended 4 s behind the first on
    Boot, the calling thread waiting.
  - **The fold's program is resolved on a thread of its own from where the first run has
    ended** (`PreparedAhead`: `StartupFold.Prepared` reads the program alone, no source
    position and no name count of the calling thread), beside the clock check and the
    image's indexing, and waited for where the fold starts; no thread, or a resolution that
    fails, leaves it to the fold as before. 3.3 to 3.8 s of the calling thread on Boot.
  - **Trap**: the two evaluators run the same form objects, each writing its call-site
    notes on the same symbols (`LispSymbol.evaluatorNote`, valid for its evaluator alone:
    [interpreter-expansion-memo.md](interpreter-expansion-memo.md)): right, and slower
    for both than a run alone.
  Measured (2026-12-22, `spring-boot-webmvc`'s component by the CLI, the jar without it
  started beside, load 30 to 44): the two runs 34.2 + 34.4 s one after the other, 30.3 s
  with the second (26.4 s) beside the first; the compile 342 -> 313 s wall, 1,123 -> 1,117
  CPU s, 5.3 -> 5.1 GB RSS, the module the same bytes (the Worker's too).
  Pinned by `StartupImageTest` (the clock's test: `beside` prints the program of `stamped`;
  `Entropy`'s first run is declined with its second in flight).
- **A value made of a reading by integer operations is computed again, and a calendar of a
  reading made again (2026-12-22, `ClockDerivation`, `StartupImage.Remake`)**. Each run's clock
  answers a NEW `LispInteger` per read, known as the reading; the run wraps the built-ins of
  `StartupBuiltins.DERIVING` (`+ - * 1+ 1- abs ash floor logand logior lognot logxor max min mod
  rem truncate %mask-signed-field`), and one given such an object answers a new object with the
  expression. **The key is the object's identity, never its number**: a value keeps its making
  through a variable, an argument, a field, and loses it through anything else (a text, a
  table, a float, a packed vector). A divisor, a shift's count and a field's width are
  constants, so the expression signals at no reading; `max`/`min`/`abs` are operations because
  they answer an operand itself. `COMPARING` (the comparisons, `eq`..`equalp`, and every other
  numeric built-in but the type tests) marks the objects it is given as compared and answers
  none of them. Limits: 256 operations an expression (as a tree: that is how it is written),
  100,000 objects a run; past either the value is a plain integer.
  - **A differing integer at a place the fit does not take** is a re-stamp with a
    `derivation` where both runs made it by the same expression of one clock, nothing compared
    it or an operand of it, and the expression (evaluated over `BigInteger`) is each run's
    value at its reading. The module writes the expression of its raw reading
    (`Form(false, 1)`'s group, so the one reading of the other re-stamps). So a reading in
    minutes, a hash seed (`((int) ms + (int) (ms >>> 32)) | 1`) are the instance's.
  - **A known making vetoes the fit** (`ClockCheck.fits`). **Trap that found it**:
    `Instant.now().plusMillis(500)` was declined only because its `nanos` fit no form; with
    `nanos` derived, its `seconds` fit `s + 0` or `s + 1` wherever both runs carry or neither
    does -- 13.4% of a machine clock's millisecond digits (the second reading's are the
    first's + 567) --, an image one second off for half its starts. Where either run knows
    the making of a value that fits, the two must be one expression that gives the fit's
    value at 15 other readings (`FIT_STEPS`: beside each unit's step, past 2^32 ms and s);
    else it is no fit, and, compared as an `Instant`'s seconds are, no derivation: declined.
    A value neither run knows the making of fits as before.
  - **A calendar** (`%struct-java.util.GregorianCalendar` exactly; a subclass is not asked):
    one whose `time` is a re-stamp and that the runs leave apart otherwise is kept apart from
    the differences (`compareCalendar`, walked whole whatever the count). Then, in the SECOND
    run's interpreter -- no image's heap --, each is given the first run's `time` by
    `java.util.Calendar.setTimeInMillis(long)` and the two heaps are compared again: they must
    hold apart exactly what they did, without the calendars and their `time` (`remade`). So the
    rule is tested by running it, in the direction the module does not take. The module then
    calls `(setTimeInMillis object (%obj-ref object cell))` after its re-stamps, and **the fold
    walks that call as a root** (`StartupFold.startsWith`: the quoted heap object, the cell's
    read `OTHER` as a re-stamp's), so what it writes is no more what the start-up left and
    what it calls is kept (a Java function the fold does not reach is dropped). A calendar
    the program set a field of, or left with fields of another zone, is not its instant's:
    declined by name.
  - Not made again: an array element, a table's value (as the re-stamps), a `java.time` value
    of a reading other than an `Instant` (none in the measured programs), a value a comparison
    took (`if (seed == 0) seed = 1`: what the time decided is no expression of it).
    **The mark is a function's, not a proof**: a test the interpreter runs without a built-in
    function (`typep`, a table's own key comparison) marks nothing, and what a test the two
    readings pass alike decided is unseen, as everywhere in this check.
  - Cost: every call of a wrapped built-in after the first read (a second dispatch, a probe
    of a table of numbers an integer argument). A start-up of 1,500,000 turns of integer
    mixing after one read 2.6 -> 2.9-3.0 s a run (+10-14%), its module the same bytes; Boot's
    runs, pairs side by side, 20.6 / 25.2 / 25.4 -> 22.1 / 26.8 / 28.4 s (+7-12%: some 4 s of
    a compile of 290); `rest-controller`'s and `hello-mvcfn`'s within noise (2.4-4.4 s).
    By the native binary's samples (2026-12-23, the Boot Worker's first run, 30.4 s): 5.0 s
    around the built-ins the wrappers call (2.2 the comparing ones', 2.85 the deriving
    ones'). The wrappers take 98.5 M calls and look at 193 M integers, 33 M of which have a
    number a derived integer has (1: 16.3 M, 0: 8.0 M, 3: 3.9 M; 2,379 of the run's 5,391
    derived integers are zeros, of 52 numbers) and so are asked by their identity, whose
    hash a new object is given there. A compiled call's arguments are read off the array
    they were evaluated into (`ArgList`), not through the list: the wrappers' share of
    the run 25.8% -> 21.8% of its samples, its thread's CPU 35.3 -> 34.8, 36.8 -> 35.7 and
    34.5 -> 33.5 s in three pairs, the same bytes. Not taken: a derived integer told by
    its class (`LispInteger` is a record of the sealed `LispVal`, matched as one by the
    Scheme and the Clojure front ends). Nor a table by number scanned by identity
    (2026-12-23, counted in the two runs of one compile): of 205 M and 216 M integers
    looked at, 47.0 M and 39.5 M have a derived number and 9,493 and 9,553 are found; the
    asks are mostly 1 (17.9 M, 19.0 M), 0 (7.6 M, 8.8 M) and 3; 0 is the number of 93 and
    2,379 derived integers, 1 of 35 in the one run and at most 36 in the other: a scan
    below some dozen would leave 0's and 1's asks to the identity map.
  - Tests: `StartupImageTest`, the clock's test (`seeded`, `calendar`; `Compared`, `Midnight`,
    `Ahead` declined; `Minutes` divides as a double); `FetchSpecE2eTest#javaHttpServer`
    `started-at` on the `closed` and `component-closed` legs, compiled at a clock of 2026-01-01
    (`buildClock`: those compiles' `SOURCE_DATE_EPOCH`). **Trap of such a case**: a module's own
    values agree with each other whether all are the build's (`all` keeps a clock-dependent
    image whole) or all the instance's, so what tells them apart is the build's clock being
    far from the run's: a module that holds the build's values (the image kept whole at `all`
    without these rules) answers "started within ten minutes: false" there.
- **Entropy ends the run for good** (every instance would draw one sequence): `random`,
  `make-random-state`, `%random-byte`, `%random-long` (`UUID.randomUUID()` draws it) are not
  listed. **An unseeded `java.util.Random` ends it too** though it reads only the clock
  (`java/util/Random.java` seeds from it): the run wraps the lowered
  `|java.util.Random.<init>()|` once its `defun` is evaluated (`StartupBuiltins.UNSEEDED`). The
  exception is by the receiver's class (`SEEDLESS`): the library's `SecureRandom` and its `Drbg`
  reach that constructor through `super()`, keep nothing of the seed (`setSeed(long)` is
  nothing) and draw every bit from those two, so MAKING one at start-up is frozen and its draws
  in a handler are the host's. A user subclass of `Random` is not excepted: it may keep the
  clock's seed.
  Rejected: seeding `SecureRandom` with `super(0L)` -- it changed outputs that are not closed.
- **Budgets are counts, not times** (2026-12-14), so that a loaded machine builds the module a
  quiet one does: the run 60,000,000 function calls and loop steps
  (`rontolisp.startup-image.run.budget-steps`, `LispEvaluator.limitSteps`: a run asks no host,
  so it cannot block), the fold 200,000,000 joins (`.fold.budget-joins`: `join` and `widened`
  are most of its time); past either the program compiles as it came (an image without its
  fold is the larger module). The run about a minute on a JVM here, the fold a minute and a
  half: `@EnableWebMvc`'s run 3,868,757 steps in 6.6 s (some 3 s of it the definitions),
  `rest-controller`'s 1,001,408 in 4.1 s; their folds 76,951,778 joins in 21.6 s (625,613
  walks; the G1 binary 22.1 s) and 58,604,811 in 16.8 s. A start-up that never ends is declined
  after 13 s of compile where the clock took 68. Pinned in `StartupImageTest` (the endless
  start-up). Of the fold's the fine walk takes 10,000,000 first ("The fine walk first").
  **The closest of the examples** (2026-12-23, after the fine walk's 10.0 M): Spring Boot's
  component 168.7 M joins, `spring-boot-rest-client`'s Worker 167.9 M, Spring Boot's Worker
  163.9 M -- some 21 M left. With the members of a library's classes lines of a text
  ([java-frontend.md](java-frontend.md), "A library's class a member of which reflection
  runs is a line too") and no table of them answered ("The fold": a table of a class's
  members) the Worker's was 239.6 M and `spring-boot-rest-client`'s 224.0 M: past it.
- Java's identity hashes are program state: the image holds no table of them, and the module
  gives each again ("The numbers of Java objects", below). A weak or soft reference (the
  library's `Reference`: no collector of any target clears one) and a `ThreadLocal`'s values
  are too. A Lisp `eq` table is made
  again by insertion, so its wasm `_ihash` slots are assigned anew; `maphash` walks insertion
  order on all four backends.
- The interpreter's own globals: one the run changed that the program does not define declines,
  except one its lazily loaded library defined and left nil (`%pos-defaults`, the printer's).

## The image

- **The forms**: the definitions stay; the top-level forms the image stands for are left out,
  and only assignments and lets over them may be such -- another kind before the entry, or one
  holding a definition, declines. The forms after the entry must be definitions: a splice
  that goes behind the program for its import ordinals (`HostFetchLibrary`) defines its
  variables ahead of it (`spliced`), where a top-level form that fetches as the module loads
  needs them too.
- **A Worker that fetches has its image on either body boundary** (2026-12-24,
  `spring-boot-rest-client`'s, `startupImage` `all`, raw / gzip -9; its first request, a `GET`
  relayed, under node 24, medians of processes started in pairs): envelope 3,631,028 / 1,997,680,
  339 ms; `streaming` 3,631,896 / 1,999,313, 324 ms (25 pairs, +6 ms the median pair, 14
  slower). What the image is to the streaming one, on the tree before: 4,167,471 / 2,035,250 ->
  3,767,984 / 2,012,263 and 2,007 -> 305 ms (11 pairs). So the example's is on `streaming`: the
  envelope hands a request's body over as text, and `PUT /relay` sends on octets.
- **Program globals**: the names top-level `defvar`/`defparameter` forms define before the
  entry. An immediate value becomes the definition's value, so the backends may fold it; an
  object is `(setq g (%startup-value))`, a top-level form of its own (one function setting 2,995
  globals held 2,763 locals, and V8 took most of `_initialize`'s 88 ms compiling it).
- **Encoding**: a bare `(unsigned-byte 8)` literal, numbers seven bits a byte, low first; a
  value's two low bits say an object (by its distance from the object named before, zigzag), an
  integer (zigzag), an atom (a quoted vector: symbols, characters, doubles, bignums) or nil / t /
  a standard stream. Objects in order: the literal strings, the strings a run made (each after
  the strings it is made of), kinds and sizes, closures last each after those it captures, then
  contents, the hash tables' entries last (`equal` keys complete first).
- **Strings**: one the program's literal is (`LispString.sourceLiteral`, a symbol's name too) is
  that literal (`eq` to every literal of the text, as in the module without the image). One the
  start-up made is a run-time string, of kinds 11-13: a copy of the string of its text that
  comes before it (`%substring` of the whole), two such strings joined (`%string-concat`), or
  characters of **the one text the image holds of its own** (`%substring`; a literal, ASCII
  only -- a wasm string of one byte a character is indexed without a walk; a text with another
  character is a literal of its own). `cutStrings` picks, per text, the cut that leaves the most to strings the heap
  holds anyway or to a head several texts begin with (`cutOf`: heads and tails up to 96
  characters, a cut costing 6); the own text is the remaining parts, longest first, a part
  another holds found by `indexOf`. **Why**: before, a text no literal spelt was a new literal,
  and the class tags and names the start-up computes from one compact text
  (`%java-class-names`, then the tags as keys of a table) were in the module again whole
  -- 5,511 texts, 286,811 characters on Spring's hello world, which made `rest-controller` LARGER
  with the image (+86 KB). Now 4 new texts, the own text 35,296 characters for 8,345 strings.
  **Every string the decoder makes is immutable** (2026-12-22): a Java `char[]` is a packed
  vector, so the heap's strings are Java `String`s or the runtime's, which nothing writes, and
  java.lisp hands its program immutable strings only. **Trap**: a copy and a part were
  `copy-seq` and `subseq` until then, which answer a mutable character vector on wasm
  ([string-write-runtime.md](string-write-runtime.md)): every `String` the start-up computed --
  Boot's 26,390, of 94,335 characters -- was one, some 100 B a character where a string is 8,
  walked by each comparison, hash and concatenation, and a join of two converted both
  (`_charvec_to_str`). Numbers: "The decoder's own bodies".
- **A literal string no kept form spells is a piece** (2026-12-16, kind 14, `PIECE`): built
  from its own literal it cost some ten bytes of `_str_build(off, len)` in a top-level chunk
  and the literal's quotes in the string table; now, one byte a character and its text spelt
  by no kept definition, closure function or start-up output (`spelledTexts`), it is the next
  characters of `%startup-text` -- the texts of such strings one after the other -- by its
  length (`%substring`: immutable, as the literal was). A spelt one stays in the literals'
  vector, which reads the text that code's literal holds. `spring-boot-webmvc`'s Worker:
  10,731 of 12,308 literal strings, 564,014 characters; 7,956,018 / 2,712,596 -> 7,809,362 /
  2,644,806 B.
- **What a class object kept of a question is not in the image** (2026-12-21,
  `forgetCaches`): before the fold, the `publicMethods` and `declaredMethods` slots of every
  `java.lang.Class` structure the globals reach are emptied, so the module lists a class's
  methods again where it first asks, and the fold reads that heap. Kept, they were 11,740 B of
  the `spring-boot-webmvc` Worker (5,041,549 -> 5,053,289); emptied, 5,039,833 / 2,456,620.
  Pinned by `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` (`Heap.LISTED`).
- **The classes of Java arrays** (2027-01-02). An array keeps its class
  ([java-frontend.md](java-frontend.md), "The class of an array"), which is no element of it: where kept
  code names `%array-java-class`, one more value after the globals is a vector of the image's arrays
  that have one, each before its class, and `%startup-classes` gives them (a `CLASSED` clause of the
  decoder). The fold answers what the start-up gave an array of the heap, or what reached code gives
  any; a class a question gives an array of the heap is taken back. The list of the arrays of `short` is
  the fold's trap: every array widened is asked of it, and joined there one that was handed out hands out
  them all (`hello-mvcfn-spring`: 12,567 functions reached for 3,706, 939,824 B), so a walk of
  `%java-array-of-short` is given no array (`StartupFold.ARRAY_OF_SHORT`). Against the table of records
  (raw / gzip -9): `hello-mvcfn-spring` 407,593 / 280,891 -> 405,708 / 278,853, `rest-controller`
  1,118,431 / 691,314 -> 1,113,280 / 685,836, `spring-boot-webmvc` 2,462,944 / 1,562,915 -> 2,420,398 / 1,520,463.
- **The numbers of Java objects** (2027-01-02). `%java-identities`, the `eq` table of the start-up's
  interpreter, is none of the image's: the numbers are one sequence, so the order they were given in
  tells them. Where kept code reads that table, one more value is a vector of the numbered objects the
  image has, in that order, an integer standing for so many it has not (an object nothing but its number
  kept), and `%startup-numbers` asks `%java-identity-number` of each (a `NUMBERED` clause of the
  decoder). That function is the program's own, not the fold's, which read the table that is there and
  trapped what makes one. Against the table in the image, and with a string's identity hash its hash
  code (raw / gzip -9): `hello-mvcfn-spring` 405,708 / 278,853 -> 404,811 / 278,084, `rest-controller`
  1,113,280 / 685,836 -> 1,109,792 / 682,959, `spring-boot-webmvc` 2,420,398 / 1,520,463 ->
  2,414,937 / 1,514,567. Pinned by `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage`.
- **The monitors** (2026-12-26). No thread stands in a region where the start-up ended, so the
  list of what is held (`%java-holds`) is nil. That list for a table of records (2027-01-02, raw /
  gzip -9): `hello-mvcfn-spring`'s Worker 407,592 / 280,913 -> 407,593 / 280,891, which enters
  none, `rest-controller`'s 1,119,589 / 691,705 -> 1,118,431 / 691,314, `spring-boot-webmvc`'s
  2,464,779 / 1,563,060 -> 2,462,944 / 1,562,915. `JavaMonitors.unwaiting` asks again, by
  the names its body spells, what each region reaches: what runs a thread above another
  (`%java-thread-run-above`) and, where a region around it does not answer every one, a question
  of who holds a monitor. **A region reaching neither passes its monitor** (`%java-monitor-pass`,
  [java-frontend.md](java-frontend.md), "The monitors a wasm module enters"); **where nothing
  left runs a thread above another it is its body**. What `%java-refused` calls counts as none:
  it ends the program, and its text comes by a stream's dispatch to `FUNCALL`, that is to every
  value. Measured (raw / gzip -9): `hello-mvcfn` on Spring 477,773 / 322,146 -> 468,886 /
  317,649 B, all its 408 regions out, the bytes of a build entering none from the lowering on
  (468,869 / 317,776). In
  Boot's a request may wait (`DefaultSingletonBeanRegistry.getSingleton` -> `Condition.await`;
  reflection -> `Thread.await`): the lowering enters 449 of 767 regions and passes 298 (160 a
  `StringBuffer`'s, which a lock typed `Object` held across a wait may be: Spring's
  `AbstractFlashMapManager`, `SessionScope`), and of the 718 the image leaves 306 pass,
  2,819,659 / 1,789,248 -> 2,813,581 / 1,787,319 B, the build's time the same. 411 of the 412
  others reach a wait by called names alone, no `FUNCALL` counted. Pinned by the same test
  (`Looked.waits`, `Looked.passes`).
- **The table `String.intern()` answers from holds what something else holds** (2026-12-16,
  `keepPooled`): a program comparing two strings by reference interns every constant where
  it starts ([java-frontend.md](java-frontend.md), "`==` of two strings is `eq`"), so
  `%java-interned` held the constants of each function the fold drops and of code only the
  start-up ran. An entry whose string no kept global, closure or object of the heap holds is
  left out, as native-image leaves out a literal only an initialization at build time used.
  Measured (2026-12-16, JDK 25.0.5.1 and native-image 25.0.5.1, the o40 artefacts'
  `PoolNi`): a computed string of such a literal's text interns to itself in the image and
  to the literal on a JDK; a literal the image's heap holds or code run after start uses,
  and one no code runs, answer alike on both. Sound against the fold: its `gethash` of this
  table answers nil too, in the fine walk as well (`StartupFold.finely`'s argument), so no test
  it decided rests on an entry. `spring-boot-webmvc`'s Worker: 2,477 of those pieces (115,989 characters) out, 7,809,362 / 2,644,806 -> 7,682,129
  / 2,619,357. Pinned by `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage`
  (`"rare"`, the constant of a function the fold drops).
- **A value names a string from the string named before, and the objects named most by
  their places** (2026-12-16, `writeBytes`, `%startup-far`). The strings are made ahead of
  every other object (`order`), so with one cursor a string named between two objects was
  two jumps back and forth, three bytes each past 2,047 objects: of
  `spring-boot-webmvc`'s 209,353 references (421,969 B), 105,311 name a string. A
  TAG_CONSTANT number past the five constants is one of up to 16 hot objects (their
  indices head the bytes), past those a string by a cursor of its own. The bytes are
  written once without, counting the references, then for 0, 4, 8, 12 and 16 hot objects,
  the smallest kept (16 there: the own text of the slices alone was named 6,630 times).
  With it, an instance's cells are written up to the last that is not nil (`%obj-new` left
  the rest nil: 25,792 nils), and a simple vector ending in two nils or more is kind 15, its
  elements up to the last that is not nil by their count (a map's table of empty buckets:
  25,996 nils in 1,628 vectors). Measured first by re-encoding the decoded image (a script,
  not kept): the cursor alone -26,458 B, the hot objects alone -53,556, both
  -79,919; reordering the objects breadth first with the strings among them -8,399 and
  worse with the cursor, not taken. `spring-boot-webmvc`'s image 908,797 -> 778,798 B; with
  the structures below its Worker 7,691,044 / 2,623,752 -> 7,551,159 / 2,538,009, its
  twelve README requests answering as before.
  **Trap: what reads them is code of every module that has them** (there: the far part
  461 B -- `%startup-far` 198, the hot indices read 228 --, kind 15's clauses 450, the value
  reader inlined into each loop): written always, three small Workers grew (hello-blobstore
  +780 B, hello-servlet +475, hello-session +11). So each is the writer's choice against
  what its part of the decoder costs (`FAR_DECODER`, `SHORT_VECTOR_DECODER`, 480 B): kind
  15 where the vectors' nils past their counts are more, the far codes where their bytes
  are smaller by more. A `(case far ..)` of the decoder is no case where the module runs:
  `held` puts the forms of the clause chosen in its place, or none (a top-level
  `defvar` and `defun` among them), so a module without the far codes holds the decoder's
  forms it held before. The other Workers of an image, raw / gzip -9: `rest-controller`
  3,045,749 / 1,092,816 -> 3,001,883 / 1,068,066, `hello-mvcfn-spring` 2,527,943 / 914,777
  -> 2,492,016 / 896,065, the five of the servlet container (hello-servlet, hello-session,
  hello-mvcfn and uploads one-source, hello-blobstore) 4 to 1,068 B smaller by the trimmed
  instances and the structures left out, neither part of the decoder paying there. Deployed
  (2026-12-16, `mvn package` of each pom, wrangler 4.173.1): `rest-controller` 2,937.41 KiB
  / gzip 1,060.16, `hello-mvcfn-spring` 2,439.48 / 886.74, `/` 200 and `/nope` 404 from
  the public addresses.
- **A structure of the Java program no kept form names is left out**
  (`withoutUnnamedStructures`, 2026-12-16): no form spells its tag, name, constructor,
  predicate or an accessor, and no kept structure includes it, so no instance of it can be
  made or tested (the makers spell the tags of those the heap holds; a wasm `%obj-new`
  takes a quoted tag only). A wasm module lays out every structure its program defines,
  named or not (instance-syntax.md, "Bake-ALL"): some 125 B of data each, its tag's and
  slots' names among them. `spring-boot-webmvc` 85 of 6,057 (Spring's ASM writer, the
  objenesis instantiators of other platforms): -10,799 / -5,573 B.
- **Nor one no run can make that kept code only tests, or makes where no run goes**
  (`StartupImage.Image.Unmade`, 2026-12-16): of the structures `StartupFold.unmadeStructures`
  answers -- no instance of one, or of one including it, in the heap or made by reached code
  --, the tags leave the tag lists of `%obj-which` and `%obj-is`, a call of the predicate is
  nil, a call of a maker (in a function kept whole that no run calls) the trap. A test of a
  tag no instance can carry is false; then no form names the structure and the rule above
  leaves it out. One kept code names otherwise -- an accessor, a quoted name -- keeps its
  tags, so whatever makes one is still told by them; what a kept one includes is kept too (a
  fixpoint). `spring-boot-webmvc` 270 structures (5,972 -> 5,702 of the Java program's):
  7,496,358 / 2,521,796 -> 7,454,537 / 2,506,995 (code -8,639, data -33,097: the layout
  records), the answers the same; `rest-controller` -13,949 / -4,832, `hello-mvcfn-spring`
  -13,322 / -2,860, the five of the servlet container 512 to 3,165 B smaller (gzip 169 to
  1,442). Deployed with the calls no run makes (2026-12-16, `mvn package` of each pom after
  thread groups' constructors refused, wrangler 4.173.1): `rest-controller` 2,982,780 /
  1,062,254 B, 2,918.73 KiB / gzip 1,052.00; `hello-mvcfn-spring` 2,477,733 / 892,668 B,
  2,425.50 / 882.72; `/` 200 and `/nope` 404 from the public addresses.
- **A read or a write of a field of one is its object, then `NullPointerException`**
  (`Unmade.accessors`, 2026-12-16): 77 more in `spring-boot-webmvc` were named by an accessor
  of reached code applied to what is never their instance (`X.hashCode()` through `%hash`
  for any receiver, a static method given null). `(X.f o)` is `(progn o (%java-npe))`,
  `(setf (X.f o) v)` `(progn o v (%java-npe))`: what a read through null throws (the
  accessor's `%struct-miss`, a `type-error` of datum nil, is that exception:
  java-frontend.md, "Exceptions"). **It rests on the lowering applying an accessor to an
  object of its class or to null alone**, which a program polluting a generic type's heap
  breaks: another class's object an unchecked cast let through reports `RuntimeException:
  slot: ..` there, NPE here. An accessor kept as a function, or in a place no plain `setf`
  writes (`incf`, `push`, `check-type`, ..), keeps the structure; so does a program defining
  no `%java-npe`. `spring-boot-webmvc` 7,190,622 / 2,450,202 -> 7,178,073 / 2,444,239 (code
  -4,747, data -7,718), `rest-controller` -8,714 / -3,426, `hello-mvcfn-spring` -5,553 /
  -1,012, the five of the servlet container 120 to 2,161 B smaller (gzip 98 to 745), the
  answers the same. Pinned: `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage`
  (`peek`). Deployed so (2026-12-16, `mvn package` of each pom, wrangler 4.173.1):
  `rest-controller` 2,889.54 KiB / gzip 1,044.89, `hello-mvcfn-spring` 2,406.35 / 878.54; `/`
  200 and `/nope` 404 from the public addresses.
- **Kinds**: cons, simple vector, vector with a fill pointer, literal / copied / joined / part
  string, string with a fill pointer or adjustable, instance of a `defstruct` (`%startup-new`
  makes the K-th tag's with `(%obj-new 'tag)`, an `if` over halves ending in
  `%startup-new-<n>` leaves of 32 tags: a lambda per tag cost `_dispatch_0` 10 KB), hash table,
  packed `(unsigned-byte 8/16/32)` vector, double-float vector, bit / single / double typed
  vector (a Java `float[]` is `LispSingleFloatArray` here: Spring MVC's `rest-controller` holds
  one), closure, named function. Declined: displaced or multi-dimensional arrays, CLOS
  instances, streams but the three standard ones, uninterned symbols, anything else.
- **A module holds the decoder of its own image**: every `case` of `startup-image.lisp` names
  its numbers (no `otherwise`), `told` records the numbers an image holds, and the clauses of
  the others are left out with what only they would have the module carry (an `equalp` table's
  hashing, a float vector's printing).
- **Closures**: a closure's lambda form is found through the interpreter's site of the form as
  it RESOLVED it (`evalTopLevel`'s consumer; `PackageResolver.resolve` copies), walked beside
  the program's form. A form a definition holds becomes `rontolisp::%startup-closure-N` of the
  variables it captures, called where the form was; one only the dropped top-level forms held
  moves into the makers. Declined: a captured variable assigned in its top-level form, an exit to
  a block or tag outside the form, a call of a local function outside it, two closures of one
  closed dropped form.
- **A closure tying a loop to itself captures a cell** (2026-12-16): `regex.lisp`'s
  `%regex-emit-loop` binds `inner` to `(list nil)` and writes its car, where it assigned the
  captured variable, so a static `Pattern` of SnakeYAML's `Resolver` builds an image (the cell
  is a heap cons filled before the closures are made; `StartupImageTest`'s heap holds
  `(?:[a-z]|ab)+c`). Chosen over the image boxing a captured, assigned variable, which would
  rewrite every access to it (kept code, closures and the fold) for knots regex-like code
  alone has. Measured 2026-12-16 (`RegexBench`, general loops, 30,000 rounds, 7 alternating
  runs, user+sys medians, load 6.6-8.6): wasmtime 1.14 -> 1.18 s (+3.5%), interpreter 31.99
  -> 32.77 s (+2.4%), JVM class 2.40 -> 2.36 s (noise); `RegexCases` the JDK's 136 lines on
  all four backends; the regex-only module 192,853 -> 192,969 B. The example with
  `application.yaml`: declined before (7,917,336 / 2,585,757 B, `_initialize` 1,506-1,735 ms
  and first request 1,563-1,802 ms under node 24), image after (7,942,560 / 2,711,611 B,
  232-246 and 454-495 ms; the image left to the module 7,917,517 / 2,585,815 B). Modules
  grow by the cell reads: `spring-boot-webmvc` +18 / +290 B, `rest-controller` +27 / +235,
  `yavi` +117 / +16, `spring-di` +117 / -56, `mvcfn` identical.
- **Trap**: `LispHashTable`'s test codes are EQUAL 0, EQUALP 1, EQL 2, EQ 3 -- the decoder's are
  eq 0, eql 1, equal 2, equalp 3; read as the same, `%classes-by-tag` came back an `eq` table and
  every `getClass()` of a request refused.
- **The size rule: of the two modules, the smaller as it is stored (`WasmSourceCompiler.smaller`,
  2026-12-11)**: the heap is bytes of the module too, so where a start-up ran the front end
  hands on both programs (`CompileFrontend.Result.startupLeft`: the program as it came, through
  the same exit splice) and the backend compiles both; the module of the start-up run here is
  kept where it is the smaller **stored** (`keepsStarted`), the other everywhere else, each
  with its own warnings (`CompileWarnings.hold`). It leaves to the module a heap larger than the
  code that made it (a table a loop fills), a program too small for the decoder, and
  `@EnableWebMvc`'s start-up (5,110,988 run here against 5,092,059).
  `-Drontolisp.startup-image=true`, or `.fold=false`, keeps the module of the start-up run here
  and compiles once (`StartupImage.SIZED`); `.debug=true` prints both sizes and each deflated
  (`Deflater` level 9, within 0.5% of `gzip -9` on these modules).
  - **Why stored, and not compressed or both** (decided 2026-12-11): the size asked for is the
    module's raw bytes, gzip recorded beside it, and the smaller stored is the one rule that
    never leaves a program a larger module than another rule would. The two measures disagree
    where an image is nearly the code it replaces -- zlib -9 makes 0.49-0.51 of an image's bytes
    (order-0 entropy 5.9 bits) and a third of code: `rest-controller` is 4,222,981 / 1,387,351
    run here against 4,317,647 / 1,381,343 (-2.2% raw, +0.43% gzip), kept; under "smaller in
    both" it was left and its Worker's execution asks for it (`startupImage`). Bound: an image just
    under the code it replaces costs up to 0.17 of that code compressed (`@EnableWebMvc`'s on
    2026-12-10, before the code shrank: -2.8% raw, +2.4% gzip). For a module at its host's
    compressed limit: `=false`.
  - **The first request is not weighed**: the compiler has no measure of it where it compiles,
    and no measurement gives bytes for milliseconds. On the three Spring Workers the image
    shortened it by a fifth to a half whatever the sizes said (`rest-controller` 243-282 ms
    for 310-366; `@EnableWebMvc`'s 297-331 for 584-653 at +0.4% raw), so the smaller stored
    has also been the sooner to answer; where it is not the smaller, asking for it is `=true`.
  - **Why not a weight of the forms** (the rule until then: 10 a cons, 5 a character, 8 an
    octet, fitted on the three Spring Workers): it does not see what the backend drops after
    the fold. `examples/java/mvcfn` on the lite library was declined by 0.19% of its weight
    where its module is 463,776 / 160,088 against 484,349 / 167,908, and `rest-controller`
    passed by 0.29%, then was declined by 0.24% (18,982,700 as it came, 19,027,773 from the
    heap) once its accessors, stores and static initializations were made smaller
    (`defstruct.md`, "An instance's construction and stores"; `java-frontend.md`, "Exceptions",
    the steps as one function): what shrinks the code the fold would have removed moved the
    answer.
  - Cost: the two compiles run at once (`ForkedCompile`: the program as it came on a thread
    of its own, of the compile's `--stack`), so a start-up's compile takes about one backend
    run's time and the memory of two. Measured 2026-12-11 (64 cores, load 5-11; a jar's and a
    binary's of each, four compiles at once), one after the other -> at once:
    `rest-controller` 150 -> 122 s on a JVM (RSS 3.4 -> 4.9 GB), by the native binary 177 ->
    164 s (1.1 -> 1.4 GB); `@EnableWebMvc`'s 196 -> 160 s (4.2 -> 4.7 GB), by the binary
    248 -> 205 s (1.3 -> 1.75 GB) -- against the served corpus's 300 s a compile. CI's
    examples job (two compiles at a time on 16 GB) compiles no program closed. On a JVM a
    compile is the Java front end 40-45 s, expansion and the pruner 10-17, the start-up run
    4-7, the fold 19-36, then the two backend runs (33-41 s each, and the outliner's 4-9:
    [optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A run of
    instructions, once").
    **The binary's compile is its serial collector's for a quarter to a third**, and the two
    threads share it: at once gains the binary 7-17% where it gains a JVM 18-19%
    (`-XX:+PrintGCSummary`, `@EnableWebMvc`: 1,044 young and 45 full collections, 69 of
    212 s; the main thread allocates 42 GB on `rest-controller`, a young collection every
    ~45 MB): `-Xms2g` makes it 39 and 9, 16 s, the compile 162 s at 3.3 GB; `-Xms4g` 15 and 8
    at 5.7 GB; `-Xmn1g` leaves `rest-controller`'s at 599 and 32, 38 s. Its fold, 56 s there
    against 36 on a JVM, passed a 60 s clock at load 18-20 (259 s: the program as it came,
    compiled once after a minute of fold thrown away), why the budgets are counts ("The run").
    So G1 collects it on Linux and a compile's heap is one of its own:
    [native-binary-heap.md](native-binary-heap.md).
    Measured 2026-12-11, five compiles at once, load 9-14, before -> after a floor under the
    binary's heap and the speed-ups of `WasmInliner`, `DeadTypeBranchPruner`,
    `JavaClasses.reachedMember`, the prelude's walks and `StartupFold.widened`:
    `@EnableWebMvc` 161 -> 145 s on a JVM (5.2 GB), by the binary 215 -> 170 s, the fold 34 ->
    28 s and 51 -> 38 s; `rest-controller` 126 -> 119 s (4.5 GB), by the binary 149 -> 122 s,
    the fold 18 -> 17 and 29 -> 24.
    Not taken for the binary: `-O3` (141 against 151 s side by side, 278 MB; measured again
    2026-12-22 on the Spring Boot example, `NATIVE_IMAGE_OPTIONS=-O3`, six compiles
    together at load 60 to 68: the component 309 and 303 s against 316 and 311, the Worker
    324 against 334, the same CPU and the same bytes, the binary 354,748,824 B against
    232,327,576 -- 3% of a compile for half as much again to download);
    `--pgo-instrument` builds only with the FFM upcalls withheld, and CI builds the
    binaries with a profile: 15% sooner and 45 MB smaller
    ([spring-native-lessons.md](spring-native-lessons.md), "A binary built with a
    profile").
    **`@EnableWebMvc` keeps the start-up run here** (2026-12-14: 3,993,074 B, 1,495,182
    deflated, against 4,023,164 and 1,466,573 as it came), as `rest-controller` does
    (3,208,071 against 3,285,308): the backend of the program as it came is the one spent for
    nothing, beside the other -- not run (`-Drontolisp.startup-image=true`) the JVM's compile
    is 150 s against 148 at load 18-27, 545 CPU seconds against 661.
    **The Java front end is seven lowerings of the whole program** on `@EnableWebMvc` (2-9 s
    each on a JVM, 40 s): a lowering runs again while one declares a class or finds one made
    (1,191, 1,843, 2,715, 306, 131, 15 and 0 such changes); the last three find 146 in 15 s.
    Measured 2026-12-11, five at once, before -> after the classes under each class as one
    table per table version (an interface's test read the whole table), a method's signature
    and the lowering's `cl` and run-time names made once, the multiple-value spill's printer
    variables read off one walk (each was a walk of the program), the `--no-wasi` load-path
    scan's scopes read over the globals (each copied them) and one resolution for the uiop and
    prelude splices: `@EnableWebMvc` 141 -> 149 s, 154 -> 139 s and 148 -> 138 s on a JVM (load
    13, 15-19 and 16-22; two at once 148 -> 140 and 146 -> 139), by the binary 166 -> 151-153
    s, 182 -> 158-167 s and 165 -> 153-162 s (user time 195 -> 177 s); `rest-controller` 131 ->
    121 s, by the binary 136 -> 115-127 s (load 16-18); a JVM's RSS 5.0-5.3 -> 4.7-5.1 GB, the
    binary's 2.0-2.9 GB either side. A JVM's main thread then (JFR, `@EnableWebMvc`, 146 s):
    the front end 32 s (the class objects' tables, made again at every round of every lowering,
    11 of it), expansion and the pruner 14, the start-up run and fold 38 (`StartupFold.widened`
    past its first test 7.5), the backend 43, the other thread's the same; of the 43 GB the
    main thread allocates, `WasmInliner.merge` decodes the caller again for each callee moved
    into it (2 GB). Not taken: the expander's whole-program gates answered from one census of
    every name the program spells: the census took 0.9 s a thread, the walks it replaced 0.7.
    Measured 2026-12-12, before -> after `WasmInliner` reading a caller a move rewrote off its
    instruction boundaries and `WasmRefTypeFolder` making a callee's sets without decoding it
    and its call edges once a site (the modules the same bytes): `@EnableWebMvc` by the binary
    157 -> 156 s, 176 -> 165 s and 170-177 -> 168-170 s (five, five and six at once, load
    10-15, 7-17 and 21-35), its collector 25 -> 21 s, its allocation 60.9 -> 56.6 GB; on a JVM
    136-157 s either side; `rest-controller` 101-133 s either side; RSS either side 1.8-2.4 GB by
    the binary, 4.1-4.7 GB on a JVM. The front end counted (JFR
    method timing, a JVM): 7 lowerings, 4.8 s each; the class objects made 24 times, 0.5 s
    each, one of them kept; `lowerReached` 48 times, 17 s.
    **On a JVM the JIT is most of the CPU** (2026-12-14, `@EnableWebMvc` on GraalVM 25's JVM,
    whose top tier is Graal through JVMCI, 18 compiler threads): `-XX:+CITime` 371 s of
    compilation in a 137 s compile of 598 CPU seconds, 109 s of it on-stack replacement (979
    methods); the collector paused 2.0 s of 146. Side by side at load 5-9: 144 s (619 CPU s),
    C2 (`-XX:-UseJVMCICompiler`) 132 s (500), C1 alone 203 s (333). Six at once, three JVMs
    and three G1 binaries, load 11-17: 138-150 s and 127-129 s; `rest-controller` 113 s on a
    JVM, 86 s by the binary. The main thread (JFR, 146 s): the Java lowering to 42 s
    (`lowerReached` 19, the class objects 14), the libraries and the pruner to 70
    (`rootSynthesized` 1.7 and 1.6 s in two rounds, the prelude's surface checks 1.8), the
    start-up run 6.4, the fold 17 (`join` and `widened` most of it; the dispatch's sets and
    maps 1 s, `Readers`' `HashSet` 1.2), the started program's backend 37 and its shake 21
    (the outliner 4.2, the ref-type fold 3.9); the other backend, 60 s, beside it. No lever:
    the class objects made only where nothing changed since the last ones (2 of 24, 0.9 s,
    and their forms differ). A JVM takes no option from the program it runs: choosing C2
    (`-XX:-UseJVMCICompiler`, 500 CPU s against 619) would need a compile run as a JVM of
    its own (`main` starting `java` with the option, as the binary runs itself again for its
    heap), at the price of a second JVM's start and memory, and is no option where the
    compile runs inside another program's JVM (the Maven plugin).
    **Trap**: what the compile path keeps per thread is lost on the second thread unless it
    is forked to it: the source positions (`SourceProvenance.fork`; a failure there is
    placed for the compile boundary by `adoptFailure`), the test of which warnings count
    (`CompileWarnings.fork`), the expander's name counters
    (`LispMacroExpander.forkNameCounters`: a fork numbers on from the forking thread's count,
    so neither module's names depend on how the threads interleave). A static a backend
    writes as it compiles is per thread (`WitExportDirective`'s world read) or written once
    (fdlibm's locals, numbered when parsed). So the module kept is the one its compile alone
    gives: `rest-controller`'s is `-Drontolisp.startup-image=true`'s but for the build's
    clock. **Trap**: a backend diagnostic that prints as it compiles
    (`-Drontolisp.wasm.debug-func-sizes`) prints both modules' lines interleaved; pass
    `-Drontolisp.startup-image=true` or `=false` for one. `--dump-ir` prints the program of
    the start-up run here, whichever module is kept.
- **An image that cannot be written is a decline, said aloud**: a `RuntimeException` or
  `StackOverflowError` of the writer or the fold hands the program on as it came with a
  `warning:` note (`CompileWarnings.note`), where it failed the compile. **Trap that found it**:
  `Math.abs(Long.MIN_VALUE)` is negative -- the inline-integer test let the lowest long in
  (`a negative count -3`, a field of `@EnableWebMvc`'s heap); it is an atom as every integer
  past 2^40 is.

## A component (2026-12-21)

**Invariant: a component's start-up runs where it is compiled at AUTO only while it asks its
host nothing of the environment, the arguments, the files or the zone; at CONFIG and ALL it is
answered as by a host granting nothing (`StartupImage.Level`), and those answers stay whatever
the host of the run grants.** The clock is answered in every level and checked by the second
run. No question of the host is answered silently.

- **AUTO (strict)**: `%host-getenv`, `%host-environ`, `%host-argv`, `%host-getcwd`,
  `%file-stat`, `%read-link` end the run as entropy does; the environment and the arguments
  are an import's too, so `Run.hosted` ends it there. `hello-servlet` is left to its module
  (`PORT`), Spring Boot too.
- **CONFIG and ALL (granting)**: the program's own `%host-getenv`, `%host-environ`,
  `%host-argv` (environment.lisp, over the import) are not evaluated and the run's nil
  answers stand; `OPEN` answers nil where nil is asked for of a file that is not there
  (localtime.lisp's `/etc/localtime`), else ends the run. `%nano-time` is 1 -- wasi's
  monotonic clock counts from a moment of the host's choosing (wasmtime: near 0 as the
  instance starts), so a deadline made of the build's would lie centuries ahead. A sleep ends
  the run (`%wait-set-swap`). A clock-dependent run is declined under CONFIG and kept under
  ALL, with a warning naming the path.
- **What the build says of a start-up left to its module** (one sentence,
  `StartupImage.leftToTheModule`; Maven's `[WARNING]`): at CONFIG and ALL (`Level.asksForIt`)
  whatever left it there -- a decline, flags or an output that have no image
  (`CompileFrontend.startupLeftWhateverItDoes`), the size rule at CONFIG
  (`WasmSourceCompiler.smaller`, after the kept compile's own lines). AUTO, which nobody asked
  for, says the clock's and a defect of the image's alone. Pinned by `StartupImageTest`; a
  `startupImage` leg of the served corpus fails on the line (`FetchSpecE2eTest`).
- **What is fixed for Boot**: no variable (`SERVER_PORT`, `SPRING_APPLICATION_JSON`), no file
  beside the application, UTC, the log's times of the start. The README's twelve requests answer a
  JDK's. Doc: `doc/*/compiling/wasm.md`, the table of the fixed answers.
- The fold's root is the same (`%serve-handle`'s `wasm-export`); an `await` is a built-in the walk
  does not know, so what it answers was handed out.
- **Measured** (raw / gzip -9; first request under wasmtime 51 serve, cached; left to the module ->
  run where compiled): Boot 5,569,096 / 2,524,379, 5.7-5.8 s -> 5,191,294 / 2,494,491, 0.28-0.37 s;
  `rest-controller` 2,482,571 / 1,163,347, 109 ms -> 2,215,139 / 1,079,962, 127 ms;
  `hello-servlet` 271,719 / 117,639, 4.5 ms -> 233,415 / 101,323, 3.0 ms; `hello-mvcfn-spring`
  939,668 / 502,483, 55 ms run where compiled.
- **`rest-controller`'s and `hello-mvcfn`'s components** (its lite build too) are `closed` +
  `startupImage`, as Boot's: their start-up asks only `PORT`, which the address `wasmtime serve`
  is given overrides anyway. `mvn package` 2026-12-21, raw / gzip -9, default ->
  closed -> closed + image: `rest-controller` 11,586,506 / 2,482,004 -> 2,473,672 / 1,163,855 ->
  2,205,954 / 1,080,000 (`-Pwebmvc` 12,969,215 / 2,756,044 -> image 2,508,902 / 1,230,545);
  `hello-mvcfn -Pspring` 9,730,312 / 2,134,281 -> 2,141,982 / 1,018,171 -> 940,230 / 502,879;
  lite 667,056 / 179,610 -> image 272,698 / 120,310. Workers byte-identical. `wasmtime compile`
  (no cache, 64 cores, CPU s / wall s): `rest-controller` 139-144 / 13.3-14.2 -> 13-14 / 0.65-0.76
  -> 11.1-11.5 / 0.51-0.63; `hello-mvcfn-spring` 117-123 / 11.3-13.4 -> 11.5-11.9 / 0.55-0.63 ->
  4.3-4.4 / 0.20-0.27. First request (cache warm, serve's CPU): 0.10-0.14 s and 0.05-0.08 s at
  every level -- these start-ups are cheap, unlike Boot's.
- **Sixteen requests at once** (first request, then two bursts of 16, 3 runs a cell,
  default serve and `--max-instance-concurrent-reuse-count 1` alike): wasmtime 51 starts 11-15
  instances over the 33 requests at every level. `rest-controller`'s default level answers the
  first burst on its one instance (0.4-0.7 CPU s, median 14-27 ms) and starts instances in the
  second (1.3-1.7 s, 121-146 ms); `closed` and the image start them in the first (1.0-1.9 s,
  106-143 ms) and answer the second warm (0.02-0.3 s, 3-5 ms). Two bursts' CPU: default 1.9-2.2 s,
  closed 1.3-1.8, image 1.6-2.0. `hello-mvcfn-spring`: no difference (burst 1 0.55-1.09 s,
  median 54-73 ms). The handlers wait for nothing, so one request at a time costs them nothing.
- **A served program that reaches a socket has an image where its start-up makes none**
  (2026-12-22): `SocketsLibrary` ends the program in `(rontolisp::%sock-flush-all)`, the one
  form after the entry that is no definition; `StartupImage` lets it pass in a component
  (`isEndFlush`) and keeps it in the image. **Trap**: the fold decides `sockets.lisp`'s
  branches by values a request brings -- without `hasEndFlush` marking every non-Java defun
  `opaque`, `%SOCK-FLUSH-ALL-F`'s `(while *sock-dirty* ...)`, `%TCP-SOCKET`'s port arm and
  `%SOCK-REGISTER`'s kinds were cut to the trap (a JDBC request answered "what follows
  RONTOLISP::*SOCK-DIRTY*"; the un-opaque JDBC image was 351,081 / 159,714 and broken).
  **A start-up that makes a socket still has none**: `Run.registering` wraps
  `%sock-register` ("the start-up calls RONTOLISP::%SOCK-REGISTER, which makes a socket"), and
  a start-up that connects or listens ends before it at `%WAIT-SET-SWAP` ("the start-up calls
  %WAIT-SET-SWAP, which waits for its host": `new Socket("127.0.0.1", 1)` or
  `new ServerSocket(0)` in `main`). Measured 2026-12-22 (`wasmtime 51 serve -S cli=y -S
  inherit-network=y`, PostgreSQL 17 container, SOURCE_DATE_EPOCH 1767225600; raw / gzip -9):
  a served `HttpServer` component whose handler connects `Lazy` 229,306 / 97,220 -> 226,623 /
  95,305; `DbServed` (a `PostgresDataSource` made in `main`, `select 42` in the handler)
  373,440 / 169,544 -> 356,959 / 162,198, first request 0.40-0.52 vs 0.41-0.44 s wall, 0.44-0.52
  vs 0.43 CPU s; Spring Boot 4.2 with a `DataSource` bean (`examples/java/spring-boot-webmvc`
  copy with `/db`, `all`) 5,641,489 / 2,567,922 left to the module -> 5,417,411 / 2,601,633
  (raw -224,078, gzip +33,711), first `/` 1.08-1.27 -> 0.32-0.33 s wall (1.08-1.19 -> 0.32-0.33
  CPU s), `/db` 0.51-0.57 -> 0.46-0.51; all answer 42, the JDK's too. Pinned by
  `StartupImageTest` (`Reach`, `Opening`, the synthetic `%sock-register` call; the socket
  run time's defuns hold no trap). Without the flush the modules are the same bytes (hello-java,
  http-server, hello-servlet, hello-mvcfn one-source Workers; the plain `HttpServer` component
  201,840 B either jar; the Spring examples rebuilt by the new plugin and the a15171351 bytes:
  `spring-boot-webmvc` component 5,153,858 / 2,495,843 and Worker 5,011,998 / 2,458,065,
  `hello-mvcfn -Pspring` Worker 926,035 / 503,181, `rest-controller` component 2,206,137 /
  1,080,048 and Worker 2,137,532 / 1,059,007).
- Pinned: `StartupImageTest` (each question of the strict run, the asked answers, the sleep),
  `FetchSpecE2eTest#javaHttpServer`'s `component-closed` leg.

## The levels, measured on the examples (2026-12-21)

Raw / gzip -9 (`gzip -9 -n`); baseline = the tree before the levels, the poms' `true` (= ALL)
with the same `project.build.outputTimestamp` 2026-01-01T00:00:00Z; the Workers and outputs
marked same are byte-identical to the baseline. `all` keeps a clock-dependent image; `auto`
and `off` leave it to the module; `config` keeps a clock-independent image the size rule
prefers.

| example (level) | raw | gzip -9 | note |
| --- | --- | --- | --- |
| `hello-mvcfn` lite component, baseline / config / all | 272,823 | 120,354 | no clock read; auto declines `%ENVIRON:get-environment` |
| `hello-mvcfn` lite component, auto / off | 322,033 | 141,035 | left to the module |
| `hello-mvcfn -Pspring` component, baseline / all | 940,368 | 502,893 | clock-dependent (`StaticWebApplicationContext.startupDate`) |
| `hello-mvcfn -Pspring` Worker, baseline / all | 926,000 | 503,136 | as above; auto declines `%HOST-GETENV` |
| `hello-mvcfn -Pspring` component / Worker, auto / config / off | 2,142,117 / 2,070,977 | 1,018,189 / 994,095 | |
| `rest-controller` component / Worker, baseline / all | 2,206,101 / 2,137,496 | 1,080,009 / 1,058,976 | clock-dependent (`StaticWebApplicationContext.startupDate`) |
| `rest-controller` component / Worker, auto / config / off | 2,473,807 / 2,390,879 | 1,163,833 / 1,137,249 | |
| `spring-boot-webmvc` component / Worker, baseline / all | 5,153,858 / 5,011,998 | 2,495,843 / 2,458,065 | clock-dependent (logback `LoggerContext.birthTime`, `InfoStatus.timestamp`) |
| `spring-boot-webmvc` component / Worker, config / off | 5,531,050 / 5,369,016 | 2,518,621 / 2,476,889 | config declines the clock |
| `spring-boot-webmvc` component / Worker, auto | 5,531,050 / 5,369,016 | 2,518,621 / 2,476,889 | declines `%ENVIRON:get-arguments` / `%HOST-ARGV` |
| `spring-proxies` Worker, baseline (2,673,338 / 1,308,758) / all | 2,673,325 | 1,308,823 | clock-dependent (`GenericWebApplicationContext.startupDate`); the clock check's walk shifts the emission order of 8 same-signature closure stubs: 13 B less than baseline; same sha as the first check version (an intermediate version gave 2,673,321, 4 B apart); baseline 3 runs same sha |
| `spring-proxies` Worker, auto / config / off | 2,895,169 / 2,895,171 | 1,360,787 / 1,360,792 | auto and off differ 2 B across builds (emission order); config = auto's |
| `hello-servlet` Worker (CLI), baseline / config / all | 220,172 | 94,753 | no clock read; build.sh passes `-Drontolisp.startup-image=config` |
| `hello-servlet` Worker (CLI), auto / off | 256,619 | 110,417 | auto declines `%HOST-GETENV` |

**After the re-stamps and `--no-wasi` at `auto` answered (2026-12-22)**, raw / gzip -9; before =
the table above (the poms' `all`), the one-source Workers by their build.sh's command (CLI,
`auto`), the Spring ones by `mvn package` (`-Drontolisp.startup-image.debug=true`, a private
repository); "same" = the same sha-256:

| example (level now) | before | after | note |
| --- | --- | --- | --- |
| `hello-servlet` Worker (auto) | 256,619 / 110,417 (auto) | 220,172 / 94,753 | same bytes as `config` before and now; build.sh no longer passes `config` |
| `hello-mvcfn` lite one-source Worker (auto) | 307,520 / 134,277 | 258,188 / 113,391 | no clock |
| `hello-session` Worker (auto) | 292,060 / 126,266 | 258,230 / 111,047 | |
| `uploads` Worker (auto) | 374,995 / 163,174 | 314,637 / 136,712 | |
| `hello-blobstore` Worker (auto) | 219,482 / 92,392 | 203,751 / 85,700 | |
| `hello-config`, `hello-java` Workers | | same | WIT import; no entry form |
| `mvcfn -Pspring` Worker (auto; a worker execution added in a scratch copy) | 2,134,176 / 1,021,099 | 1,846,305 / 918,441 | no clock read |
| `hello-mvcfn` lite component (config) | 272,823 / 120,354 (all) | same | no clock |
| `hello-mvcfn -Pspring` component (config) / Worker (auto) | 940,368 / 502,893, 926,000 / 503,136 (all) | 940,403 / 504,950, 926,035 / 503,181 | 1 re-stamp (`startupDate`, ms); the component's GNU `gzip -9` +2,057 is gzip's own: zlib -9 +15, the core module alone `gzip -9` +31 |
| `rest-controller` component (config) / Worker (auto) | 2,206,101 / 1,080,009, 2,137,496 / 1,058,976 (all) | 2,206,137 / 1,080,048, 2,137,532 / 1,059,007 | 1 re-stamp |
| `spring-proxies` Worker (auto) | 2,673,321 / 1,308,736 (all) | 2,673,357 / 1,308,783 | 1 re-stamp; a second build 2,673,374 / 1,308,792: Spring's AOT output varies across builds ("A Jackson mapper made at start-up" below) |
| `spring-boot-webmvc` component / Worker (all, kept) | 5,153,858 / 2,495,843, 5,011,998 / 2,458,065 | same | config / auto decline: 5,531,050 / 2,518,621, 5,369,016 / 2,476,889 |

The re-stamp's code is 35-36 B (code section; the image's bytes the same). What the poms and
build.sh ask now: `hello-mvcfn` component and
`rest-controller` component `config`, their Workers and `spring-proxies`' the default (`auto`),
`spring-boot-webmvc` `all`; `hello-servlet-one-source/build.sh` the default. Paths are capped at
240 characters with the middle left out.

### Spring Boot's clock values (measured 2026-12-22; it stays at `all`)

`spring-boot-webmvc` (Boot 4.2.0, logback 1.6.6, Jackson 3.1.8), the whole list under the
debug option, component and Worker alike: 60 re-stamps -- 15 `Instant.seconds` (s) and 15
`Instant.nanos` (ns of the second), 22 logback `InfoStatus.timestamp`,
`LoggerContext.birthTime` and `LoggerContextVO.birthTime`, 2
`AvailabilityChangeEvent.timestamp`, `ServletWebServerApplicationContext.startupDate`,
`CacheTuple.lastTimestamp`, `GregorianCalendar.time` (ms each), and Jackson's
`ByteQuadsCanonicalizer._seed` by its derivation (`createRoot()`: `((int) ms + (int) (ms >>>
32)) | 1`) --, one object made again (Jackson's `StdDateFormat.CALENDAR`, a static
`GregorianCalendar` of the time that each format clones), and ONE difference no rule makes, so
`config` / `auto` decline (5,531,050 / 5,369,016 B) and the pom keeps `all`, where nothing is
written again (the same bytes as before the derivations: 5,153,858 / 2,495,843 and 5,011,998 /
2,458,065):

- **logback's `CachingDateFormatter$CacheTuple`** (`lastTimestamp`, `cachedStr`: the text of
  the last millisecond formatted). Writing the key alone, a log event at the instance's
  starting millisecond prints the build's text. Left whole, the pair is right for its key,
  but only by logback's code: every read of `cachedStr` is under `now == lastTimestamp`, and
  the text is a pure function of the key (`format(long)`); neither shows in two heaps.
  Making the text again needs the formatter's code run where the instance starts, or the
  cache emptied -- either a rule about logback's class. Beyond a re-stamp.

Rejected: writing at `all` what can be written beside what cannot (each object whole) -- a
value derived across two objects (a key in one, its text in another) would leave a pair no
run makes; the soundness rule says no.

### A Jackson mapper made at start-up (measured 2026-12-22; it keeps its image at `auto`)

Its two clock values are the seed and the calendar above. Raw / gzip -9; Workers by the CLI,
`--no-wasi --host-output --optimize=closed`, `SOURCE_DATE_EPOCH` 1767225600; "left" = the
module its start-up is left to, what `auto` gave before; `all` before = the image with the
build's seed and calendar.

| program | left (`auto` before) | `all` before | `auto` now |
| --- | --- | --- | --- |
| a `static final JsonMapper`, a handler writing a record | 1,178,806 / 565,268 | 974,059 / 490,112 | 974,390 / 490,302 |
| the same, writing a `Date` and reading a record | 1,797,540 / 834,486 | | 1,551,193 / 737,701 |
| `rest-controller` with `JacksonJsonHttpMessageConverter` for tiny-json's (a scratch copy) | 3,487,316 / 1,623,570 | 3,003,765 / 1,440,148 | 3,004,090 / 1,440,478 |

What the instance's seed and calendar cost: some 330 B (the derivation's expression, the
call, the `time` re-stamp). The answers are a JDK's (the scratch `rest-controller`'s ten
requests, the mapper program's four; under node 24, the instance started now and in 2050),
but a JSON number with a fraction: `NumberInput.parseDouble` reaches
`ch.randelshofer.fastdoubleparser.JavaDoubleParser`, shaded into `jackson-core`'s jar and in
no sources jar, so the request was a 500 (`NoClassDefFoundError`) with or without an image;
the library's part of it answers since 2026-12-22 ([java-frontend.md](java-frontend.md),
"FastDoubleParser, which jackson-core shades").
The examples are the same bytes as before (sha-256, `mvn package` with each jar in a private
repository): `rest-controller` component and Worker, `hello-mvcfn -Pspring`'s two,
`spring-boot-webmvc`'s two, `mvcfn -Pspring`'s Worker (a worker execution added in the
copy), and the five one-source Workers by their build.sh commands. **`spring-proxies` is
not one module build after build, with either jar**: Spring's AOT engine writes
`WebConfig$$SpringCGLIB$$0` and its `FastClass` differently from run to run (the class files
differ), so the program compiled differs. Its Worker over seven builds: 2,673,357 /
1,308,783 (the old jar twice, the new once, one sha-256), 2,673,361 / 1,308,854 (the old
once, the new twice, one sha-256), 2,673,374 / 1,308,792 (the new once; the variant "a second
build" above gave before). Compare it by the variant, not by one build.

## The decoder's own bodies (`codegen/wasm/WasmStartupDecoder`, 2026-12-22)

**Invariant: `startup-image.lisp` is the decoder's definition, and what the interpreter runs
(`StartupImageTest` makes the heap again there). The wasm backend compiles seven of its
functions -- `%startup-next`, `-value`, `-make-all`, `-fill-all`, `-fill-tables`, `-new`,
`-data` -- from bodies of its own, which do what the Lisp does on the Lisp's globals and call
the rest of the decoder as the Lisp does. A change of the bytes, of a kind, or of what one of
the seven calls is a change of both.**

- **Why**: `closed` is the size level, where each addition, comparison and element read of
  the Lisp is a call of a generic helper -- per byte of the image `_idx_ref`, `_int_new` and
  the generic `+` and `<`, and a `svref` of the objects walks the array's header. Boot's
  90,521 objects in 790,868 bytes took 201 ms of `_initialize` on node 24 with every function
  compiled ahead, 190 of them in `%startup-image` (`_idx_ref` 25.7 ms of self time,
  `_rat_cmp_bits` 12.1, `_rat_add` 11.1, `_arr_get` 9.9). A decoder runs once: the engine's
  optimizing tier arrives after it.
- **What a body is**: a number an `i32` or an `i64` in a local; the bytes read where they
  lie in the data ("The bytes in place"); `objects`, `kinds` and the hot indices by their
  cells' storage field (`CELL_STORAGE_FIELD`, which `make-array` makes them with -- the atoms, a
  quoted vector, through `_arr_get`); a cons by `struct.set`, an
  instance's cells and a simple vector's elements by `array.set`, a packed vector's by its
  width, a table's entries by `_ht_put` over its header. Whatever else -- every kind but a
  cons made (`%startup-make`), the vectors filled apart (`%startup-fill`), the streams
  (`%startup-constant`) -- by calling the Lisp's function.
- **`%startup-new` is a table**: the K-th word of a blob in the data is the tag's layout
  address with its cells' count above bit 24, what `(%obj-new 'tag)` bakes into its place
  (`appendShakeableBlob`: the body's `i32.const` is its reader). 4 B a tag, where the Lisp's
  halves were some 30 B of code a tag in functions of 32 (Boot's 55 functions, 56 KB). The
  single-call inliner moves the body into `%startup-make`.
- **The bytes in place**: the Lisp's `%startup-data` answers the octets as a vector, which a
  module makes by copying each out of its data (Boot: 790,868 turns of a loop, 6.6 of the
  64 ms `_initialize` ran compiled ahead, and as many bytes of heap). Here the octets are
  placed once (`StringTable.appendShakeableBlobOnce`, by the literal), the number reader
  and the value reader load from that address, and `%startup-data` is nil -- where that
  function is the one literal (read through `LispMacroExpander.clearedForm`) and the number
  reader is the body here (`bytesAddress`, asked alike by the three), else the vector. **Trap: an address boxed at once is no citation.** The data's
  shake keeps a range a live `i32.const` lands in, but not a constant followed by `ref.i31`
  (a fixnum): with the address handed over as a fixnum in `%startup-bytes`, the bytes were
  cut to zeros and the heap decoded from them -- `hello-servlet`'s Worker answered 500, `Not
  a function: "main"`, while a module where another constant fell into the range answered
  right (the `start-up-image` program did). So each reader's body holds the constant and
  adds the cursor to it. **And a constant no longer there unpins what it pinned by
  chance**: the Lisp's copy loop held the bytes' count, which in `hello-mvcfn -Pspring`'s
  Worker lay inside a dead text of 21,300 B (the count 108,224 an address of it); without
  the loop the shake cuts that text.
- **The hook**: `WasmLispCompiler`'s pass over the defuns asks
  `WasmStartupDecoder.body(name, params, body, bodies, ctx)`; null compiles the Lisp.
  Declined: `--reentrant`, `--dynamic`, a global or a function of the decoder missing or of
  another arity, a `%startup-new` of another shape than `(if (< k n) a b)` over
  `(%obj-new 'tag)` and the calls of its runs, a layout address past 2^24 or a class of 256
  cells or more. A settled tail (`.kb/multiple-values.md`) is read through `clearedForm`: taken for
  another shape it cost 621 B of `hello-servlet`'s Worker, in silence
  (`WasmLispCompilerTest#aStartUpImagesInstanceMakerIsATableThoughItsTailsAreSettled`).
- **A body reads off the Lisp what the image's writer left of it** (`mentions`), since the
  writer drops the clauses and functions of what an image has none of: `%startup-far` named
  in `%startup-value` is the far codes; `%startup-fill` named in `%startup-fill-all` a
  vector filled apart; `%startup-value` in `%startup-fill-tables` a table (without one the
  pass is nil).
- **Trap**: the pass's last arm calls `%startup-fill` for every kind it does not fill
  itself, strings and builders included, so that function keeps its `case` and answers nil
  for them. Without the `case` a builder (kind 8) was filled as a vector: `(SETF AREF): The
  value 0 is not of type CHARACTER` in `_initialize`.
- **Measured** (2026-12-22, node 24.22.3 and wasmtime 51, a machine at load 25-45, so
  thread CPU, in alternating runs, medians of 9; `SOURCE_DATE_EPOCH` 1767225600). Raw /
  gzip -9, `dccbd11b6` -> the bodies, the strings and the bytes in place:

  | module | before | after |
  | --- | --- | --- |
  | `spring-boot-webmvc` Worker | 5,015,992 / 2,458,911 | 4,972,035 / 2,449,602 |
  | `spring-boot-webmvc` component | 5,153,071 / 2,496,455 | 5,108,265 / 2,486,844 |
  | `rest-controller` Worker | 2,137,532 / 1,059,007 | 2,123,059 / 1,056,058 |
  | `rest-controller` component | 2,206,137 / 1,080,048 | 2,190,880 / 1,077,416 |
  | `hello-mvcfn -Pspring` Worker | 926,035 / 503,181 | 904,921 / 492,111 |
  | `hello-mvcfn -Pspring` component | 940,403 / 504,950 | 932,401 / 503,853 |
  | `hello-servlet` one-source Worker | 220,172 / 94,753 | 218,817 / 94,407 |
  | `hello-mvcfn` lite one-source Worker | 258,188 / 113,391 | 256,292 / 112,756 |
  | `hello-session` Worker | 258,230 / 111,047 | 256,715 / 110,676 |
  | `uploads` Worker | 314,637 / 136,712 | 312,651 / 136,170 |
  | `hello-blobstore` Worker | 203,751 / 85,700 | 202,871 / 85,531 |

  A module with no image is the same bytes (`hello-config`'s and `hello-java`'s Workers,
  `hello-servlet`'s component at the default level and at `closed`, `http/Server.java`'s
  component, `Hello.java` at the default level, `size` and `closed`, `no-wasi/Calc.java`,
  the Lisp `hello` Worker). By step on Boot's Worker (before the merge, from 5,011,998 /
  2,458,065): the bodies of the number, the value and the two passes 5,011,117 / 2,458,157;
  the strings immutable 5,011,127 / 2,458,154; the packed vectors 5,010,862 / 2,458,174;
  the tables' pass and the makers' table 4,968,236 / 2,448,177 (55 functions of 32 tags
  for 7 KB of words); the bytes in place some 90 B (`hello-servlet` 218,904 -> 218,817).
  `hello-mvcfn -Pspring`'s Worker is 13,307 B of its 21,114 smaller by the text the copy
  loop's constant pinned.
  On `c3024a058` (Spring's `RestClient` on the JDK's client), the documents' figures: Boot's
  Worker 4,965,841 / 2,446,996 and component 5,106,571 / 2,484,388 (with the start-up left
  to the module 5,343,198 / 2,465,112 and 5,506,947 / 2,509,039), `rest-controller`
  2,121,563 / 1,055,348 and 2,189,554 / 1,077,236, `hello-mvcfn -Pspring` 904,843 / 492,211
  and 932,351 / 503,833, `hello-servlet`'s Worker the same bytes.

  The Worker's first `GET /` in a fresh node process, thread CPU ms: the instance,
  `_initialize`, the request, and all of it (wall; the process's CPU, the engine's compile
  threads included):

  | Worker | before | after |
  | --- | --- | --- |
  | `spring-boot-webmvc` | 25, 262, 135: 423 (444; 1,085) | 25, 78, 134: 233 (243; 623) |
  | `rest-controller` | 15, 72, 116: 204 (208; 554) | 15, 24, 112: 148 (155; 419) |
  | `hello-mvcfn -Pspring` | 8, 50, 55: 112 (119; 258) | 7, 15, 53: 76 (79; 149) |

  `_initialize` by step (Boot, before the merge, load 55-85): 267 -> 195 with the four
  bodies -> 90 with the strings immutable -> 72 with the tables' pass, the packed vectors
  and the makers' table. With every function compiled ahead (`--no-wasm-lazy-compilation`,
  load 26-35): `_initialize` 307 -> 83, and the request 103 -> 64, its strings no character
  vectors.
  The component's first request under `wasmtime serve` (cache warm, the server's CPU ms):
  Boot 321 -> 104, `rest-controller` 96 -> 50, `hello-mvcfn -Pspring` 60 -> 27. What node
  compiles for Boot's instance and `_initialize`: 253 functions, 214,380 B of body,
  2,265,372 B of machine code -> 186, 163,557, 1,942,864. `wrangler dev` 4.176.2 (workerd,
  four runs in turn, load 36): Boot's first `GET /` 326-349 -> 205-241 ms, the next
  requests the same (22-27, 24-39). The README's twelve requests answer as before on the
  Worker and the component, and as `java -jar` does.
- **Pinned**: `FetchSpecE2eTest#javaHttpServer`'s `start-up-image` (`Kinds.java`: an object
  of every kind, hot objects and the strings' cursor, written and put back by its handler;
  the closed legs' image against the JDK's answer and the legs that run the start-up), the
  examples' closed legs there (`hello-servlet`'s is the one the cut bytes failed),
  `StartupImageTest` (the Lisp, on the interpreter).

## The first request

V8 (node 24) compiles a wasm function again, optimized, on another thread once it has charged
the function's size against a budget (`--wasm-tiering-budget`, 13,000,000) at each return and
loop turn; a decoder that runs once pays for that with nothing to use it. As one loop over the
objects with the image's bytes in a top-level chunk, the Spring Worker's first request was
236-260 ms wall but 752-820 ms process CPU against 510-584 without the image (TurboFan 552 ms
in 43 functions against 270 in 38: the chunk holding the image 291, `%startup-image` 100,
`%startup-make` 49). So: the bytes and atoms are `%startup-data`'s, each pass over the objects
a function of its own (`%startup-make-all`, `-fill-all`, `-fill-tables`), and the kinds a heap
holds few of made apart (`%startup-make-rare`). TurboFan 142 ms after it. Measured 2026-12-10,
five fresh node processes each, instantiation and `GET /`, wall / process CPU:
`hello-mvcfn-spring` 194-220 / 391-445 against 256-293 / 513-555 without the image;
`rest-controller` 262-282 / 607-649 against 346-389 / 904-1,006; the lite hello world 73-92 /
101-123 against 83-100 / 138-157.

**What a first fetch is made of** (2026-12-13, node 24, a Spring Boot hello world's Worker of
6.0 MB with its image, load 4): 379-395 ms -- the instance 20, `_initialize` 152-168 (some
66,000 objects), the request some 210, of which the engine's compilation of functions at their first
call is the largest part: 3,761 functions, 1.05 MB of bodies into 9.0 MB of machine code
(`--trace-wasm-compilation-times`), 93 ms of it the two functions of `%class-members` a first
`Class.getDeclaredMethods()` reaches -- a sampling profile shows that time as the
caller's own. Compiled ahead (`--no-wasm-lazy-compilation`, 0.17 s on the engine's threads)
the same fetch is 282 ms.

**Those 93 ms were the tables' locals, not their arms**: an arm's `case` temporary a local of
its own, some 500 a function, and Liftoff's time is the locals times the blocks open. With the
locals coalesced ([[optimize-dead-code-elimination]], "The locals, coalesced"; 2026-12-14,
node 24, load 2-5, five fresh processes each, `examples/java/spring-boot-webmvc`'s Worker of
8.34 MB, `GET /` then `/hello/Spring` then `/greeting/Spring`): 472-556 -> 402-450 ms, 116-122
-> 26-28, 30-33 -> 27-29; the compile `GET /` waits for 84 -> 25 ms (whole milliseconds),
`%class-members%placed%rest` 50 -> 9, `%string` 12 -> 3. `rest-controller`'s `GET /` 193-207
-> 177-186 ms. What a table still costs at its first call is its size, compiled whole.
2026-12-18 (the 5,194,985 B Worker of 79e2823f1, node 24, `trace-report.py`, compiled bodies
and functions, not the wall clock): `GET /` compiles 3,200 functions, 690,132 B of body
(`%class-members%placed%rest` 64 KB and its `%2` 28 KB, `%class-method%placed` 40 KB,
`%class-annotations%placed` and `%2` 36 KB), `/hello/Spring` 442 and 75,057 B
(`%class-generic%placed` 18 KB), `/greeting/Spring` 1,121 and 104,938 B. With the chains over
integer keys tables (5,138,310 B, [[optimize-dead-code-elimination]], "A chain over integer keys,
a table"): 3,201 and 685,787 B (machine code 5,226,864 -> 5,246,488: Liftoff's jump tables),
443 and 73,688 B, 1,121 and 104,886 B; a fresh process's CPU for the instance, `_initialize`
and the three, the same within noise (median of 7 in turn, load 27-35: 2.08 s against 2.13).
2026-12-19, the tests of a few places a text of those places and an arm of a table a function of
its own where that text's saving pays ([[java-frontend]], "An arm is a function of its own where
the texts pay for it"; the Worker 5,121,877 -> 5,102,488 B): `GET /` 3,202 functions and 673,306
B of body -> 3,225 and 527,313 (9 of `%class-members%placed%rest`'s 238 arms, the table 2,799 B);
`/hello/Spring` 441 and 74,323 -> 448 and 54,823; `/greeting/Spring` 1,119 and 98,926 -> 1,122 and
98,881. `rest-controller`'s `Application` (2,170,992 -> 2,167,777 B): `GET /` 2,835 and 372,122 ->
2,855 and 353,411, its tables 29,456 B -> 6,491 and 14 arms of 3,214. A fresh process's CPU
for the instance, `_initialize` and the three the same within noise (median of 7 in turn, load
30-55: 1.94 s against 1.92).
2026-12-19, the class annotations' 511-arm table a sparse text whose dispatch is two
functions of at most 256 clauses and a method's defaults a table over its class
([java-frontend.md](java-frontend.md), "A sparse-text table of more than 256 bodies, and a
method's defaults by class"): the
Worker 5,063,853 -> 5,060,479 B (2,462,290 -> 2,461,661 gzip -9); `GET /` 3,226 functions
and 502,997 B of body -> 3,218 and 492,961 (`%class-annotations%placed` 4,718 and its `%2`
4,517, the dispatch alone, no arm of a class the request did not ask), `/hello/Spring`
449 and 53,515 -> 451 and 53,313, `/greeting/Spring` 1,121 and 97,131 -> 1,121 and 97,186;
`rest-controller` Application and spring-di's four Workers and hello-mvcfn-spring, mvcfn-spring
and spring-proxies byte-identical; the 31 Java examples at default and size byte-identical,
and size-report's 39 rows: 37 the same, its two full tiny-routes Workers apart 5 and 12 B
across runs and the same bytes (1,150,214 / 447,917 and 1,162,087 / 453,162) rebuilt with
each jar.
**Traps of the measure**: node loads its fetch classes at the first
`Request`, 35-45 ms inside whatever is timed first (`rest-controller` 184-192 ms with a
`Request` made before the timing, 221-241 without); and what a servlet's initialization
costs moves to the first request that shares its functions once the image holds it (the
`DispatcherServlet`: 40 ms of run and as much of compilation; the first request with a
`@PathVariable` then 80 ms for 20). `wrangler dev` 4.173 shows the same shape (load 3): the
same Worker's first request 326-330 ms, the next with a `@PathVariable` 62-74, then 9;
`rest-controller` 211-217, 19, 8. V8's one full mark-compact (the heap some 25 MB, `perf_hooks`'
`gc` entries) falls into Boot's `_initialize` or behind the first answer, whatever the change: two
builds of one behaviour differed by 13 ms there and 75-100 ms of process CPU, and by nothing with
`--initial-old-space-size=256` (21 pairs each, 2026-12-23). A small difference is measured both
ways. The scripts:
`.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm/boot-probe/`.

**What a first fetch is made of after the decoder's own bodies** (2026-12-22, Boot's
Worker of 4,972,035 B, node 24.22.3, load 25-110; thread CPU 233 ms: the instance 25,
`_initialize` 78, the request 134 -- by a 100 us profile with every function compiled ahead,
`--trace-wasm-compilation-times` and `--trace-gc`), largest first; none is the decoder's:

- **The request, 134**: Liftoff for 3,252 functions, 485,606 B of body into 3,718,624 B of
  machine code (the request is 64 ms compiled ahead) -- `%string` 46,827 B,
  `%equals` 40,844, `%hash` 36,325 and `_dispatch_0` 33,979 are a third of the bytes, each a
  search over every class's layout address compiled whole at its first call; Spring's own
  first dispatch 37 ms compiled ahead (`AnnotationsScanner.scan` 24); **the intern table's
  fill 10-11 ms**: the first run-time `intern` or `symbol-name` (`%http-method-keyword` of
  the request's method; `getClass()` through `%java-class-of-tag`) hashes the 21,991
  compile-time rows into 65,536 slots (`_intern`, "EMPTY until the first call"; counted in
  the module before the merge of `dccbd11b6`), a fifth of the request's own run; the
  collector's incremental marking, 25 ms in 311 steps before the first mark-compact (the
  heap 33 MB).
- **`_initialize`, 78**: three scavenges copying what the image made, 21.8 ms (6.5, 5.4,
  10.0; 10.6 -> 23.5 MB, all of it live); Liftoff for 186 functions and 1,942,864 B of
  machine code, of it 815 KB the three chunks of `(setq g (%startup-value))` (44 KB of
  body: a `global.set` of a reference is some 90 B of machine code a site), 225 KB the chunk
  calling `%startup-image` and 149 KB five dispatch pages the closures' makers are called
  through; the decoder's run some 30 ms compiled ahead, `_subseq` and `%string-concat` of
  the 34,435 strings a third of it, `_ht_put` a fifth.
- **The instance, 25**: the data's unpack 17 ms -- 1,363,798 B to 3,215,756 B in 219,382
  sequences, each match (11.6 B on average) a `memory.copy` call -- and the 6,200 literal
  strings' `call; global.set` (`_func_326`: 30,839 B of body, 550,044 B of machine code).

**What was made of those levers** (2026-12-22; Boot's Worker 4,488,665 / 2,169,779 ->
4,381,187 / 2,111,787 raw / gzip -9, its twelve answers the same; node 24.22.3, a fresh
process's first `GET /`, thread CPU in ms, medians of nine runs in turn at load 130):

| Boot's Worker | the instance | `_initialize` | the request | all |
| --- | ---: | ---: | ---: | ---: |
| before | 38 | 114 | 205 | 366 |
| after | 39 | 112 | 195 | 348 |

A series spreads wider than the levers move it (the request 197-225 and 179-204 there). What
does not move with the machine is below.

- **The intern table's fill is a quarter**: the first `intern` still hashes every
  compile-time entry, its last 32 bytes, 14-43 ms a byte a step over whole names -> 2.4-4.6
  (every function compiled ahead), and an entry is a byte of its length where it was a word
  ([symbol-runtime-api.md](symbol-runtime-api.md), "`_intern` is a hash table", with what the
  rows sorted and searched cost). The 512 KB of slots stay reserved.
- **The three searches are tables in the data** at the size levels
  ([java-frontend.md](java-frontend.md), "A class's test and a dispatch over many classes are
  one search"): the request compiles 3,195 functions, 479,454 B of body and 3,659,868 B of
  machine code -> 3,199, 407,236 and 3,434,952; `%string` 46,823 -> 19,394 B, `%equals` 40,822
  -> 18,105, `%hash` 36,326 -> 14,020.
- **Left then, compiled whole at their first call**: those three's arms, a `br_table` of
  some 1,468 calls each (206,368, 187,172 and 159,572 B of machine code), and `_dispatch_0`,
  the ladder of a call of no argument (33,656 B, 322,000): "The bodies compiled whole"
  below.
- **The data's unpack is the pack's coder**, the instance's time above: Huffman codes by
  block at the size levels
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "The initial
  memory, packed: Huffman codes by block": Boot's instance in some 6 ms more than LZ4's). Of
  LZ4's decoder, which the default level and a served component keep (Boot's stream of
  1,361,508 B in a module of its own, node 24, five fresh processes each, load 50-70):
  11.8-14.5 ms -- reading the 218,896 sequences 3.4-6.4, the matches' `memory.copy` calls
  some 5, the 671,002 literal bytes, one a turn, some 5.5 (half the sequences have none; 117
  runs of 256 B or more are 146 KB). A match a byte a turn takes 18-24 ms (the baseline
  tier's loop), eight bytes a turn what the call does (11.4-17.5). **The literals by
  `memory.init` out of the segment, a sequence of none no call, take 9.9-12.5 ms and 17 B
  less of decoder** (297 -> 280; under wasmtime 51 no slower): the one shape both smaller
  and faster, and the decoder's (`WasmDataPack.decoderBody`; the segment is dropped behind
  the last sequence).
- **`call; global.set` by the thousand**: nothing found short of a global that is no wasm
  global of its own.

**The bodies compiled whole** (2026-12-22, Boot's Worker, node 24.22.3; the first `GET /`
by `--trace-wasm-compilation-times`: functions, bytes of body, bytes of machine code; raw /
gzip -9):

| tree | module | functions | body | machine code |
| --- | --- | ---: | ---: | ---: |
| `13945c28c` | 4,370,159 / 2,109,841 | 3,198 | 399,650 | 3,376,280 |
| the ladders' arms read once and merged (`b69d500d2`) | 4,266,019 / 2,105,019 | 3,201 | 357,321 | 3,024,360 |
| the arms through a table of functions | 4,263,301 / 2,103,322 | 3,204 | 326,452 | 2,653,792 |
| `872e2e57b` (the reflection tables rows of the members' text) | 4,035,870 / 2,048,890 | 3,152 | 330,880 | 2,654,608 |
| function values through the table by funcId (2026-12-23) | 3,991,630 / 2,044,102 | 3,164 | 277,521 | 2,126,132 |
| the arms' own call: a callee of another type a slot | 3,984,134 / 2,044,083 | 3,164 | 270,513 | 2,036,888 |
| and the spread keys searched in the data | 3,969,431 / 2,042,157 | 3,168 | 265,532 | 2,017,740 |
| and the dispatchers' two reports one function | 3,967,852 / 2,041,724 | 3,168 | 264,899 | 2,012,516 |
| `38aa7cce0` | 3,897,466 / 2,020,170 | 3,151 | 261,869 | 1,988,832 |
| the spread dispatcher answers for the per-arity ones | 3,889,281 / 2,019,081 | 3,144 | 261,231 | 1,985,996 |
| what the merge of constants shares left in place | 3,850,094 / 2,012,948 | 3,163 | 264,662 | 2,048,724 |
| and a dispatch that grows by up to a sixth through the table | 3,851,226 / 2,014,002 | 3,164 | 257,196 | 1,956,808 |
| and a name hashed by its last 32 bytes | 3,851,153 / 2,013,909 | 3,164 | 257,123 | 1,956,696 |
| on `4afe64c9a`, and no call initializes a class the start-up initialized | 3,832,167 / 2,004,923 | 3,103 | 255,693 | 1,939,820 |

- **`Object`'s three dispatchers are a search and one `return_call_indirect`**
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "The arms of a
  dispatch, a table of functions"): `%string`, `%equals` and `%hash` 122,636, 123,344 and
  90,556 B of machine code -> 776, 804 and 784, the arms a request calls a function each.
- **Time** (on `cba0e3744`, with and without the table): the request alone 102 -> 97 ms of
  thread CPU, the process's CPU for the fetch 631 -> 571 (medians of fifteen fresh
  processes in turn at load 16-20; the request 94-112 and 89-126). At load 53-69 two
  series gave 128 -> 103 and 122 -> 132: a loaded machine spreads a series wider than the
  lever moves it. Six requests a round once the engine has optimized them, median / least:
  7.999 / 6.931 -> 8.000 / 6.928 ms.
- **Left, compiled whole** (the request's 2,653,792 B): the dispatchers over function
  values, 22 functions and 544,972 B (`_dispatch_0` 289,240, the pages a request enters
  7-47 KB each); the tables over class objects, 40 functions and 192,560 B
  (`%class-annotations%placed` 50,888 and its `%2` 27,676, `%class-method%placed` 25,416,
  `%own-annotation` 20,240, `%method-default%placed` 17,724), whose arms are their own
  instructions: through the table they grow by a seventh and more.
- **The dispatchers over function values call through the table by funcId**
  (2026-12-23;
  [optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "The callees
  of function values, a table by funcId"): `_dispatch_0` and `_dispatch_2`, 228,848 and
  224,180 B of machine code at the first `GET /` on `872e2e57b`, and the pages of
  `_dispatch_1` a request entered (twelve functions, 546,280 B in all) -> two dispatchers
  a request calls, 11,696 B, and the callees it calls a function each. The request
  alone, thread CPU, eleven fresh processes in turn at load 64, median / least: 132.0 /
  94.6 -> 130.1 / 89.4 ms; the process's CPU for the first fetch 531 / 397 -> 513 / 377.
  rest-controller's first `GET /`: 2,871 functions, 298,612 B and 2,430,692 B of machine
  code -> 2,890, 284,731 and 2,295,104; hello-mvcfn `-Pspring`'s 1,937, 180,180 and
  1,412,276 -> 1,958, 176,303 and 1,371,464.
  **Left, the largest**: the tables over class objects (`%class-uses%placed` 30,884 B,
  `%class-annotations%placed` 24,696, `%own-annotation` and its three parts 20,980-23,556
  each, `%method-default%placed` 16,992), two runtime bodies of 36,776 and 27,908 B,
  `ObjectUtils.arrayEquals` 24,400 and the value printer 23,096.
- **The tables over class objects whose arms are tail calls** (2026-12-23;
  [optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "The arms of a
  dispatch, a table of functions" and "A chain over integer keys, a table"):
  `%own-annotation`'s four parts, 89,804 B of machine code, are the call alone, 49 B of
  body each, a holder a slot; `%method-default%placed`'s chain of 114 keys is searched and
  its arms slots, 16,992 B -> gone from the first `GET /`. The request alone, thread CPU,
  21 fresh processes in turn at load 62, median / least: 103.2 / 84.2 -> 101.0 / 86.6 ms;
  the process's CPU for the first fetch 529.6 / 441.7 -> 449.2 / 349.7. rest-controller's
  first `GET /`: 2,890 functions, 284,731 B and 2,295,104 B of machine code -> 2,892,
  283,472 and 2,276,608; the request alone 100.2 -> 93.4 ms (15 in turn).
- **The functions the same but for constants kept functions** (2026-12-23;
  [optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "The single-call-site
  move"): `%class-uses%placed`'s arms are slots, 27,104 B of machine code -> 656. More of
  `%hash`'s arms are small bodies then: it grows by 1,130 B through the table where it grew by
  27, and left a ladder it is 92,936 B of machine code ("The arms of a dispatch", the gain's
  rule). Thread CPU of the first fetch, median / least, fresh processes in turn at load 35-45:
  Boot's 230.2 / 182.1 -> 229.6 / 172.0 ms (60 each), rest-controller's 161.6 / 119.9 -> 144.8 / 120.3 (25),
  mvcfn `-Pspring`'s 127.8 / 117.1 -> 128.1 / 115.0 (40), hello-mvcfn `-Pspring`'s 69.7 / 59.3 ->
  72.8 / 60.0 (40), hello-servlet's 17.6 / 15.0 -> 16.6 / 15.0 (25). Machine code of the first
  `GET /`: rest-controller's 2,251,244 -> 2,237,308 B, mvcfn `-Pspring`'s 2,370,056 -> 2,320,132,
  hello-mvcfn `-Pspring`'s 1,354,888 -> 1,346,504, spring-boot-rest-client's 2,756,436 ->
  2,626,516, hello-servlet's 405,544 -> 401,528.
  **Left, the largest**: the two runtime bodies, `%class-annotations%placed` and its `%2`
  (24,696 and 9,924; through the table they grow by 651 B of 3,751), `ObjectUtils.arrayEquals`
  and the value printer.
- **The arms the same instructions but for one operand** are one reading it by the key where that is
  a constant or a function ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md),
  "The constants of a dispatch's arms, a table by the key" and the section behind it). A global
  stays (of Boot's 503 such arms, 4,318 B, 304 are `%jdk-fields`', the static fields a program
  writes, and 40 `%class-annotations%placed`'s, each written once by the image where the instance
  starts: an array in the globals' place saves some 0.5 KB, its writes nine bytes for four).
- **Measured and not made, each for a module it grows**
  ([wasm-function-body-size.md](wasm-function-body-size.md), "Keeping the dispatch ladder
  bounded"): a dispatcher's cases handing on the environment read once (Boot's Worker
  4,250,899 / 2,100,429 with the arms' table, 2,630,336 B of machine code at the first
  `GET /`, `_dispatch_0` 23,334 B and 243,608; Boot's component at `size` 10,654 B larger);
  with both every dispatcher of more than 256 cases in pages (4,245,879 / 2,101,144 and
  2,452,324 B, the request alone 108 -> 96 ms at load 30-40; `hello-ningle`'s and
  `httpbin-ningle`'s Workers 1,882 and 1,768 B larger).

## The fold (`eval/StartupFold`)

**Invariant: what the module runs after its start-up is analyzed over the frozen heap, and its
mistakes cannot change an answer: an `if` arm no run takes becomes
`(rontolisp::%startup-unreached)` -- an error by name --, so does the rest of a body after a form
that never returns and the body of a function no run calls; a call of a function no run makes
(an argument never returns, a method's receiver no instance of its class) is the arguments a
run may evaluate, then the trap, and an `if` whose test never returns its test, then the trap;
a function of the Java program no
reached code calls is dropped where no kept form names it (`StartupImage.Image.fold`: a
syntactic fixpoint from every kept form, quoted data included, and the strings' texts where the
program builds symbols); a global no kept form or kept closure names is left out of the image,
unbound.** `-Drontolisp.startup-image.fold=false` turns it off, `.fold.trace=true` makes each
trap an error naming the test it decided. Diagnostics: `.fold.stats=true` (what the walk did not
model, the contexts), `.fold.reached=FILE` (each function, reached or not, and its first
reacher; a closure and who entered it), `.fold.why=NAME;NAME` (a function's walks, their
arguments and answers; names hold commas, so `;` parts them, and are the program's:
`Class.forName(String)`, no `java.lang.`), `.fold.tops=N` (the first N places a value became
anything), `.fold.edges=FILE` (each call found, a caller and a callee a line), `.fold.held=FILE`
(the functions named, one a line, held unreached by hand: a measurement of what the others
reach, never a build -- a run entering one traps; with `.fold.held.dead=true` their calls are
made by no run, so the module is the bound's: "A held function stays named"), `.fold.why-handed=NAME;NAME` (structure
names, `*` each: where one is handed out whole and its first three instances, with the walk and
the fold's own frames -- which join, read or write). The debug summary counts the joins, the
budget's unit.

- **The model** (the class's own documentation has the rules): the heap's objects by identity,
  instances and containers made after the start-up by the place that makes them and the
  receivers behind it, functions and closures by code, immediates; a slot, an element, a global
  is what the start-up left joined with what reached code writes; a function is walked once per
  value of its first argument (a method per receiver), up to `max(64, 65,536 / its size)`
  contexts, then per class; a type test refines a variable in each arm; a Java exception is a
  value until a clause takes it. The roots are the module's exports (`%reactor-dispatch`) --
  not the heap's closures: one is walked when reached code calls it, all of them only where a
  call of anything is found.
- **The call a use of a lazy class begins with is nil where the start-up initialized the class**
  (`Image.initializes`: its `%done` variable is true, `:ENDED` in a program of threads, which a
  Spring one is), and the initializer is dropped: nothing writes that variable again. The walk
  decides the initializer's test, but a decided test, its call and the trap of its other arm
  stay in the module: 201 functions of 31 B, 1,271 calls and a global each in Boot's Worker.
  Raw / gzip -9 and the first `GET /`'s functions and machine code (2026-12-23, `4afe64c9a`):
  Boot's Worker 3,849,834 / 2,012,168 -> 3,832,167 / 2,004,923, 3,166 and 1,958,904 B -> 3,103
  and 1,939,820; its component 3,969,539 / 2,050,881 -> 3,951,116 / 2,043,769;
  spring-boot-rest-client's Worker 3,933,625 / 2,051,473 -> 3,916,348 / 2,043,615;
  rest-controller's 1,746,689 / 885,112 -> 1,740,652 / 882,281, 2,896 and 2,236,628 -> 2,847 and
  2,223,208, its component 1,819,919 / 917,437 -> 1,813,644 / 915,216; mvcfn `-Pspring`'s
  1,546,737 / 780,757 -> 1,544,887 / 779,923; hello-mvcfn `-Pspring`'s 737,880 / 414,344 ->
  736,263 / 413,618. A program without an image is the same bytes.
- **A value handed out is, of the instances, one handed out** (2026-12-11): the instance held in
  a container handed out, given to a built-in the walk knows nothing of, joined past what a
  value keeps is marked, and "handed out" never stands for an instance the walk kept to itself.
  A receiver handed out is walked for the classes with a marked instance, a slot read through it
  is what theirs hold, a write through it is a write to them -- not to every instance of the
  class (before: every existing class, every instance). Rules it rests on, each a trap:
  - No read ends early on a value handed out (`readAll`, `element`): what it would still have
    joined must be marked. The hello world answered 500 in `SeparatorPathElement.matches` when
    `List.get` answered "handed out" over elements never marked.
  - Every write of one instance's own slot goes through `writeOwn` (a constructor's, `%obj-new`'s
    and a copy's included): what the marked instances hold is kept beside their own cells.
  - A join that lists classes hands nothing out, and a list past what a value keeps is no value:
    who asked keeps the receiver it asked of.
  - A class of exceptions is handed out whole when it comes to exist: a caught exception is any
    instance of its class.
  - **A join writes** (2026-12-23): it hands out, and an instance handed out is written to what
    those handed out hold. So a cell a walk may find changes by `write` alone, which joins again
    where the join wrote that very cell. Overwritten, what it wrote was lost: a chain `y -> x ->
    z` with `y` handed out, its slot (it holds `x`) then given what was handed out: `x` is handed
    out inside the join, `z` written to the slot and lost, and what only `z` calls was a trap --
    500 for the JDK's answer, a Worker's and a component's with its image. Pinned:
    `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` (`linked` kept).
- **A text is an element** (2026-12-12): a string no code writes -- a literal of the program, a
  heap string that was a literal of its source (`sourceLiteral()`), a symbol's name -- is known
  by its characters, not by which object it is. `equal` of two values of texts is decided pair
  by pair, an `equal` test refines a variable to the text in one arm and away from it in the
  other, and an `equal` table of the heap is read exactly by a text key. A value keeps 8 apart
  (`TEXTS`), then they are any string. Rules it rests on, each a trap:
  - No backend writes a literal: a write through a variable holding one puts a string made
    there in the variable ([string-write-runtime.md](string-write-runtime.md)). So a write
    through a symbol that may hold a text makes the variable any string (`rebound`), and a
    built-in writing a sequence whole answers a fresh string for a text (`writtenWhole`:
    `fill`, `replace`, `adjust-array`), as `coerce`, `subseq` and `copy-seq` do.
  - Any string holds the texts beside it in a value, and refining it never answers one.
  - The walk reads the program before its macros are expanded: a Java null check is
    `(or x (rontolisp::%java-npe))`, so what an `or` begins with, and a `the`'s value, is
    still the parameter.
- **A function comparing a parameter with a literal is walked for each text** (2026-12-12): a
  pass over the forms (`indexTexts`) marks the required parameters a body compares by `equal`
  with a text, or hands as they are to a marked parameter of another, to a fixpoint; a call is
  then walked for its first argument's element and the marked arguments' texts (`TextKey`).
  Which are marked decides how calls share walks, never what a walk finds. `%class-named`, a
  chain of `equal`s, answers nil for a name no class has, so `loadClass` of one throws and
  what follows is not walked (the hello world asks 14 names, 10 of no class:
  `com.ibm.ws.webcontainer.WebContainer`, `org.crac.Core`, `org.jboss.vfs.VFS`, ...).
  **And for each immediate a parameter is compared with by `eql`** (2026-12-18): an
  integer, a character or a symbol, through the `let` a `case` binds its key in, so a call
  with a constant is walked apart (a Java `switch` on an `int`). Why: `%class-members`'s
  kind (`(%class-members o 4)`, "is its line a library class's") shared the walk of one
  class object with `(%class-members o 0)`, its members, so the test answered both and every
  `getDeclaredMethod` of a JDK class answered `{nil, other, any Method, any Constructor,
  any Field}` (`Method.named` of the members, the `ClassCastException` beside).
- **A call of constants of the run time's table readers is evaluated where the program is
  compiled** (2026-12-18, `StartupFold.constantCall`): `%java-text-line`, `%java-line-field`,
  `%java-line-number`, `%java-text-number` and the built-ins `char`, `schar`, `char-code`,
  `%string-code`, `length`, every argument an immediate or a text (16 combinations at most),
  by the start-up's interpreter (`Run.evaluates`, 100,000 steps); its answer the walk's, the
  callee walked all the same. A reader answers of its arguments alone; the built-ins are
  `StartupBuiltins.SAME`'s (the interpreter answers what the module does). So a class
  object's line of the lowering's tables is read where the class is known: `%class-members`'
  kind 4 decided (with the walks keyed by `k`, above). **Trap**: a part of a text is a
  character vector a write changes in place, so a string such a call answered is a text only
  while no reached code writes one (`writesText`: `rebound`, `writeElement`, the built-ins
  writing a sequence in place); else the fold is walked again with no such text
  (`textsUnsound`). Literals are never written in place, so they do not count (counting them
  walked Boot twice for nothing). `-Drontolisp.startup-image.fold.constants=false` turns it
  off. Measured with the keying above (`SOURCE_DATE_EPOCH` set; raw / gzip -9, the fold's
  joins; the CLI's Worker build, Boot by its pom's `worker` execution):

  | module | before | after |
  | --- | --- | --- |
  | `hello-mvcfn-spring` | 1,829,440 / 902,595, 88.2 M | 1,828,875 / 902,159, 66.2 M |
  | `rest-controller` | 2,218,271 / 1,080,863, 109.7 M | 2,217,440 / 1,080,544, 64.1 M |
  | `mvcfn` | 1,918,694 / 940,265, 70.4 M | 1,917,805 / 940,189, 69.5 M |
  | `spring-boot-webmvc` | 5,245,570 / 2,514,611, 146.8 M | 5,239,365 / 2,512,071, 140.3 M |

  `hello-servlet` 227,965 / 97,514 -> 224,139 / 95,839, `hello-session` -521 / -289,
  `uploads` -382 / -180, the lite hello world -608 / -187; `hello-blobstore`, `hello-config`,
  `hello-java`, `hello-jdbc`, `spring-di` and the size report's rows the same bytes. The
  hello world's first request under node 24 0.40-0.48 -> 0.39-0.48 s process CPU (five
  each, in turn). Pinned: `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage`
  (`charred` dropped, `charKept` kept: a string the run makes is no text; `keyed` dropped
  by the keying), each failing without its lever.
  **And the readers of a class's place** (kept 2026-12-19): `%java-text-placed` and
  `%java-text-sparse`, which a table over the class objects reads a class's arm or object off
  (`JavaLowering.textual`, `dispatched`; the place `(ash kind -8)`, which the walk folds).
  Without them a known class took every arm of `%class-annotations%placed`,
  `%class-generic%placed` and `%class-annotated%placed` and every object of
  `%class-enclosing%placed` and `%array-type%placed`: `Class.getDeclaredAnnotations()` of
  any class answered the annotations of every class. `%class-modifiers%placed` answers
  `(- number 1)`, which stays a number. Measured on 65103fedb (`SOURCE_DATE_EPOCH` set; raw
  / gzip -9, the fold's joins; the CLI's Worker build, Boot by `mvn package`):

  | module | before | after |
  | --- | --- | --- |
  | `hello-mvcfn-spring` | 1,772,691 / 881,246, 71.2 M | 1,771,951 / 880,982, 79.5 M |
  | `rest-controller` | 2,150,659 / 1,057,767, 61.7 M | 2,149,592 / 1,057,530, 70.9 M |
  | `mvcfn` | 1,856,911 / 921,187, 55.1 M | 1,856,585 / 921,078, 61.8 M |
  | `spring-boot-webmvc` | 5,053,042 / 2,458,733, 122.6 M | 5,052,923 / 2,458,689, 114.4 M |

  The other Java Workers and `spring-di` the same bytes. The bound (`five.txt` held, exact
  uses) 5,080 -> 5,038 functions, `process` opened 12,229 -> 12,223 (63.9 -> 51.0 M joins).
  Pinned there too: `enclosed` dropped, `enclosedKept` kept (a known class's enclosing
  class), failing without it.
  **And `%java-text-named`** (2026-12-22): `%class-named` of many classes is a search of one
  text (`java-frontend.md`, "A class by a computed name"). The reader's name parameter keys
  the walks (`indexTexts` marks it, so `%class-named` and what hands it the name are walked
  a text each), and its call of the text and that name is evaluated: the place, then the
  one object. Unkeyed, the names it is handed join (8 texts, then any string), past what a
  call of constants takes.
- **A table of a class's members answers of a known class what the start-up's interpreter
  answers** (2026-12-23, `StartupFold.MEMBER_TABLES`, `told`; in both walks). `%class-members`
  of a kind 0 to 3 (methods, fields, constructors, the public methods gathered),
  `%class-method`, `%class-field` and `%class-constructor`, called with class objects of the
  heap (128 combinations at most) and integers or texts beside them, are evaluated
  (`Run.Questions.tell`, 2,000,000 steps), the answer kept by the function and its arguments
  and its objects taken in as the fine walk's questions' are (`anew`); the table is walked
  all the same, for what it reaches and throws. **Why**: a class's line of the members' text
  ([java-frontend.md](java-frontend.md), "A library's class a member of which reflection
  runs is a line too") and the JDK's texts are split where the program runs, so the walk
  knew of a `Method`, a `Field` or a `Constructor` made after the start-up neither its name
  nor its use: the invoker of each was `%jdk-methods` of any number, or every use of its
  class, where an arm's row had said which. Not asked: a class object a walk knows by its
  class alone (`any java.lang.Class`, the group of the heap's), whose table is walked as
  before; a lookup by types (`Class.declaredTyped`, a loop of the library over the list).
  - **A question takes back all it wrote** (`Run.Questions.lend`, `takeBack`): each walk's
    copies of the tables the globals hold, the initializers' stand-ins and its own class
    objects in `%class-objects` are in place while one of its questions runs and the
    start-up's are back when it is answered; so are the `publicMethods` and `declaredMethods`
    of every class object (`Class.declaredListed` fills one for `%class-method`). A global a
    question binds anew is its failure, but a table made at its first use and
    `%jdk-types%made` (the class objects the members' texts name by number: the vector is
    of them alone, whenever it is made). Checked on the Boot Worker, `rest-controller`'s,
    the hello world's and the test's program: 0 objects of the heap differ after the walks
    (`.fold.check-heap=true`).
  - **Trap it found: a question that filled a class object's cache left it in the image.**
    The fine walk's `Class.getMethods()` writes `publicMethods`; the image then held
    `Method`s whose invokers were closures of a form the interpreter first ran in the
    question, and was declined (`a closure whose lambda form is not the program's`): a
    handler listing the methods of a class of the JDK compiled with its start-up in the
    module (the test's program 193,479 B for 170,573).
  - **Trap: a closure an answer holds has its form asked again** (`Image.lambdaFormOf`): the
    forms' bodies are taken where the image is made, and a form a question runs first is
    none of them; without it its call is a call of what no walk knows.
  - **Not taken, each measured on the Boot Worker**: the closures of an answer as closures
    of their form a walk makes (more than 8 of one form in a value are the form's wild one:
    47,503 functions reached for 46,248, 4,164,567 B); the strings of an answer as texts
    (a text of constants reached code writes walks the fold again); a table's clauses each a
    walk of its own (a `cond` or `case` of 16 clauses or more walked as closures of no
    parameter: `%jdk-methods`' clauses are walked again as what the invokers are handed
    grows, 25 to 38 times each, not as their callees answer -- 239.6 -> 233.2 M joins without
    the answers, 163.9 -> 177.2 M with them, 483 -> 530 thousand contexts; walked once every
    other walk waiting is made, `rest-controller`'s fold passes its budget); the vectors of
    the answers holding the same objects as one vector (the types of each member are a
    vector of its own): the Boot Worker +36 B, `rest-controller`'s +57, `WebMvcApplication`'s
    +14 against the answers alone.
  - **What an answer costs**: its objects are each one of the heap's to a value, so the
    types' vectors of many members read through their class pass what a value keeps (128)
    and are handed out, nil with them, where the arms' rows were a few places: the null
    checks of `Method.copy`, `Executable.names` and `Executable.converted` are no more
    decided. `rest-controller` loses seven null checks in five functions (`BigDecimal`'s
    two the others) and wins twenty-one in thirteen (Spring's converters and editors of
    arrays); more `TypeMappedAnnotations` in one value than it keeps (24) are any of the
    class there, so `scan` keeps the arm of an instance made with annotations: +20 B.
    `mvcfn` on Spring loses four and wins one (+6 B), and joins 9% more (73.1 -> 79.4 M)
    for the same reach. Both Workers are below their size before the answers since the
    classes written for annotations lost their makers (2026-12-23: `rest-controller`
    1,800,667 B, `mvcfn` 1,591,076, [java-frontend.md](java-frontend.md), "A class written
    for annotations answers no constructor of no parameter"); the checks stay lost, the
    joins are the order's ("The order of the walks").
    - Not taken: those vectors as containers made after the start-up, one standing for all a
      slot's (2026-12-23; no such vector is the heap's, which is what broke "Rejected: the
      vectors a slot of many instances holds as one container"). It decides no test more (`mvcfn`
      1,087, `rest-controller` 1,349 with it and without), and of `mvcfn`'s 6.0 M more joins it
      gave back 2.4 M; of the others 2.1 M are `%jdk-methods`', each use number the answers tell
      apart a walk of its own. On the walks' new order: `mvcfn` +91 B and +2.6 M joins,
      `rest-controller` -6 B (gzip +83), Boot's two Workers the same files.
  - Measured on `50460e588` against `f00811627` (`SOURCE_DATE_EPOCH` set; raw / gzip -9
    -n; the fold's joins; the CLI's build of each pom's execution):

    | module | before | after |
    | --- | --- | --- |
    | `spring-boot-webmvc`'s Worker | 3,991,630 / 2,044,102, 239.6 M | 3,986,925 / 2,039,462, 163.9 M |
    | its component | 4,119,345 / 2,081,385, 194.5 M | 4,114,583 / 2,079,636, 168.7 M |
    | `spring-boot-rest-client`'s Worker | 4,079,866 / 2,078,520, 224.0 M | 4,077,359 / 2,078,407, 167.9 M |
    | `rest-controller`'s Worker | 1,813,072 / 905,203, 70.0 M | 1,813,092 / 905,255, 60.4 M |
    | its component | 1,877,552 / 926,981, 70.3 M | 1,877,571 / 927,015, 60.2 M |
    | `WebMvcApplication`'s Worker | 2,012,402 / 1,012,667, 90.6 M | 2,011,861 / 1,012,646, 80.1 M |
    | `mvcfn` `-Pspring` | 1,594,629 / 788,406, 73.1 M | 1,594,635 / 788,408, 79.4 M |

    `hello-mvcfn` `-Pspring` (749,754 / 417,438, closed by the fine walk), the lite hello
    world, `hello-servlet` and the eight other closed Java Workers and components of the
    corpus the same bytes, as are its 82 other modules (the Java examples at default and
    `size`, the Workers at `size`, the components, size-report's rows) and ci-spec's cases
    as one program at three levels; the eight Workers' answers under node 24 the same (3 to 15
    requests each). The Boot Worker's compile, pairs started together (three on
    `e4ac09c14`, one on the merged tree; load 8 to 40): its fold 57.0, 88.2, 62.8 -> 49.0,
    56.8, 63.5 s; the process's user CPU 990, 1,107, 1,085, 976 -> 941, 1,140, 1,110, 947
    s; wall 4:06, 5:31, 5:24, 4:04 -> 3:55, 5:11, 5:19, 4:01. Its first `GET /` under node
    24 compiles the same 3,164 functions, 277,521 -> 277,533 B of bodies, 2,126,132 ->
    2,126,392 B of machine code, and `_initialize` the same 566, 1,647,108 -> 1,644,992 B;
    the request's thread CPU (fresh processes in turn, median / least) 220.7 / 196.4 ->
    209.9 / 194.0 ms on `e4ac09c14` (fifteen each), 210.9 / 186.9 -> 214.8 / 194.9 on the
    merged tree (21 each, load 11).
  - Pinned: `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` (`Looked`: a
    method looked up by its name is called through its use alone, `shut` dropped; the
    class whose methods the handler lists leaves the image kept), failing without the
    answers, and declined without the caches emptied.
- **An element read is what its container holds** (2026-12-12). The cell of a container the
  walk cannot name (`writtenSomewhere`) is joined into every element read, and it held "handed
  out", so every read did. A write to what is no container (an element of what is no array, a
  part of what is no cons) writes nothing now, and a `setf` of a place the walk does not model
  writes the cell for an argument that is anything alone. `%stream-target` hands out its
  designator and what the synonym streams' closures answer, and answers "handed out".
  - **Trap: a model's fallback answering anything for arguments it knows fills that cell.**
    Anything reaches a container variable, the write through it lands in the cell, and every
    read is anything: `mvcfn` on Spring had 12,526 places "anything" for 16, a call of
    anything, 492 thousand walks for 313 thousand, and its fold past its budget (declined: the
    module 3,571,152 B for 3,313,693). The roots were `gethash` of what is no table
    (`%unorm-pair` reads its table out of a vector made after the start-up, which holds all
    its elements in one cell, the string beside the table too) and `cadr` ... `sixth` of
    "handed out". `gethash` answers any data for any data and nil for what is no table; a
    part of what was handed out is handed out. The canary is `mvcfn`'s fold under
    `.fold.stats=true` (10 places "anything", 419 thousand walks, 15 s); no unit program
    shows it (one calling `Normalizer.normalize` keeps its 338 functions either way).
- **What the end of the run cuts does not depend on the last walk**: the bodies of the heap's
  closures no walk called were cut under the last walk's `opaque`, so not at all after a walk
  of opaque code (`hello-blobstore`: the server's turn kept its body, 458 B).
- **A call no run makes names nothing** (2026-12-16, `StartupFold.deadCalls`, `BOTH_ARMS`): a
  call of a function (a defun, a local function, an accessor, a type test) one of whose
  arguments never returns in any walk, and an `if`, `when`/`unless` or `case` whose test never
  does, kept the callee's name and the forms after the argument, so a function only they named
  was kept whole (an unreached function kept code names is: "The bound, and what holds the
  reach") -- 315 functions, 41,071 B of code in `spring-boot-webmvc`'s Worker
  (`MessageFormatter.deeplyAppendParameter` behind an element of an array no run fills,
  `BuilderBasedDeserializer`'s unwrapped and external-type paths). The call is its evaluated
  arguments, then the trap; the `if` its test, then the trap; the others' bodies are cut. A
  program cell several copies of which were walked is decided by all of them (`deadArms`
  merges their arms). 499 calls and 141 `if`s there: 7,551,177 / 2,537,127 -> 7,496,358 /
  2,521,796, the answers the same; `rest-controller` 3,001,910 / 1,068,051 -> 2,996,632 /
  1,066,686, `hello-mvcfn-spring` 2,492,043 / 896,090 -> 2,490,847 / 895,647,
  `hello-mvcfn-one-source` 308,470 / 118,568 -> 308,362 / 118,506, the other four Workers the
  same bytes. Pinned: `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage`
  (`joined`, `guarded`).
  **A built-in's call too** (2026-12-18): the call of a built-in function the walk knows to
  be one -- of its own tables of answers, a comparison, `eq`/`eql`, `values`, or
  `StartupBuiltins.same` (an operator it does not know may be a macro) -- is recorded as a
  defun's (`argumentsOf`), and a `dolist` over what never returns cuts its body. Measured on
  93298a9d0 (raw / gzip -9, the fold's joins the same): the hello world 2,346,618 / 886,648 ->
  2,343,678 / 886,559 (120 -> 347 calls no run makes; `Plain.hashCode()`'s `LOGXOR` had named
  `Plain.getAnnotatedOwnerType()%v` and its two methods after an argument that never
  returns), `rest-controller` 2,852,545 / 1,059,920 -> 2,849,472 / 1,058,408, `mvcfn`
  2,449,614 / 923,323 -> 2,446,555 / 921,944, Boot (`mvn package`'s) 7,048,481 / 2,457,756 ->
  7,046,473 / 2,456,434 (501 -> 1,012); the other eight Java Workers and `spring-di` the same
  bytes. Pinned there too: `xored` dropped, `mixed`'s call kept (its argument returns in one
  walk of `mixed`).
- **Unreached functions kept whole are none of the fold's to trap** (measured 2026-12-18 on
  93298a9d0, the hello world: 39 in the module, 9,189 B of code; the o40 artefact
  `tools/kept_whole.py`). 33 are the run time's. The six no form names (`%PRINT-CASED`,
  `%PRINT-CASE-FOLD`, `%PRINT-RADIXED`, `%DECIMAL-TEXT`, `%MAKE-HASH-TABLE-BY-TEST`,
  `%CHARACTER-STREAM-P`) are no heap values: they are `LibraryDefunPruner.SYNTHESIZED_ENTRIES`,
  whose calls the backend's expansion writes after the fold -- in the module the reached
  `%GRAY-READ-SEQUENCE-DISPATCH` calls `%CHARACTER-STREAM-P`, `%PRINT-OBJECT-LEAF` and
  `%POS-INSTANCE` call `%PRINT-CASED` --, so they and what only they name (`%PC-*`, `EQUALP`,
  `%EQUALP-HASH-TABLES`, `%PRINT-IN-BASE`, `FLOAT-PRECISION`) may run. The rest are named by
  reached code the walk models in place (`SEARCH`, `INTEGER-DECODE-FLOAT`, `DIGIT-CHAR`,
  `LIST-LENGTH`, `LOGCOUNT`, `BIT`, the `%JAVA-MONITOR-*` / `%JAVA-CARRIER-*` accessors, the
  predicate `DefaultSingletonBeanRegistry?`) and run. **A run-time function is the backend's
  to name, never the fold's to trap** (`isJavaName`); a Java function no kept code names is
  dropped already. The Java program's three others were named after an argument that never
  returns of a built-in's call: gone with those calls (above).
- **What only the entry names is no kept code's** (2026-12-18, `fold`'s scan). The scan began
  at the entry form too, which the image stands for as for the top-level forms before it
  (`rewrite` drops it): `main` and all it calls stayed forms -- the backend's shaker dropped
  them as functions -- and the globals only they read stayed in the image. Measured on
  93298a9d0 with the built-ins' dead calls (raw / gzip -9; globals kept): the hello world
  2,343,678 / 886,559 -> 2,330,853 / 880,849 (1,570 -> 1,370), `rest-controller` 2,849,472 /
  1,058,408 -> 2,839,743 / 1,052,647, `mvcfn` 2,446,555 / 921,944 -> 2,436,442 / 915,645, Boot
  (`mvn package`'s) 7,046,473 / 2,456,434 -> 7,039,072 / 2,452,283 (12,540 -> 10,626), the
  lite hello world 303,082 / 117,266 -> 297,279 / 113,533, `uploads` -2,545 / -1,815,
  `hello-session` -475 / -454, `hello-blobstore` -356 / -118, `hello-servlet` -217 / -307;
  `hello-config`, `hello-java`, `hello-jdbc` and `spring-di` the same bytes. At the bound (the
  31 held, their calls made by no run: a measurement build) the hello world 1,447,282 /
  563,030 -> 1,326,941 / 505,443 (1,583 -> 480 globals), below every unreached function
  dropped named or not with the entry scanned (1,399,260 / 532,636): this was what kept the
  bound from its rule. Pinned: `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage`
  (`Heap.main(String[])`, `Heap.seldom()` dropped). Both levers on a86bc258c, the Worker's data
  packed: the hello world 1,842,514 / 909,959 -> 1,829,440 / 902,595, `rest-controller`
  2,229,512 / 1,089,084 -> 2,218,271 / 1,080,863, `mvcfn` 1,929,129 / 946,379 -> 1,918,694 /
  940,265, Boot 5,252,178 / 2,513,986 -> 5,245,570 / 2,514,611 (gzip +625: the packed data's
  own), the lite hello world 266,022 / 116,933 -> 261,489 / 113,973, `uploads` -1,802 /
  -1,354, `hello-session` -340 / -359, `hello-servlet` -89 / -257; `hello-blobstore` keeps
  its module of the start-up left either way, and it and `hello-config`, `hello-java`,
  `hello-jdbc`, `spring-di` are the same bytes.
- **Soundness traps found on the Spring Worker** (each a request answering 500 through a
  trap): `%obj-which` answers the index of the first of SEVERAL tag lists, not a test of one;
  a BOA constructor's arguments are slot writes, and a slot's default is its initform, not
  nil; a `return-from` in a lambda exits the block of the code that made it.
- **What anything stands for is handed out** (2026-12-16). A join with anything answered
  anything and left the other side unmarked, where a join with what was handed out hands it
  out. Anything still goes where only what was handed out comes back from -- an element
  written to a container handed out (`writeElement` hands the value out: nothing, for
  anything), code the walk does not see --, so a read there answered "handed out" without an
  instance that had been joined into anything. Found on `spring-proxies`' closed Worker, 500
  on every request an annotated controller maps: `addMatchingMappings` puts `new Match(..)`
  in an `ArrayList` known by its class, whose `add(Object)` other callers hand anything;
  `lookupHandlerMethod`'s `matches.get(0)` answered "handed out" without the `Match`,
  `Match.getHandlerMethod()` was walked for nil alone, and its call of
  `MappingRegistration.getHandlerMethod()` became a call no run makes (the argument never
  returning). Now `join` hands out what meets anything, and so does each place that made
  anything of known values: a variable a loop keeps adding to, the arguments of a call of
  anything or of an object the walk cannot call, a slot read by a computed place or by a name
  an element lacks (each slot's value), a part of a part of a heap list, a heap list past
  100,000 conses, `%obj-new` of a tag no structure has. **Scope of the old error**: a closed
  program whose start-up image was kept, where a value made after the start-up met anything
  (reflection's answers, a computed slot, a call of anything) and was read back from a
  container handed out or from code the walk does not see; a run took the trap only on such
  a path. Measured: the seven one-source Java Workers (servlet, session, mvcfn, uploads,
  blobstore, config, hello-java) the same bytes; by `mvn package`, `rest-controller` (Worker
  2,952,894 / 1,054,748, component 11,775,515 / 2,503,753), `hello-mvcfn-spring` (2,458,121 /
  887,248) and `spring-boot-webmvc` (7,178,073 / 2,444,239) the same bytes, the Workers the
  deployed ones; `spring-proxies`' closed leg of the corpus 3,883,228 /
  1,360,442 -> 3,897,976 / 1,367,378 (22,819 -> 22,944 of 25,497 functions reached, 222 -> 201
  calls no run makes): the code the requests run. Pinned by `FetchSpecE2eTest`'s
  `spring-proxies` (`closed`).
- **A function that may answer its parameter is no type test** (2026-12-14): `isTypeTest`
  took any body of tests and the parameter for one, so a call of `iterator() { return this;
  }` answered `{nil, t}` and what the iterator reached was cut: Jackson's `ArrayIterator`
  (an `Iterator` and its own `Iterable`) trapped on every JSON answer. `typeTestForm` tells
  where the value is the answer (an `if`'s arms, `and`'s last, `or`'s each, a local bound to
  an answer) from a test. Spring Boot's hello world had eleven such methods (`self()`,
  `normalized()`, `asMap()`, `%http-reactor-source`): -42 B; the other Spring Workers'
  IR the same but the clock their start-up read. Nor is a function answering what
  `%obj-which` finds among several lists: which one it is, told where it is called
  (`Defun.search`). Pinned:
  `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` (`Once`; `held()`).
- **A write through the container standing for a place is a write into each** (2026-12-12).
  The container of a place with no receivers behind it stands for every container of the
  place: a value of more than eight of one place holds it, and a walk for a class makes it.
  A write through it reached that one alone, so a read through a container the walk kept
  apart missed it and its test became a trap: nine holders' arrays in one array, one
  written through that, read back from the first -- 500 for a JDK's answer. `stored` writes
  each container of the place, and one the walk comes to later starts with what was
  written so (`madeAt`); handing the one out hands out what each holds. `hold`, `key` and
  `tail` stay what a container is MADE with: a fresh one is no other. A structure's
  instances had this already (`writeHanded` writes each instance handed out,
  `handedWrites` seeds a later one), and the closures of one form (`capture` ties the walk
  for any of them to each scope that makes one). The Spring Workers keep their reach and
  their sizes: four null checks of `BigDecimal` on what `divideAndRemainder` answers throw
  again where they trapped (an array of that place is handed out, so each may hold
  anything). `mvcfn` 3,301,632 / 1,198,712 -> 3,301,629 / 1,198,707: those four, and three
  checks of a constructor list decided -- the walk of `Class.getConstructors()` for any
  class is not made a second time, after `ArrayList` passed its limit ("Not taken: an
  instance already known" below) --, so a fix can also decide more.
  `uploads-one-source` 381,258 / 156,160 -> 381,339 / 156,192 (a null check and a
  dispatcher's last arm of `MessageFormat.format` kept); the other Java Workers and the
  size report's 39 outputs the same bytes. `@EnableWebMvc`'s compile on the JVM the same
  (the fold 19.1 -> 19.2 s); by the binary 123-135 -> 128-146 s over five pairs run side by
  side, four slower and one faster, the fold's own 20.5-23.3 -> 21.7-23.4 s: the spread of
  one binary is as wide as the difference.
- **What bounds the reach is the model, not its limits (measured 2026-12-10, Spring's hello
  world: 15,764 of 19,510 functions reached)**. Unchanged (15,762-15,764) with every limit
  raised -- instances a value keeps 24 -> 96, elements 128 -> 100,000, contexts 64 -> 512 a
  function and 600,000 -> 4,000,000 in all, the receivers naming an instance 2 -> 3, containers a
  place 8 -> 32 -- at up to 10x the fold's time; and with `array-element-type`,
  `%class-designator`, `%simple-array-p` (764 + 71 + 71 calls the walk does not model) taken as
  readers. `HelloMvcfn.main()` is reached through `Method.invoke` of a method the walk cannot
  name (the reflective members' closures); held unreached by hand it is 15,317 functions and
  -65 KB, and with `createBean` held too 14,753: the reach is many chains, not one. The chain
  that reaches bean creation from a request: `FrameworkServlet.processRequest` ->
  `publishRequestHandledEvent` -> `multicastEvent` -> `getApplicationListeners` ->
  `CachedListenerRetriever.getApplicationListeners()` -> `getBean(String, Class)` ->
  `getSingleton` -> the `ObjectFactory` -> `createBean`; a run never takes it because
  `applicationListenerBeans` is empty and nothing adds to it, and the walk answers `{nil, t}`
  to `HashSet.isEmpty()` of every set, the heap's included (a count is a number; a write through
  a receiver known by its class is a write to every instance of the class). What would cut it is
  a fact of another kind: what a heap container holds exactly while no reached code writes THAT
  container -- its count, a lookup by a known key. **Overturned for the floods (2026-12-18)**:
  at full reach a raised limit hides behind the other floods, but with the 31 held
  `BODY_BUDGET` 65,536 -> 131,072 alone stops `process` (11,051 -> 5,788) -- the wild walk
  past a function's walks ("What floods is the walk past a function's walks", below).
- `java.beans`, `CachedIntrospectionResults`, `PropertyEditorRegistrySupport`, the property
  editors and `BeanWrapperImpl` (62 of 68, 16 of 16, 22 of 31, 115 of 123, 26 of 28 functions
  reached) are bean creation's.
- **Measured 2026-12-11** (the hello world, 19,694 functions, 15,850 reached before). Every
  unknown receiver is a value handed out, none is "anything" (327,711 calls at 3,745 pairs of
  callee and caller). With the handed-out instances marked: 15,535 reached, 5,963 tails cut for
  5,616, 3,598 functions dropped for 3,287, 331 thousand walks for 345 thousand, and the
  listener chain above is cut (the heap's `applicationListenerBeans` reads empty: the
  `List.addAll%v` of a handed-out receiver in `MultiValueMapAdapter.addAll` wrote every
  `LinkedHashSet` through `AbstractCollection.addAll`). No gain, each alone: a class existing
  only once a walk obtains an instance of it (15,839); a heap object, or a new instance, never
  reading what is written by its class -- unsound, an upper bound: the same functions reached;
  each instance handed out where a value holds more than 24 of a class, in place of the class
  (the fold past its budget); `array-element-type` a reader (again); the limits again under
  this model (96 instances of a class in a value: 15,508; 1,024 elements: 15,535, the fold
  16 -> 23 s).
- **What is handed out** (2026-12-11, counted where an instance is first marked): 8,813
  instances of 1,126 classes; with the 31 functions below held unreached 2,624, of them 492
  `java.lang.Class`, 65 `Method`, 46 `Constructor`. By cause 2,097 of the 2,624 are a known
  value joined into a place already handed out, 331 a value past what it keeps, 194 an
  operand of `array-element-type`; by the function walked `%java-record-array` 373 (enum
  constants, as elements of the arrays recorded), `%java-monitor` 228 (64 each of
  `ConcurrentReferenceHashMap.Segment`, `AtomicInteger`, `ReferenceQueue`),
  `%java-array-class` 194, `Class.isAssignableFrom(Class)` 192 and `%class-object` 94 (class
  objects), `ConcurrentHashMap.Walk.advance` 146 (nodes), `ArrayList.add(Object)` 137.
- **The bound, and what holds the reach** (re-measured 2026-12-15, the hello world of 16,071
  functions, 13,671 reached): 31 functions held unreached by hand (`.fold.held`) leave 5,637
  reached. **Two of them a run enters** (measured 2026-12-19: "The bound held what a run
  enters", below), so this bound and the counts against it hold `LogFactory.getLog` of a new
  name; the table is of that base. Each opened alone, the other 30 held:
  25 add at most 169; six flood, each to `main` or `createBean`:

  | opened | reached | what reaches the rest (`.fold.edges`) |
  | --- | --- | --- |
  | none | 5,637 | |
  | `%jdk-methods` | 7,419 | `LogFactory.createFactory` -> `Constructor.made` -> `Constructor.jdkAll`: the class asked is not known; 6,772 of 5,398 on 2026-12-17, the use numbers of the findable classes' constructors (below: what the constructor tables are reached through) |
  | `supportsEvent(ConfigurableBeanFactory,String,ResolvableType)` | 11,881 | the bean name is handed out: every iteration of a `LinkedHashMap` answers handed out (below; stopped 2026-12-17) |
  | `AttributeMethods.canLoad` | 11,890 | `AnnotationUtils.invokeAnnotationMethod` -> `Method.invoked` -> a closure of `%class-members%placed%rest`, any member of any class: `main` |
  | `AggregatesCollector.doWithAnnotations` | 12,020 | a closure of `%class-members%placed%rest`: `main` |
  | `MergedAnnotationFinder.process` | 12,029 | `AnnotationTypeMappings.getCache` -> `ConcurrentHashMap.computeIfAbsent` -> `Function.apply(Object)%v` of every function handed out |
  | `%class-constructor%placed%make` | 12,405 | `LogFactory.newFactory` -> `createFactory` -> `Class.forName(name)` of any name; 5,453 of 5,398 on 2026-12-17: no flood (below) |

  The bound (2026-12-15; raw / gzip -9 against 2,671,438 / 972,128): every function unreached
  with the 31 held dropped, named or not, 1,578,380 / 583,077 (-41% / -40%); with only the six
  held (6,474 reached) 1,815,954 / 665,425 (-32%). So the module moves only when all six are
  stopped; what had kept the bound from its rule was the entry form ("What only the entry
  names is no kept code's", above). An entry opened reaches `main` or `createBean`, so its count moves by tens
  with which values pass a limit: only the count with none opened, and an entry's equal to
  it, say anything.
- **What keeps the AOP proxy factories reached where no bean is proxied**: the CGLIB branch of
  `DefaultAopProxyFactory.createAopProxy` (`ObjenesisCglibAopProxy`, `CglibAopProxy`'s callbacks,
  `SpringObjenesis` and its instantiators, `PlatformDescription`; 97 functions past
  `Class.isSynthetic()` on 2026-12-17), through `ProxyFactory.getProxy(ClassLoader)` from two
  callers, `AbstractAutoProxyCreator.createProxy` and `ContextAnnotationAutowireCandidateResolver.
  buildLazyResolutionProxy(..,boolean)`. Measured 2026-12-21 on cea1199e1 (`spring-boot-webmvc`'s
  Worker by the CLI as the pom's `worker` execution, `SOURCE_DATE_EPOCH` set; raw / gzip -9; held
  with `.fold.held.dead`):

  | held | module | reached of 54,914 |
  | --- | --- | --- |
  | none | 5,012,012 / 2,458,085 | 46,422 |
  | both callers | 4,990,710 / 2,449,373 (-21,302 / -8,712: -0.43% / -0.35%) | |
  | `createProxy` | 5,009,220 / 2,456,860 (-2,792 / -1,225) | |
  | `buildLazyResolutionProxy` | 5,010,279 / 2,457,249 (-1,733 / -836) | |
  | the six entries of the table above | 4,375,978 / 2,177,536 | 39,206 |
  | the six and both callers | 4,352,753 / 2,168,372 (-23,225 / -9,164) | 38,971 |

  **Neither is a decision the walk can make while the closures of `%class-members%placed%rest`
  and `refresh` are reached** (`.fold.why`, `.fold.why-handed`; the same answers with the six
  held, where the AspectJ creators and `afterPropertiesSet`'s call are gone):
  - `wrapIfNecessary` .. `findCandidateAdvisors` are walked for any instance of the creator
    classes, never for the heap's creator alone. `InfrastructureAdvisorAutoProxyCreator.new()`
    is called by the AOT definition's instance supplier, a closure of
    `%class-members%placed%rest` and `%class-constructor%placed%make` (the two AspectJ creators,
    none in the heap, by the last alone), and `refresh` -- reached from `main` (a closure of
    `%class-members%placed%rest`), from `FrameworkServlet.configureAndRefreshWebApplicationContext`
    and from `AbstractRefreshableConfigApplicationContext.afterPropertiesSet` -- registers the
    new ones as post-processors.
  - `findAdvisorBeans` answers `any ArrayList` for the heap's helper too: its
    `cachedAdvisorBeanNames` is the start-up's empty array, but a closure of
    `%class-members%placed%rest` writes the helper into an instance handed out, which hands it
    out, so it holds the array a walk of the handed-out helpers writes there.
  - `isLazy` is walked for any, handed-out and new descriptors and answers `{nil, t}`. Nil would
    take `AnnotationUtils.findAnnotation(annotationType, Lazy.class)` decided through
    `MergedAnnotations`, whose walk three of the six are; a `Lazy` exists (`@Lazy` on
    `WebMvcConfigurationSupport.mvcPreFlightRequestHandler` and on Boot's task executor bean).
  So a new list kept apart and the annotation tables' kinds decide nothing here (a heap
  vector's length is answered already, `heapLengths`; the helper's field holds more) until the
  closures of `%class-members%placed%rest`, creation and the servlet's `refresh` are shut ("The
  four gates of the rest-controller Worker"), and are worth the callers' -0.43% at most. Not
  pursued.
- **Why every iteration of a `LinkedHashMap` answered handed out** (2026-12-15; stopped
  2026-12-17). `%hash`, `%equals` and `%string` are walked for more receivers than one
  function keeps apart (124, 123 and 162 of 64), so `LinkedHashMap$Order` is walked for its
  class. That `any Order` joined a place already handed out, and was handed out with it,
  the class whole (`handOutClass`): the keys of the run time's identity table
  (`%java-identity-number`: one key handed out, then every key put after it was), and the
  object parameter of `%java-identity-string`, walked once for every name while its first
  argument was the name. `Iterator.next()%v`, walked with anything, then called
  `Order.next()` for any `Order`, whose write of `ahead` is every `Order`'s: each iteration
  answered every key. Now a key put in a table of the heap stays apart until a walk reads
  the table's keys (`maphash`) or the table is handed out (`StartupFold.putKey`,
  `keysRead`), and `%java-identity-string` takes its object first; either alone leaves it
  flooding. The hello world, the 31 held: all held 5,425 -> 5,398 functions,
  `supportsEvent` opened 10,904 -> 5,398 (stopped), `canLoad`, `doWithAnnotations` and
  `process` within 60 of before; at full reach (`SOURCE_DATE_EPOCH` set) the hello world
  2,458,121 / 887,260 -> 2,458,083 / 887,260, `rest-controller` 2,952,894 / 1,054,760 ->
  2,952,891 / 1,054,763, `mvcfn` 2,537,319 / 913,926 -> 2,537,312 / 913,354,
  `spring-boot-webmvc` (`mvn package`'s Worker) 7,178,073 / 2,444,251 -> 7,177,494 /
  2,443,566, the other Java Workers the same raw bytes or fewer (gzip -33 to +6: the
  argument order). Pinned:
  `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` (`kept`: an array's text
  hands it out, then its element's text and identity and those of a mark the program keeps
  to itself are taken). Deployed so (2026-12-17, `mvn package` of each pom, wrangler
  4.173.1): `rest-controller` 2,889.51 KiB / gzip 1,044.88, `hello-mvcfn-spring` 2,406.28 /
  878.54; `/` 200 and `/nope` 404 from the public addresses. With the boxed constants once
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A constant
  once"; `mvn package` on integration 4f042c60f): `rest-controller` 2,941,070 / 1,054,210,
  `hello-mvcfn-spring` 2,448,268 / 887,611, deployed so (2026-12-17, wrangler 4.173.1:
  2,877.99 KiB / gzip 1,045.79, 2,396.73 / 878.14; the same answers). With the bodies the
  same but for their callees merged, a boxed constant no citation and classes kept apart
  (below; `mvn package` on integration 8c05e5e98): `rest-controller` 2,930,516 / 1,055,543 (gzip +1,333), `hello-mvcfn-spring`
  2,419,231 / 876,838, deployed so (2026-12-17, wrangler 4.173.1: 2,867.58 KiB / gzip
  1,045.98, 2,368.26 / 870.27; the same answers). The tables
  `%java-monitor` and `%java-record-array` keep are keyed the same way.
- **What `canLoad`, `doWithAnnotations` and `process` flood through** (2026-12-17, the
  hello world with `supportsEvent` stopped: 10,920, 11,041 and 11,043 functions opened alone,
  5,398 all held). Each reaches `main` and `createBean` through `Method.invoked` of a method
  handed out (`AnnotationUtils.invokeAnnotationMethod`, `ReflectionUtils.invokeMethod`) -> a
  closure of `%class-members%placed%rest`: with all 31 held, `java.lang.Class` and
  `java.lang.reflect.Method` are handed out WHOLE already (`.fold.why-handed`):
  - `Class`: `%array-of%placed`, walked for any `Class`, reads `Class.interfaces`: `readAll`
    joins 2,818 frozen arrays, past what a value keeps (handed out), with the containers reached
    code wrote there, handed out with what they hold -- `any java.lang.Class`. No lever below
    moves it: the frozen containers of one slot of many instances want a value of their own.
  - `Method`: the container standing for every container of `%java-arraycopy`'s `SUBSEQ`
    holds what the walk for no receiver copies (what was handed out), so each copy's `any
    Method` joined into it was handed out. With that place apart (below), a parameter's join:
    `Arrays.order(Object,Object,Comparator)` walked for nil takes what was handed out from one
    caller and `any Method` from another.
  - `HelloMvcfn`'s own class object fed to a parameter holding what was handed out
    (`DisposableBeanAdapter.inferDestroyMethodsIfNecessary`): not with all 31 held.
- **What is kept apart beside what was handed out** (kept 2026-12-17 with the place summary and
  `ARRAY-ELEMENT-TYPE` a reader: the three together stop `canLoad` and `doWithAnnotations`, any
  two of them neither).
  - Classes kept apart: a value is "handed out, or any instance of these classes"
    (`Value.handedOr`: an `AnyOf` of a class none of whose instances was handed out). An
    instance known apart is handed out as before (rejected below). Rules it rests on, each a
    trap: a container handed out hands out what is put in it from then on (`writeMade`,
    `writeElement`, `puthash`, a heap cons), as code the walk does not see must still find what
    a join no longer hands out; an element, a part, a call of a value handed out is what was
    handed out alone (an instance kept apart beside it is no container, no list, no function);
    `owned`, `refine` and `testValue` take the instances kept apart one by one; the class
    stands for each of its instances, so one known apart joined with it is not handed out
    (`stoodFor`, 2026-12-23: joined twice, a value was not what it was joined once, and what a
    walk made again joined was handed out one by one -- Boot's Worker -1,622 / -1,942 B, four
    other Spring Workers the same bytes, `mvcfn`'s joins -4%; `spread` dropped).
  - The place summary: a walk for no receiver in particular (`Ctx.EMPTY`) makes one more
    container of its place (`Ctx.WILD`), not the one standing for every container of it, and
    that one takes what was handed out or anything only once a walk reads the part (`toPlace`,
    `partOf`): a summary no walk reads hands nothing out.
  - `ARRAY-ELEMENT-TYPE`: what was handed out, its array not handed out (748 calls in the
    hello world).
  - The hello world, the 31 held 5,345: `canLoad` 5,449, `doWithAnnotations` 5,352 (stopped),
    `process` 11,051 (`main` through `Function.apply(Object)%v` of a closure `main` made,
    `AnnotationTypeMappings.getCache` -> `computeIfAbsent`; `createBean` through
    `invokeAnnotationMethod` -> a JDK proxy's `ObjectFactoryDelegatingInvocationHandler`).
    Without `ARRAY-ELEMENT-TYPE` 10,891 and 11,040.
  - Joins at full reach: the hello world 65.8 M -> 111.2 M (classes apart alone 106.8 M, the
    place summary alone 65.6 M), `rest-controller` 53.0 M -> 133.0 M, `mvcfn` 60.3 M -> 75.1 M,
    Spring Boot 163.3 M -> 169.7 M of 200 M (classes apart alone 159.4 M).
  - Modules (`SOURCE_DATE_EPOCH` set, raw / gzip -9, on the tree with a boxed constant no
    citation): the hello world 2,424,367 / 876,487 -> 2,423,365 / 876,245, `rest-controller`
    2,940,060 / 1,054,052 -> 2,939,790 / 1,053,998, `mvcfn` 2,526,826 / 913,805 -> 2,526,246 /
    913,705, Spring Boot 7,157,037 / 2,442,909 -> 7,156,079 / 2,443,725 (gzip +816),
    `hello-session` 291,938 / 113,641 -> 290,517 / 113,069, `uploads` 362,845 / 141,167 ->
    356,882 / 139,315; the other Java Workers and `spring-di` the same bytes. The hello world's
    first request against the tree before both (node 24, five fresh processes each, in turn):
    process CPU 0.41-0.48 -> 0.43-0.51 s, `GET /` 112-184 -> 112-132 ms, the spread of either.
  - **Two growths of a lever alone, found**: `ARRAY-ELEMENT-TYPE` alone grew `mvcfn` 666 B --
    the shaker counted a boxed fixnum as a citation of a dead literal
    ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A constant
    `ref.i31` boxes at once is no citation"); since, -108 B. The place summary alone grew
    `rest-controller` 1,685 B, 17 `clear()`s: one more `Consumer$$Lambda` instance made a value
    of them in `ImmutableCollections.ListN.get(int)` pass what a value keeps, widened to the
    class, and joined with what was handed out it handed the class out whole
    (`.fold.why-handed`), so the walk of `Consumer.accept(Object)%v` for what was handed out
    called every consumer with what was handed out -- `DefaultListableBeanFactory.
    destroySingletons()`'s `Set::clear` among them, then `Set.clear()%v`. Classes kept apart
    keep that class beside what was handed out: the three go in together.
  - Rejected forms: every instance kept apart one by one (390,532 -> 1,045,492 walks, the
    fold's time twice; Spring Boot past its budget, its image declined, the Worker 7,178,073 ->
    7,478,740 B); kept apart in the cells of containers and slots only, a parameter or a
    variable joining as before (Boot 168.0 M joins): `Class` and `Method` stay whole with the
    31 held, like the classes alone without the place summary (`Method` through
    `%java-arraycopy`'s place, written while handed out).
  - Pinned: `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` (`typed`, `pinned`,
    `spread`, each failing without its lever).
- **What `process` floods through, with the three** (2026-12-17, the hello world, the other 30
  held: `process` opened 11,051, all held 5,345). One path: held by hand as well,
  `AnnotationUtils.invokeAnnotationMethod` leaves 5,702 and `Method.invoked` 5,719, `main` and
  `createBean` unreached either way (the `computeIfAbsent` and JDK-proxy paths named before are
  past it). `invokeAnnotationMethod` is walked for what was handed out as its `Method`
  (`.fold.why`), so `Method.invoked` reads every handed-out `Method`'s `found` and calls each
  invoker of `%class-members%placed%rest`. The `Method`s are handed out one by one
  (`.fold.why-handed`) where a heap `ConcurrentReferenceHashMap$Segment`'s `findInChain(..)`
  joins them, as its key, with a key handed out (some 2,700 calls from `doTask` and
  `getReference` of heap segments; the keys come through `Map.get(Object)%v`, `put` and
  `computeIfAbsent`): an instance known apart joined with what was handed out is handed out.
  The keys handed out are `AnnotationsScanner.getDeclaredAnnotations(AnnotatedElement,boolean)`'s,
  walked for an element handed out (41 `get` and 41 `put` of the heap `declaredAnnotationCache`,
  which the `Method`s are asked of too), and `AttributeMethods.forAnnotationType` and
  `StandardRepeatableContainers.getRepeatedAnnotationsMethod` for a class handed out (2
  `computeIfAbsent` each): `java.lang.Class` is handed out whole through `Class.interfaces`
  with all 31 held (`.fold.why-handed`).
- **What floods is the walk past a function's walks, not `Class` whole** (2026-12-18, the hello
  world on e4d29a7e4, the other 30 held; all held 5,345 / 9.3 M joins, `process` opened 11,051 /
  67.3 M, full reach 12,883 / 111.2 M). A function walked for more things than its cap
  (`max(64, 65,536 / its size)`) walks an instance past it for its class and anything else in
  its wild walk -- the one the calls handing it what was handed out share --, where a container
  meets what was handed out and is handed out with what it holds. The hub is
  `RONTOLISP::%JAVA-ARRAYCOPY` (cap 461, 8,296 calls past it with `process` opened): its cap
  alone doubled, `process` 5,784; `BODY_BUDGET` x2 5,788; `CONTEXTS` 512 or `ALL_CONTEXTS`
  4,000,000 alone 11,048 and 11,051.
  - **Kept 2026-12-18: the containers past a function's walks walked apart**
    (`StartupFold.overflow`: a made container or one of the heap -- not a function, not an
    immediate -- past the cap in a walk of their own), with the instances of one place as one
    (below). All held 5,343, `process` 5,687 (22.9 M joins), `canLoad` 5,447,
    `doWithAnnotations` 5,350, the four of steps 1 and 3 opened together 5,699 -- every flood
    known then stopped while the other entries are held --, full reach 12,883
    either way. Alone it grew `mvcfn` 2,520,984 -> 2,521,024 B: four arms the base trapped
    were kept (two `%java-null-unbox` of the phase lambdas of `DefaultLifecycleProcessor`'s
    `startBeans` / `stopBeans`, a `%java-npe` of `evaluate`'s `computeIfAbsent(bec, ..)`
    lambda, the no-receiver arm of `ServerRequest.attribute(String)%v`). **A limit moving,
    not a trap unsound**: `main`, reached through `Method.invoked`, is walked for what
    reflection hands it, which kept two more classes apart where the base handed them out
    (`any ResolvableType`, `any Constructor`): 11 walks for 9, each making its own `Routing`
    and lambdas; the mapper of `Optional.map` walked for the `Optional` that
    `Optional.ofNullable`'s wild walk makes then holds 25 `Function` lambdas for 21, past
    `OBJECTS`, and their class -- every `Function` lambda -- is applied to what was handed
    out. Each arm stays unreached by a run: the phase is a boxed `int` map key, `bec` a key
    the map refuses null for. Found by tracing where a class is widened (the walk, the
    parameter fed, each instance's place and receivers; a measurement build). Every key past
    the cap so (immediates and functions too): full reach 12,850 (110.0 M joins), the hello
    world -1,500 / -194 B, `mvcfn` +69 B (`getResourceByPath(String)` reached for the two
    `XmlWebApplicationContext`s `FrameworkServlet` makes), unexplained.
  - `Class` whole was not it: with `java.lang.Class` and `Method` never handed out whole (a
    measurement build, unsound), `process` 11,105.
  - Measured, not kept (all held / `process`): the heap's vectors one slot of a class holds past
    what a value keeps as one container (`Class.interfaces` 2,273,
    `ConcurrentReferenceHashMap$Segment.references` 352; written into each, each into it;
    measurement builds) 5,256 / 11,063, full reach 12,889 -- the heap maps'
    lookups answer what they hold (162 walks of `Segment.getReference`, `findInChain` and the
    like answering handed out, then none), and `Class` is whole through `ArrayList.toArray()`'s
    container standing for its place, met with what was handed out in `%equals`'s wild walk.
    With it, kept apart beside what was handed out: instances 5,107 / 10,962 (full reach past
    the budget), the places of containers too 5,107 / 10,956 (42.2 M joins all held), functions
    too 5,107 / 10,969, and nil walked apart per caller 5,072 / 10,965; a callee walked apart for
    each set of parameters handed what was handed out 5,091 / 11,060 (full reach 12,844, 139.3 M
    joins). Alone, receivers naming an instance 3: 5,382 / 11,095. None moves `process`: its
    flood is the wild walks, not a join.
- **The objects of lambdas of one place as one, before their class** (kept 2026-12-18,
  `StartupFold.Place`). Past `OBJECTS` instances, a value holds for each place that made two
  or more of them, whose structure is one slot holding a function (a Java lambda's object), the
  one standing for every instance of that place (`Ctx.PLACE`), then widens to classes as
  before; an instance of a place whose standing one the value holds is left out of it (else a
  cell changes back and forth and the fold does not end). A read through it is what any
  instance of the place holds (`PlaceCell`: what each is given is the place's too, once a walk
  reads that), a write through it is a write to each and to each made later (`through`), and
  handed out, so is each, and each made later; it is handed out where it meets what was handed
  out, as an instance is. Why: the class of a lambda's objects is every lambda of its
  interface, and a call through it calls each (the four arms above). Rejected (Boot's fold
  177.0 M joins, 187.7 M with the overflow walk, of 200 M): every place, not only a lambda's
  -- with the overflow walk the hello world 2,414,443 / 875,467, `mvcfn` 2,517,401 / 912,589,
  Boot 202.0 M (past its budget: image declined, the Worker 7,378,560 B), 1.6 M of it writes
  through the standing one into each instance; kept apart beside what was handed out, as a class -- the values handed out gather
  standing ones, `mvcfn` 87.2 M joins for 77.5; widened to its class where it meets what was
  handed out -- Boot 219.7 M, +23 B. Measured (`SOURCE_DATE_EPOCH` set; raw / gzip -9 and
  the fold's joins; the CLI's Worker build, Boot the pom's):

  | module | before | the lambdas of a place | with the overflow walk |
  | --- | --- | --- | --- |
  | `hello-mvcfn-spring` | 2,419,231 / 876,838, 111.2 M | 2,414,250 / 875,351, 110.9 M | 2,414,250 / 875,351, 111.7 M |
  | `rest-controller` | 2,930,516 / 1,055,543, 133.0 M | 2,926,424 / 1,053,277, 132.8 M | 2,926,424 / 1,053,277, 132.7 M |
  | `mvcfn` | 2,520,984 / 913,872, 75.1 M | 2,517,536 / 911,570, 77.3 M | 2,517,536 / 911,566, 78.1 M |
  | `spring-boot-webmvc` | 7,083,991 / 2,443,156, 177.0 M | 7,083,971 / 2,443,024, 175.7 M | 7,083,950 / 2,442,871, 192.3 M |

  The eight other Java Workers and `spring-di` the same bytes. **The overflow walk costs Boot
  16.6 M joins: 7.7 M of its budget left.** Deployed so by `mvn package` on integration
  a055ae150 (2026-12-18, wrangler 4.173.1): `hello-mvcfn-spring` 2,414,250 / 875,351 (2,363.40
  KiB, gzip 868.44), `rest-controller` 2,926,424 / 1,053,277 (2,863.58, gzip 1,044.60); `/`
  200 and `/nope` 404 from the public addresses. Pinned:
  `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` (`unsupplied` for this one,
  `Hidden.secret()` for the overflow walk), each failing without its lever.
- **The bound needs more than step 2** (2026-12-18, the overflow walk, the hello world): step
  2's two held, the other 29 open, 11,323 of 16,012 reached, 2,361,172 / 858,145 B
  (`rest-controller` 2,829,409 / 1,017,926, `mvcfn` 2,463,551 / 892,830); the six held 6,169.
  With the four of steps 1 and 3 open, `supportsEvent` floods again
  (`retrieveApplicationListeners` -> `getType(String)` -> `predictBeanType` ->
  `resolveBeanClass` -> `evaluateBeanDefinitionString` -> SpEL, and `createBean`) when the
  first twelve of the other 25 entries (`getBean(String,Class)%v` ..
  `SmartHttpMessageConverter.write(..)`, in `.fold.held` order) are open, either half of them
  (11,181 and 11,153); the last thirteen open 5,997. Re-measured on 21bbe1c0f (the fold's
  cost levers): step 2's two and the 25 held 5,558; of the twelve opened alone only
  `OrderComparator.compare(Object,Object)` floods (11,090): `getOrder` ->
  `ObjectUtils.toObjectArray`'s message -> `%string` of a JDK proxy -> `Proxy.toString()` ->
  `Proxy.handed` -> `ObjectFactoryDelegatingInvocationHandler.invoke`, its `Method` any, ->
  `Method.invoked` -> `HelloMvcfn.main()`; with it held too and the other 28 open (11,255) the
  same hub through `Proxy.equals` (`ConcurrentHashMap.find` -> `%equals`), and
  `supportsEvent` -> `getType(String)` for a bean name handed out.
- **Why the `Method` a proxy's `toString` hands is any** (2026-12-18 on 93298a9d0, the hello
  world, `OrderComparator.compare` opened alone with the other 26 entries held: 11,090
  reached, 56.0 M joins; `.fold.why`). The proxies are the annotation proxies a request
  makes (`ResponseStatusExceptionResolver` -> `findMergedAnnotation` -> `synthesize` ->
  `SynthesizedMergedAnnotationInvocationHandler.createProxy`; the hello world makes none as
  it starts), so `Proxy.OfObject` is initialized in a request, and
  `Object.class.getDeclaredMethod("toString")` answers `{nil, other, any Constructor, any
  Method, any Field}`: a JDK class not reflected is looked up in `%jdk-named-methods`' text
  (`%class-method%placed`'s last arm, `Method.jdkNamed`: `described`, `split`, `parseInt`),
  which the walk does not read, and the `Method` it makes calls through `%jdk-methods` by a use
  number read off that text. The same lookup in a program's class answers its method
  (`{nil, new Method}`, an arm of `%class-method%placed`). **So step 5 is step 2's root**: a
  JDK class's reflection read off texts. Not taken: the JDK class's methods as arms (the
  lowering's `reflected`), which each program with a proxy class would carry before any flood
  stops (unmeasured); initializing `OfObject` with the first proxy instance, which the hello
  world does not make as it starts.
  **Re-diagnosed 2026-12-18** (the hello world, the same held set): the union was not the
  text's -- `jdkNamed` answers `{nil, new Method}` -- but `Method.named` of the members, as
  `(%class-members o 4)` shared its walk with `(%class-members o 0)` (the keying by
  immediates, above). With that and the readers evaluated, every such lookup answers `{nil,
  new Method}` and the flood stays (11,088 -> 11,072): the `Method`s are handed out where
  `AnnotationsScanner.getDeclaredAnnotations(AnnotatedElement,boolean)` joins them with a
  handed-out element, the class whole where `ConcurrentReferenceHashMap$1.execute` widens past
  what a value keeps, and `main` is walked for a new `HelloMvcfn` -- made by the reflective
  constructor (`BeanUtils.instantiateClass`, `ReflectUtils.newInstance`,
  `ReflectiveConstructorExecutor.execute`, `CollectionFactory.create*` of `any Constructor`)
  and handed out in SpEL's `TypedValue.<init>(Object)` -- through `Method.invoked` of a
  handed-out `Method` (`ObjectFactoryDelegatingInvocationHandler.invoke`'s default arm,
  its handler on every proxy class since `resolveAutowiringValue`'s `newProxyInstance` of
  `any Class`). Measured, not kept: `OfObject` initialized at the start-up's end (a probe:
  its three `Method`s heap objects) 11,088 -> 11,086.
- **No method is entered with nil, and a method's call its receiver's classes refuse is no
  run's** (kept 2026-12-19, `StartupFold.owned`, `call`). What walked `main` in the flood
  above was `main` walked for `this` nil: the invoker closure of `%class-members%placed%rest`
  calls it with the `obj` of `Method.invoked`, which holds nil, and joins the flags of every
  handed-out `Method`, so the `!isStatic && obj == null` refusal is undecided. **The
  invariant, read off the hello world's lowered program** (23,270 calls of a method whose
  first parameter is `this`): 8,399 pass `this`, 8,066 a value through `(or x (%java-npe))`,
  104 an outer instance (`this$N` of `this`; `outerOf` dereferences the one an inner class is
  made with), 1 a new object; the 6,700 bare variables are in `%v` dispatchers (4,830, past
  their test of the class), `%string`, `%equals` and `%hash` (766, past `(if %w ..)` of
  `%obj-which`) and the table closures (1,104), which `Method.invoked` and
  `MethodHandle.Direct.call` reach only past their refusal of null. So `owned` answers the
  instances of the method's class, nil never, and a call whose receiver is then none (a
  value handed out no instance of whose class was; a known object of another class) is a
  call no run makes: its arguments, then the trap, the callee named there no more.
  **Measured, not kept: the NPE raised where the receiver may be nil, the rest walked**
  (2026-12-18):
  the hello world 1,813,260 -> 1,821,038 B. The methods walked only for nil -- `equals`,
  `hashCode`, `toString` of classes no instance of which was handed out, whose calls are the
  arms of `%equals`, `%hash`, `%string`'s search, which the walk does not refine -- had been
  walked to their first field read, the rest a trap; walked no more, their calls stayed, so
  155 were reached but never entered and kept whole with what they call
  (`RfcUriParser.UriRecord.equals(Object)` 48 -> 313 B of code; 86 functions, 55 KB of IR
  text more), and the 277 calls no run makes it lost (347 -> 70) were in those nil walks.
  Trapping the bodies of the unreached ones left the reached ones whole (+2,765 B).
  Measured on 6453749f0 (`SOURCE_DATE_EPOCH` set; raw / gzip -9, the fold's joins; the
  CLI's Worker build, Boot by its pom):

  | module | before | after |
  | --- | --- | --- |
  | `hello-mvcfn-spring` | 1,810,466 / 892,144, 65.9 M | 1,806,824 / 889,860, 62.7 M |
  | `rest-controller` | 2,196,056 / 1,068,566, 63.6 M | 2,191,265 / 1,066,920, 66.8 M |
  | `mvcfn` | 1,896,900 / 930,466, 69.0 M | 1,893,890 / 928,580, 61.0 M |
  | `spring-boot-webmvc` | 5,178,441 / 2,481,133, 139.0 M | 5,169,619 / 2,477,800, 144.5 M |

  The eight other Java Workers and `spring-di` the same bytes; the hello world's first
  request under node 0.45-0.50 s process CPU either way (five each, in turn), its answers
  the same. On integration 1cff49af2 (with the chains over integer keys as tables): the hello
  world 1,789,203 / 887,196 -> 1,785,557 / 884,938, `rest-controller` 2,170,992 / 1,063,164
  -> 2,166,206 / 1,060,700, `mvcfn` 1,875,299 / 925,204 -> 1,872,301 / 923,445. The hello world: 12,724 -> 12,527 functions reached, calls no run makes 347 ->
  271, 3,202 -> 3,399 dropped. Its held sets (the 31): all held
  4,949 -> 4,166, the four of steps 1 and 3 open 5,433 -> 4,783, `OrderComparator.compare`
  open too 10,962 -> 5,064 (stopped), `%jdk-methods` alone 6,525 -> 5,405,
  `%class-constructor%placed%make` alone 5,035 -> 4,250, the two together 12,403 -> 7,294;
  the two held, the other 29 open, 5,658 (round 9: 11,323), 1,354,489 / 696,472 B so held --
  a module no request answers: a run enters `%jdk-methods` ("The bound held what a run
  enters", below).
  Pinned: `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` (`K17.toString()`
  dropped: 70 records make `%string` a search, given the text of what was handed out; either
  half alone keeps it).
- **The bound held what a run enters** (measured 2026-12-19 on 4f77279f7, the hello world,
  full reach 12,527 and 1,785,557 / 884,938 B; measurement builds run under node, `/` and
  `/nope`). A module built with `%jdk-methods` held answers every request 500: the first
  request's `WebAsyncManager.<clinit>` asks `LogFactory.getLog` for a name the start-up did
  not log, and `LogFactoryImpl.newInstance` makes the `Jdk14Logger` through the reflective
  constructor, use 2239 (held alone 5,712 reached, 1,312,604 B). With the other 30 held it
  is a trap after `HttpHeaders.getContentLength()`: `ServletRequestHeadersAdapter.getFirst(String)`
  is entered too. **Step 2's flood was the held logger**: no constructor of an object with
  an instance logger completed (`AbstractApplicationContext`, `SimpleAliasRegistry`,
  `MessageSourceSupport`, `ErrorHandlingServerResponse` -- one each response), nor a class
  initializer with a static one; `%jdk-methods` walked for use 2239 alone, `make` held:
  10,949; with `Jdk14Logger.new(String)` held as well 5,666. **The bound is the other 29
  held** (`held-29.txt` of the o40 artefacts): 5,690 reached, 9.5 M joins, 1,325,246 /
  686,001 B, `/` 200 and `/nope` 404. Each opened alone: `supportsEvent(ConfigurableBeanFactory,String,ResolvableType)`
  11,711 (walked for the heap multicaster with a listener bean name handed out),
  `%class-constructor%placed%make` 7,307, `MergedAnnotationFinder.process` 7,164,
  `OrderComparator.compare` 6,053, `canLoad` 5,824, `StaticApplicationContext.new()` 5,804,
  the other 23 at most 5,697. `make` is not entered by a run (held alone at full reach:
  12,056, 1,774,133 / 882,017, the requests answering); `supportsEvent` held alone at full
  reach 12,523: the floods reach one region, so a module moves only once all are stopped.
- **The use numbers of `%jdk-methods` read exactly: measured, not built** (2026-12-19, the
  same base; measurement builds, `E6`, `E7`, `E8` of the o40 artefacts' `exp-r15.diff`). Each entry's `u`
  read where the walk knows the text (`Method.jdkAll` / `linedAll`, `Constructor.jdkAll` /
  `linedAll`, `jdkNamed` by the names asked or its class's line): at full reach 12,527, no
  function fewer (62.7 -> 56.1 M joins), 1,785,988 / 884,923 (+431 / -15: three tests fewer
  decided, a limit moving). With the readers walked for no class the walk does not know as
  well (unsound) 11,580, as with `%jdk-methods` walked for no use it does not know
  (unsound): 11,576, 1,693,657 / 847,284 (-91,900 / -37,654), the requests answering. Why
  exactness alone moves nothing there: a value of more than `PER_SITE` closures of one form
  holds the form's wild closure (`widened`), into which `lambda` captures every maker's
  variables, so `Method.invoked` of the `Method`s handed out calls `calls0`'s invoker with
  every use of every class whose members a walk read; and at full reach the readers are
  walked for `any java.lang.Class` (`getDeclaredMethods`, `getMethods`, `publicListed`,
  `getDeclaredConstructors`, `constructorTyped`, `declaredTyped`, `getDeclaredMethod`,
  `interfaceMethod`, `publicMethod` all are), whose line is any line. **At the bound it is
  the lever** (the 29 held 5,690 -> 4,571): the any use was what flooded `supportsEvent`
  (opened alone 11,711 -> 4,571, stopped: the walk of `%jdk-methods` for any use hands
  `LinkedHashSet` out whole, `.fold.why-handed`, and with it the copy of the heap's empty
  `applicationListenerBeans`). Left with exact uses, each opened alone: `process` 7,199
  (5,175 with no unknown use), `%class-constructor%placed%make` 5,836 (4,717),
  `OrderComparator.compare` 4,944, `StaticApplicationContext.new()` 4,689, `canLoad` 4,626,
  the other 24 together 4,980; with `process` open `Class.getDeclaredMethods()` is walked
  for `any java.lang.Class` from `AttributeMethods.compute(Class)` and
  `HttpServlet.getAllDeclaredMethods(Class)`, whose any use the wild closure gives every
  invoker. Exact uses and those five held: 4,980 functions, 1,247,404 / 657,341 B
  (-538,153 / -227,597 against full reach), `/` 200 and `/nope` 404.
- **The readers are walked for any class because what reaches them is one: knowing the class
  at the readers is no lever of its own** (measured 2026-12-19 on aaaec44f2, the hello world
  of 16,252 functions: full reach 12,767, 63.6 M joins, 1,774,886 / 882,128 B; `held-29.txt`
  5,932; measurement builds). Exact uses
  (`E6E7E8`) on this tree: the bound 4,819; full reach 12,768 (`Filter.init(FilterConfig)%v`
  more), 50.4 M joins, 1,774,896 / 882,179; `rest-controller` 2,151,107 / 1,058,890 ->
  2,154,216 / 1,058,961 (22 functions fewer reached, four tests fewer decided), `mvcfn`
  1,860,801 / 921,834 -> 1,860,599 / 921,800: not kept alone. With them, the five of
  `five.txt` each opened alone (28 held): `process` 7,377, `make` 6,112,
  `OrderComparator.compare` 5,180, `StaticApplicationContext.new()` 4,937, `canLoad` 5,012;
  the five held and the 24 open 5,222 functions, 1,243,311 / 656,204 B (`/` 200, `/nope`
  404), and one of the five opened so: `process` 12,259, `make` 12,665,
  `OrderComparator.compare` 5,580, `canLoad` 5,415 (the two together 12,223),
  `StaticApplicationContext.new()` 5,397; `process` and `make` held, the 27 open, 12,227. The
  readers walked for the heap's class objects alone (unsound) take `process` to 5,338.
  What hands them any class (`.fold.why` and a trace of the callers handing a wide first
  argument):
  - `process`: `AttributeMethods.compute(Class)`, the method reference `forAnnotationType`
    hands the heap cache's `computeIfAbsent`, walked once for the cache, so its key is every
    caller's -- what was handed out and `{nil, any java.lang.Class}` from
    `AnnotationTypeMapping.<init>` (a meta-annotation's `annotationType()`).
  - `make`: `%class-method%placed` of a class handed out, asked `setLogFactory`; and
    `getMethods()`'s supertypes, read with `%java-line-numbers`, which is no reader of
    `CONSTANT_READERS` (answered as a list of its numbers made at the call: those exact, the
    counts the same).
  - `OrderComparator.compare` with `canLoad`: `%class-method%placed` of a class handed out or
    any (`valueOf`, `shutdown`, `of`, `from`, `close`, ..) and `Constructor.linedAll` of any
    class; the any use then hands `LinkedHashSet` out whole, and the listener-bean chain
    (`supportsEvent` -> `getType(String)` -> SpEL -> `createBean`) opens again.
  - At full reach: bean creation (`ConstructorResolver.autowireConstructor` and
    `determinePreferredConstructors`, `BeanUtils.findDeclaredMethodWithMinimalParameters`),
    `ReflectionUtils.getDeclaredMethods` / `getDeclaredFields`, `Class.publicTyped`,
    `constructorTyped`, and `Class.interfaceMethod` over a heap class's `interfaces`, which a
    read for any class hands out. `main`, `make` and `OrderComparator.compare` are first
    reached through Commons Logging's factory discovery: `getCachedFactory` answers what was
    handed out (the factory the start-up cached is no fact of the walk's),
    `getConfigurationFile` a `Properties` of a file the module does not carry,
    `newStandardFactory` a `new HelloMvcfn`. `createFactory` and `newStandardFactory` held:
    12,768, no hub of its own.
  - **`getClass()` answered any class of every object**: `%java-class-of-tag`'s table
    parameter joins `%classes-by-tag` and the table `%lambda-class-of` makes, and `gethash`
    answers nil beside a key's value, so `Object%class-of%instance` always called
    `%lambda-class-of` and `%class-object` of any number. Measured, kept in the fine walk alone (below): a heap table's
    key answering its value alone while reached code removes none (`REMHASH` and `CLRHASH`
    writing nil to the table, or to what every table holds): `getClass()` of a known
    instance its class object, the bound with exact uses 4,819 -> 4,785; alone at full
    reach the hello world 1,774,842 /
    882,196 (77.4 M joins), `rest-controller` 2,151,155 / 1,058,857 (65.6 M), `mvcfn`
    1,860,844 / 921,863 (77.2 M).
  - Measured, not kept by themselves (in the fine walk up to 128, with four more): the heap's
    class objects kept apart past `OBJECTS` -- all of them, the
    bound's fold past its budget; up to 128, the bound 4,822 (15.9 M joins), `process` 7,417
    (97.4 M).
- **An assignment refines its local** (kept 2026-12-19, `StartupFold.assignedScope`). A
  variable was every value assigned to it, so `X x = null; try { x = f(); } catch (E e) {}`
  read `{nil, f()}` after a try no clause of which runs: Commons Logging's
  `directGetContextClassLoader()` answered `{nil, the application's loader}`, and
  `getCachedFactory(nil)` the start-up's null `nullClassLoaderFactory`, so the factory
  discovery was walked in the first request ("What floods through `make`", below). Now a
  `setq` of a local no closure shares leaves the forms after it in its body reading what was
  assigned (a binding whose writes reach the variable's, as a test's refinement does), and a
  `handler-case` no clause of which runs leaves what follows the scope its protected form
  left. Trap: an `or` past its first form hands what follows no scope a later form left (an
  earlier one may have answered). Measured on aaaec44f2 (raw / gzip -9, the fold's joins; the
  CLI's Worker build, Boot by its pom):

  | module | before | after |
  | --- | --- | --- |
  | `hello-mvcfn-spring` | 1,774,886 / 882,128, 63.6 M | 1,774,195 / 882,034, 65.4 M |
  | `rest-controller` | 2,151,107 / 1,058,890, 71.6 M | 2,150,696 / 1,058,809, 71.8 M |
  | `mvcfn` | 1,860,801 / 921,834, 62.0 M | 1,860,219 / 921,902, 69.5 M |
  | `spring-boot-webmvc` | 5,063,853 / 2,462,290, 141.0 M | 5,062,493 / 2,461,869, 140.7 M |

  `uploads` 315,311 / 136,850 -> 315,086 / 136,759, the lite hello world 258,563 / 113,525
  -> 258,480 / 113,483, `hello-blobstore` gzip -2; `hello-servlet`, `hello-session`,
  `hello-config`, `hello-java`, `hello-jdbc` and `spring-di` the same bytes. On integration
  5d7dada0f (o33's tables since aaaec44f2) every module the same bytes as above but Boot's,
  5,060,479 / 2,461,661 -> 5,059,043 / 2,462,004 (gzip +343). The bound (the five of
  `five.txt` held, exact uses) 5,222 -> 5,207. Pinned:
  `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` (`settled` dropped: a try
  whose clause takes nothing it throws; `untried` kept: a clause may run before the
  assignment).
- **What a cast lets through is nil or its type** (kept 2026-12-20, `StartupFold.eitherScope`).
  A Java cast is `(let ((%t v)) (if (or (null %t) (T? %t)) %t (%cast-refused ..)))`, and an
  `or` that passes refined no variable, so a cast answered what it was given:
  `AbstractHandlerMethodAdapter.handle`'s `(HandlerMethod) handler` answered what was handed
  out. Now the arm of an `or` that passes, or of an `and` that does not, each of whose forms
  tells of one variable alone, holds what passes one of them; a form telling of another
  variable or of none leaves the scope as it was. Measured on c350e8240 (`SOURCE_DATE_EPOCH`
  set; raw / gzip -9, the fold's joins; the CLI's Worker build, Boot the pom's `worker`
  execution by the CLI):

  | module | before | after |
  | --- | --- | --- |
  | `hello-mvcfn-spring` | 1,771,951 / 880,982, 79.5 M | 1,771,015 / 880,468, 68.2 M |
  | `rest-controller` | 2,149,592 / 1,057,530, 70.8 M | 2,147,380 / 1,057,169, 72.9 M |
  | `mvcfn` | 1,856,585 / 921,078, 61.8 M | 1,855,494 / 920,250, 74.9 M |
  | `spring-boot-webmvc` | 5,052,923 / 2,458,689, 114.4 M | 5,048,953 / 2,459,404, 112.4 M |
  | `spring-proxies` (closed, the corpus's leg) | 2,832,002 / 1,374,287 | 2,688,050 / 1,308,304 |

  `spring-proxies`' fold had a call of anything, which it has no more: 23,084 -> 22,051 of
  26,106 functions reached, 87.1 -> 62.6 M joins. The lite hello world 258,248 / 113,377 ->
  258,215 / 113,386; the other Java Workers and `spring-di` the same bytes, as are the 31
  Java examples at default and size and size-report's 40 rows. Pinned:
  `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` (`castAway` dropped, failing
  without it: a test of a class the cast's type excludes; `castKept` kept: nil passes a cast).
  Deployed by `mvn package` on integration 6c23446b2 (the bytes above; wrangler 4.176.0):
  `hello-mvcfn-spring` 1,735.24 KiB / gzip 869.68, `rest-controller` 2,102.80 / 1,045.92,
  `spring-boot-webmvc` 4,936.48 / 2,428.67; `/` 200 and `/nope` 404 from each public address,
  the Boot Worker's README requests as written.
- **What a method is given is null or of its parameter's type** (kept 2026-12-20,
  `StartupFold.declare`, `ofDeclared`). A Java method's name spells its parameters' erasures;
  a call is walked with each argument less what its parameter cannot be: of what was handed
  out a `String` is nil or a string, a class those of its classes with an instance handed
  out, an interface a test is of what passes it. Not told: `Object`, an array, a class whose
  values are no structure (the boxes, the builders), an exception, a name whose parameters
  are not its function's (captured variables). It rests on the type being true: the language
  tests a value where it is cast, a JDK's bridge method what it hands on, and a value read
  through a type argument is trusted ([java-frontend.md](java-frontend.md), "j78"); one an
  unchecked cast polluted can meet a trap where a JDK throws (`doc/*/java/deviations.md`).
  Checked 2026-12-20 by an interpreter testing every argument of such a call
  (`tools/ParameterCheck.java` of the o40 artefacts): Boot's whole start-up, 2,159,364
  strings and 1,442,100 instances, none of another type; the java-spec corpus (its shared
  programs and the standalone ones), 542,254 and 322,785, none but what a Common Lisp program
  hands the Java it loads (a list where a `List` is taken). **So it needs every caller to be
  Java's or the run time's**, which a Java entry form gives: a program Common Lisp enters is
  declined (`no Java entry form`, pinned beside). Measured on d9b7e36c3, with the next bullet's
  fix (`SOURCE_DATE_EPOCH` set; raw / gzip -9, the fold's joins; the CLI's Worker build, Boot
  the pom's `worker` execution by the CLI):

  | module | before | after |
  | --- | --- | --- |
  | `hello-mvcfn-spring` | 1,771,015 / 880,468, 68.2 M | 1,766,123 / 879,151, 60.9 M |
  | `rest-controller` | 2,149,146 / 1,058,064, 73.8 M | 2,145,791 / 1,057,159, 67.9 M |
  | `mvcfn` | 1,855,494 / 920,250, 74.9 M | 1,850,491 / 917,360, 70.8 M |
  | `spring-boot-webmvc` | 5,048,953 / 2,459,404, 112.4 M | 5,040,937 / 2,456,277, 179.0 M |
  | `spring-proxies` (closed, the corpus's leg) | 2,688,050 / 1,308,304, 62.6 M | 2,686,039 / 1,307,406, 70.0 M |
  | `hello-servlet` | 222,013 / 95,609 | 220,202 / 94,779 |
  | `hello-session` | 262,841 / 112,685 | 258,249 / 110,969 |

  `uploads` -39 / -40, `hello-blobstore` -18 / -6, the lite hello world -9 / 0; the other
  Java Workers, `spring-di`, the 31 Java examples at default and size and size-report's 40
  rows the same bytes. **It leaves Boot 21 M joins of its 200 M budget**: past it the image is
  declined and the module some 360 KB larger. Pinned:
  `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` (`wordTold`, `binTold`,
  `markTold` dropped, failing without it; `lentKept`, `noneKept`, `anyKept` kept).
  Deployed by `mvn package` on integration 901f634e4 (the bytes above; wrangler 4.176.0):
  `hello-mvcfn-spring` 1,730.46 KiB / gzip 867.33, `rest-controller` 2,101.25 / 1,045.99,
  `spring-boot-webmvc` 4,928.65 / 2,423.91; `/` 200 and `/nope` 404 from each public address, the Boot
  Worker's README requests as written.
- **A copy of what may be a string is a string** (2026-12-20, `StartupFold.sequence`). `subseq`,
  `copy-seq`, `coerce`, `reverse`, `remove` and their like of a value that is not a string alone
  -- nil or a string, what was handed out, a vector's elements joined -- answered the sequence
  made at the call and never data, and a string predicate of a made sequence is false. So
  `Matcher.group()` (`(subseq (svref st 0) s e)`) `instanceof String` was decided false, a trap
  in a closed module; and once a parameter declared a `String` takes strings alone, every method
  given one was walked with null. Such a call answers data too, beside the sequence made of what
  else it was given, and one naming its result's type (`coerce`, `concatenate`, `map`, `merge`)
  does unless it names a list or a vector. **Trap: a model answering a kind of value that leaves
  out what a run returns is harmless until something narrows by kind.** Found by reading what
  `ofDeclared` drops, not by a test: the corpus's interpreter check passes, as the values there
  are strings. With the fix, where the walk ends no parameter declared a `String` is left without
  one (Boot, `rest-controller`, `hello-servlet`, `hello-session`, `uploads`); the 65 others
  Boot's leaves with nothing are annotations the program makes none of and reflective calls.
  Without it Boot was 5,027,331 B: 13,606 of the bytes the type first saved were code a run
  takes. Pinned beside (`matchKept`, dropped before either; `matchedKept`).
- **Where a request's JSON type is lost** (measured 2026-12-20 on c350e8240, Spring Boot's
  Worker; `.fold.why`, `.fold.why-handed`). `lookupHandlerMethod` answers the heap's
  `HandlerMethod`s, but they are handed out: with every value of a heap
  `ConcurrentHashMap` (`ConcurrentHashMap.Walk.<init>` of a new `EntryWalk` joins their
  tables past what a value keeps -- the singletons' registry, the other handler mappings and
  the `DispatcherServlet` among them, so the handlers those mappings answer are what was
  handed out, and `DispatcherServlet`'s handler joins them), in an `ArrayList.Each.next()`, and
  their class whole in `Proxy.equals(Object)` (the `new Object[] { other }` it hands any
  proxy's handler); the `MethodParameter`s in `InjectionPoint.equals(Object)`. So the
  parameter `HandlerMethodArgumentResolverComposite.resolveArgument` and
  `RequestResponseBodyMethodProcessor.resolveArgument` are given, the `ResolvableType` of
  `AbstractJacksonHttpMessageConverter.read`, the class of `TypeFactory._fromClass` and the
  `JavaType` of `ObjectReader._prefetchRootDeserializer` are what was handed out (with a
  cast's arm refined, `invokeHandlerMethod` is given `{nil, any HandlerMethod, handed
  InvocableHandlerMethod}`, the parameter still what was handed out). A type known there
  meets three more joins: `HandlerMethodArgumentResolver.resolveArgument(..)%v`
  is walked once per resolver, every caller's parameter; `TypeFactory._fromClass` and the
  deserializer factories once per receiver, every caller's class (the error page's map
  writes values of any class); `SimpleDeserializers._find` (`JavaTimeInitializer`'s
  deserializers) looks a `ClassKey` up in a heap `HashMap` by the hash of a class's name, a
  string the start-up computed.
- **A held function stays named** (2026-12-20): `.fold.held` leaves its callers' calls made,
  and a function kept code names is kept whole with what it names, reached or not. With
  Jackson's five dispatchers held (the `%v` of `ValueDeserializer.deserialize` of two and of three
  arguments, of `ValueSerializer.serialize` and of the two `createContextual`), Boot's Worker reaches 2,580
  functions fewer, and 1,648 of them stay with 234,621 B of code: 5,052,923 / 2,458,689 ->
  5,049,743 / 2,461,732. With `.fold.held.dead=true` their calls are made by no run and the
  module is the bound's: 4,716,154 / 2,324,973 (-336,769 / -133,716).
- **What holds Boot's reach** (measured 2026-12-20 on 25a3c0d85; `exp-r7.diff` of the o40
  artefacts, whose switches are named here; bytes are of whole functions of the base module).
  The example's twelve README requests, counted in an instrumented module (`tools/cover.py`),
  enter 6,943 functions, 966,645 B of 3,507,850 B of code; reached and never entered
  2,126,824 B, Jackson's 410,478 of them.
  - **26 functions only the start-up runs** (`boot-held-26.txt`: `main`, `refresh`,
    `createBean`, SpEL, the configuration's binding, ..; no request enters one) held: 46,503
    -> 39,722 reached, 446,299 B, Jackson's 8,417 -> 7,938: they are not what reaches
    Jackson. Each is reached from a few places; the first (`.fold.first`, the walks that led
    to a function's first one): a request's `String` handed out (`MediaType.parseMediaType`
    -> `ConcurrentHashMap.find` -> `%equals` of anything; the declared type stops it); then
    `%hash` and `%equals` of data sharing the walk for what was handed out; Commons Logging's
    discovery, as Boot's heap has two application loaders; `Class.getMethod("isVirtual")` of
    logback's `LoggingEvent`, whose class's line `%java-line-numbers` reads (a list, no
    answer of a call of constants), so `%class-members` answers every class's; the listener
    beans' names (`supportsEvent` -> `getType` of any name).
  - **With the 26 held, the items of any `ArrayList`** (19 readers) hold most of the rest:
    read through the class they are every list's, past what a value keeps, all handed out.
    Dropped there (`X1F`, unsound: 1,322 functions the requests enter are then unreached)
    33,692 reached.
  - **No set of the switches stops it at full reach** (measured with the declared types as first
    written, before a copy of a string was one: some 130 functions too few): with them, a walk for
    data apart from the one for what was handed out (`D1`), parameters called on keying the
    walks (`K1`), a string the start-up computed known by its characters (`S1`), a walk for
    each text of a `String` parameter (`K2`) and every heap map's lookup of known keys
    answered by the interpreter (`X15`, unsound) 45,430 reached; with `X1`, the dispatch
    objects kept apart (`X5`) and the handler's bean unwalked (`X10`) too, 45,430. The heap's
    instances of a class in a value past what it keeps as one group from then on (`DG`)
    46,348, with the 26 held 39,692 as without it. 200 instances and 1,000 elements a value:
    past 700 M joins either way.
  - Of one kind with the declared types, not built: a value read through a type argument
    told its type where it is read (`G1`, marks of the lowering), 91 functions fewer for
    10 M joins.
- **What floods through `make`: the first request's factory discovery** (measured
  2026-12-19 on aaaec44f2, the hello world, exact uses; measurement builds). The five
  held 5,222 reached; `make` opened 12,665; `make` opened
  and `LogFactory.newFactory`, `newStandardFactory`, `createFactory` held 5,140: the flood is
  the discovery `getFactory()` walks where a run takes the factory the start-up cached
  (`WebAsyncManager.<clinit>` in the first request -> `SimpleAsyncTaskExecutor` ->
  `ConcurrencyThrottleSupport.<init>` -> `LogFactory.getLog(Class)`). Two facts a run has
  that the walk had not: the context loader is the application's (the assignment above),
  and `factories.get(loader)` answers the cached factory -- the walk's `Hashtable.find`
  answers `{nil, any Hashtable$Slot}`: the key's identity number (a gethash of an `eq`
  table keyed by a heap object is any number), `length` of the table's array and `rem` are
  any number, and a slot's `value` is joined with every write through any `Slot`.
  `getCachedFactory` answered by the start-up's interpreter (unsound, a measurement): 12,665
  without the assignment lever, 5,087 with it -- `make` stopped. The walk's own lookup made
  exact (`X20` the identity number of a heap object the start-up numbered, its number; `X21`
  `length` of a heap simple vector; `X22` integer arithmetic of known integers evaluated):
  `find` answers the table's slot and `get` the cached `LogFactoryImpl` -- in the first walk
  only. `Hashtable.put` of another heap table (`LogFactoryImpl`'s, keyed by a name the walk
  does not know) writes `value`, and its `grow()` `next`, through `any Hashtable$Slot` (its
  slots, more than `OBJECTS`, widened to their class), which every heap slot's read reads
  (`byClass`): `make` opened 12,632. What the lookup needs is the instances a value widens
  from one container of the heap standing for those alone, so that a write through them
  reaches them and not every instance of the class. `X22` also triples the joins (the bound
  8.6 -> 26.9 M, `make` opened 161 M): a loop counting known integers walks every round.
- **Measured, not levers** (2026-12-19, round 13, the same base): the class of what was
  handed out (in the bound 198 structures have an instance handed out, 79 whole,
  `java.lang.Class` among them: their tags are past what a value keeps); the exceptions of
  the forms run whatever the heap holds (`ambient`, anything: every `handler-case` takes it;
  left out, unsound, the bound 5,222 -> 5,217, full reach the same 12,767); `PER_SITE` 32
  (the bound the same, `make` opened 12,661); every lookup of a map with arguments the heap
  holds answered by the start-up's interpreter (unsound: 93 of 4,325 lookups in the bound
  have such arguments, `process` and `make` opened the same); exact uses with the gethash
  of a heap table's key (`E6E7E8X14`) at full reach, the hello world +68 B.
- **What `process` is handed** (the same base, `process` opened 12,259): `process`'s
  `annotation` is what was handed out, and so is what `AnnotationTypeMappings.forAnnotationType`
  and `AnnotationTypeMapping.<init>` are given. `AnnotationsScanner.getDeclaredAnnotations`
  of a heap class answered what was handed out: every heap `ConcurrentReferenceHashMap`'s
  `get` answers one union, as `Segment.doTask`'s `entries` lambda, made for each of the 16
  segments a hash the walk does not know picks, is past `PER_SITE` and stands as the form's
  wild closure, which captures every segment of every map (`SoftEntryReference`s read
  through it are handed out). With the lookups answered exactly (unsound) those of heap
  classes answer `{nil, the cached array}`, and `process`'s annotation is still handed out:
  the annotations of the `Method`s a run makes, which no cache holds.
- **The heap's objects of one array as its group, before their class** (kept 2026-12-19,
  `StartupFold.Group`, `groupHeap`). Before the walk, the heap's instances of one structure
  are grouped: those one vector of the heap holds and those their slots of that structure
  hold, to the end (a union over the frozen heap; a group is two or more). Past `OBJECTS`, a
  value holds the group for two or more of its members (after the standing ones of lambdas'
  places, before the classes), and a member beside its group is the group. A read through it
  is what any member holds (`groupAll`, kept by each member's `GroupCell`); a write through it
  is its own cell (`through`), which each member's read reads -- not `byClass`, which every
  instance of the class reads. Rules it rests on, each a trap: a group is no member of a
  group, the same as a member only (`mayBeSame`); a member handed out holds what was written
  through its group (`handOutInstance`), and a write through a group with a member handed out
  is a handed instance's (`handedAll`); the groups are made before the first `Ref`, which
  knows its group from then on. Why: `Hashtable.put` of `LogFactoryImpl.instances` (more
  slots than `OBJECTS`) wrote `value` and `next` through `any Hashtable$Slot`, which the one
  slot of `LogFactory.factories` read. **Trap: a group's members are in the order the heap is
  walked** (2026-12-20). They were in an identity map's, which is the run's: `groupAll` and a
  group's hand-out make each member's `Ref` in that order, so its id, the order of a value's
  elements, the walks a call makes and the queue's order (by the item's id) changed from one
  build to the next, and so did a decision where a function's walks pass its cap -- Spring
  Boot's Worker with a cast's arm refined (above) was two modules three call indices apart,
  and without it its joins went from 114,371,528 to 114,380,494. Since, two builds walk
  alike (1,212,252 walks, 112,351,551 joins) into one module. No unit program shows it:
  `StartupImageTest`'s heap program applied twice gave the same forms either way.
- **A table's lookup by an object the start-up numbered, exact** (kept 2026-12-19, with the
  groups): `%java-identity-number` of an object the start-up numbered answers its number
  (`identityNumbers`: that function alone names its table, writes it only for an object it
  holds none of, and nothing removes one), `length` of a simple vector of the heap its length
  (`heapLengths`: no fill pointer, not adjustable, so `adjust-array` answers another;
  [adjustable-arrays.md](adjustable-arrays.md)), `rem` of known integers its value
  (`remainders`). `+` stays unevaluated (`X22`, measured: a loop counting known
  integers walks every round, the joins tripled). So `Hashtable.get` of `factories` by the
  application's loader answers the cached `LogFactoryImpl` alone, and the first request's
  factory discovery is not walked.
- **A structure's constructor the run time writes out as a function makes its instance where
  it is called** (kept 2026-12-19, `StartupFold.builds`). `%java-carrier-new` is a `defun` of
  one `%obj-new` beside its `defstruct`: walked as a function, `%obj-new` wrote the join of its
  arguments into every slot. Such a call is the structure's construction (`construct`), at its
  place and receivers, each slot its parameter or its default -- refused where the body is
  anything else. What it gives since a monitor has no record (2027-01-02, without -> with):
  `hello-mvcfn-spring`'s Worker 407,693 / 281,025 -> 407,593 / 280,891, `rest-controller`'s
  1,118,458 / 691,395 -> 1,118,431 / 691,314, ten lite Workers the same bytes.
  Measured on 689a812f2 (`SOURCE_DATE_EPOCH` set; raw / gzip -9, the fold's joins; the CLI's
  Worker build, Boot by `mvn package`), the three together. Apart they grow a module: the
  groups alone the hello world 413 B; the lookups alone `rest-controller` 911 B, and with the
  groups 909 B, its post-fold program 39 functions and 23 KB of text smaller but its arity
  ladders' ids moved (`_dispatch_*` +2,174 B):

  | module | before | after |
  | --- | --- | --- |
  | `hello-mvcfn-spring` | 1,774,195 / 882,034, 65.4 M | 1,772,691 / 881,246, 71.2 M |
  | `rest-controller` | 2,150,696 / 1,058,809, 71.8 M | 2,150,659 / 1,057,767, 61.7 M |
  | `mvcfn` | 1,860,219 / 921,902, 69.5 M | 1,856,911 / 921,187, 55.1 M |
  | `spring-boot-webmvc` | 5,059,043 / 2,462,004 | 5,053,042 / 2,458,733, 122.6 M |

  `hello-servlet` -226 / -83, `hello-session` -265 / -100, `uploads` -228 / -77,
  `hello-blobstore` -235 / -107, the lite hello world -232 / -106 (the constructors');
  `hello-config`, `hello-java`, `hello-jdbc` and `spring-di` the same bytes. The hello
  world's first request under node 0.44-0.46 -> 0.43-0.46 s process CPU (five each, in turn),
  `/` 200, `/nope` 404. The bound (exact uses, `five.txt` held; measurement builds):
  5,207 -> 5,080; `make` opened 12,649 -> 5,084,
  stopped (the groups alone 12,641, the lookups alone 12,632); `StaticApplicationContext.new()`
  opened no flood. Pinned: `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage`
  (`grouped` dropped, `groupKept` kept; `numbered`, `sized`, `remmed` dropped and their `Kept`
  twins kept; no `InterruptedException` made by a request that starts a thread nothing
  interrupts).
- **What `process` floods through, round 14** (the bound above, `process` opened 12,229):
  `ResponseStatusExceptionResolver.doResolveException(.., ex)` is walked with `ex` handed out
  (what a request's handler throws is anything), so `findMergedAnnotation(ex.getClass(),
  ResponseStatus.class)` scans the group of the heap's 2,273 class objects; and every
  `ConcurrentReferenceHashMap.get`, of the heap's maps and of those a request makes, answers
  what was handed out: each `Segment` is handed out in `%java-monitor`, where `construct`
  writes the monitor record's `object` into the slot's `all` cell, which every monitored
  object meets what was handed out in, and `SoftEntryReference` whole in `getSegmentForHash`
  of any map. Measured, not levers (`process` opened): the elements of a heap vector read
  at an index the walk does not know as their group whatever their count (`G2`: 12,230, its
  joins 63.9 -> 54.0 M); a hand-out of a join into a cell no walk read yet deferred to its
  first read (`H1`, an upper bound: the cells read by no `read` not audited) 12,225; `X14`
  12,229 (the bound 5,046).
- **What `process` floods through, round 15** (closed since for the hello world by the fine walk,
  below; 65103fedb, the hello world, exact uses, the
  other four of `five.txt` held: `process` opened 12,229, the four held 5,080; measurement
  builds of `exp-r15.diff` of the o40 artefacts). `process` is entered through
  `ResponseStatusExceptionResolver.doResolveException` alone: held as well, 4,541. Each link
  below was found with the ones before it made exact by a measurement switch, `process`
  still flooding:
  1. **The exception** (`X30`, unsound: `ex` taken as any `NoHandlerFoundException`, what
     `/nope` throws): 12,229. Without it `ex` is the 55-57 exception classes thrown
     anywhere in the bound (`THROWN` raised to 1,000 with the `ambient` left out: 55, the
     bound 5,075) and handed out once the flood starts: what is thrown anywhere passes
     `ELEMENTS` (128 classes) during the flood. `ambient` is anything: the `:report`
     closure of `%java-throwable`, handed to the unknown `:report`, is walked as called
     with anything and calls every describer.
  2. **Its class** (`X14`): `getClass()` of the known exception the group of the heap's
     class objects; with it the class (12,229).
  3. **The cache** (`X15`, unsound: a heap map's lookup of heap arguments answered by the
     start-up's interpreter): `declaredAnnotationCache.get` of that class answered every
     cached annotation array; with it nil (12,204).
  4. **The class's annotations**: `Class.getDeclaredAnnotations()` of any known class
     answered those of every class, its arm of `%class-annotations%placed` read off a text
     the walk did not evaluate. Landed: the readers of a class's place (above). With 1-4
     12,201; with it alone 12,223. Left: an arm reading a JDK class's line
     (`%java-jdk-annotations` of a literal) is one walk for every line -- a text keys no
     walk, and the line's positions are sums (`+`) the walk leaves numbers --, so such a
     class answers the annotations of every such line.
  5. **The scanner's recursion**: `AnnotationsScanner.processClassHierarchy(context, ..,
     source, ..)` is a static method walked once per `context`, its first argument, which
     each class of the hierarchy shares: `source` joins every class scanned and what was
     handed out, so `process` is handed the annotations of what was handed out. Next: a
     static method's walks keyed by an argument a test of the body decides by
     (`hasPlainJavaAnnotationsOnly(source)`), or that recursion's classes apart.
  With the readers of a class's place, `OrderComparator.compare` and `canLoad` opened
  together 12,196, alone 5,454 and 5,094 (round 14: 12,195, 5,456 and 5,243). Measured, not
  kept: the run time's pure string functions evaluated as the readers are, every argument a
  text or an immediate (`%java-starts-with`, `-ends-with`, `-string-equals-ignore-case`,
  `-index-of`, `-index-of-char`, `-last-index-of`, `-string-hash`, `-text-at`): the bound
  5,038 -> 5,026, `process` opened 12,223 -> 12,221, the hello world at full reach +1,377 B
  (79.5 -> 68.1 M joins). A class's name is a string the start-up computed, no text
  (`LispString.sourceLiteral`), so `hasPlainJavaAnnotationsOnly`'s `startsWith("java.")`
  stays undecided either way. Nor `+` and `-` of known integers evaluated where no loop of
  the walk is under way (`X40`; `%class-modifiers%placed`'s `(- number 1)`): the bound 5,037,
  `process` opened 12,229, the hello world -8 / +66 B (80.6 M joins).
- **The fold's cost** (measured 2026-12-18 on 5c67a90d2, a measurement build; hello world /
  Spring Boot's Worker): 111.7 M joins in 554,224 walks / 192.3 M in 1,513,157.
  `.fold.stats=true` prints the joins by function ("the most joins", a walk's own).
  - By kind, M: the same value 47.7 / 86.5, nothing joined 24.2 / 32.6, joined to nothing
    7.7 / 18.3, one element held 16.3 / 13.2, with what was handed out 5.5 / 20.1, with
    anything 2.2 / 4.3, a union that is a side 3.5 / 6.9, a new value 4.6 / 10.4: the first
    three, 71% of each, answer without reading an element -- a join not made by a walk not
    made is the lever, not a cheaper join.
  - By place: 81% / 77% are a call's, per walk entered -- each parameter fed, what it throws
    raised, its answer joined -- in `called`'s loop over the first argument's elements and
    `funcall`'s over the functions.
  - By walk: 95% / 92% in walks made again, 50% / 45% (56.0 M / 87.1 M) in walks again that
    changed nothing, woken by: an answer grown 22.0 / 26.4, what a callee throws 18.3 / 13.8,
    a callee's first answer 9.0 / 2.6, a cell 5.2 / 38.8 (Boot: 28.3 of it `construct`'s write
    of a slot of an instance known by its class, which every instance's slot read reads),
    the rest 1.5 / 5.4.
  - By function: the hello world's `%jdk-methods` and its seven parts 50.5 M (45%: some
    33,000 joins a walk, 2,100 walks, woken by the callees of its arms); Boot's dispatchers
    `Function.apply(Object)%v`, `Supplier.get()%v`, `Consumer.accept(Object)%v` 36.7 M (19%,
    99,000 walks, 96% of them changing nothing), `%equals` 10.4 M.
  - **Kept: two walks not made again** (`wakeThrown`, `Item.discards`). What a callee throws
    changed, its answer not: a caller that throws anything already (`Value.TOP`), whose last
    walk handed out what it raised, with no handler-case of its own and not a root, is not
    walked again where what the callee throws now is classes handed out whole -- its walk
    would end as it ended. A caller dropping a call's answer (a form before a body's last)
    that one walk alone answers (one element of the first argument, one function) is walked
    again when that walk first returns or what it throws changes, not as its answer grows.
    Joins: hello world 111.7 -> 88.2 M, `rest-controller` 132.7 -> 110.3, `mvcfn` 78.1 ->
    70.4, Boot 192.3 -> 172.4 (7.7 M of its budget left -> 27.6 M); every module the same
    bytes (the three Spring Workers, `mvcfn`, the eight Java Workers, `spring-di`). **Trap**:
    a walk reads what it registers no reader for (a class past `NEWS`, a class handed out
    whole: `called`, `construct`, `apart`), which a walk not made again takes up at its next:
    Boot made 484,290 contexts for 484,169, the module the same bytes. Pinned:
    `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` (`lateCaught` without
    `catches`, `afterWait` without the first answer's wake).
- **The order of the walks** (2026-12-23). Of those waiting the least walked goes first, then
  the deepest; a call handing a walk something new has it made at once while it was made under
  four times (`AT_ONCE`), after that it waits its turn. Deepest first and every call at once, as
  before, what many calls feed (`%jdk-methods`, `%equals`, the dispatchers) was walked as each
  of them came and woke its callers each time. Base and this on one tree (raw / gzip -9), the
  eight Workers' answers the same, the two hello Workers without Spring and 92 corpus programs,
  `ci-spec.yaml`'s among them, the same bytes:

  | module | joins, M | before | after |
  | --- | --- | --- | --- |
  | `hello-mvcfn-spring` | 6.8 -> 3.5 | 743,387 / 415,923 | the same bytes |
  | `mvcfn` | 79.3 -> 28.3 | 1,558,213 / 783,162 | 1,557,973 / 783,082 |
  | `rest-controller` | 61.0 -> 40.4 | 1,764,683 / 890,130 | 1,763,610 / 888,880 |
  | its `WebMvcApplication` | 80.0 -> 39.5 | 1,969,852 / 1,005,137 | 1,968,963 / 1,004,903 |
  | `spring-boot-rest-client` | 170.6 -> 83.0 | 3,987,340 / 2,056,656 | 3,987,522 / 2,056,722 |
  | `spring-boot-webmvc` | 162.7 -> 80.4 | 3,897,466 / 2,020,170 | 3,895,978 / 2,018,220 |
  | `rest-controller` component | 61.1 -> 37.0 | 1,839,333 / 920,915 | 1,839,198 / 920,935 |
  | `spring-boot-webmvc` component | 165.1 -> 83.8 | 4,024,430 / 2,057,884 | 4,023,197 / 2,058,494 |

  - The walk's own thread, s of CPU, medians of three pairs started together (load 40-75;
    `mvcfn` one, at 140): `mvcfn` 45.2 -> 23.2, `rest-controller` 28.4 -> 24.6, Boot's Worker
    70.6 -> 43.9; the fold's wall 31.1 -> 27.9 s and 81.6 -> 53.2; Boot's whole compile
    1,182 -> 1,142 s of CPU. `rest-controller` gains least: made in breadth, more classes come
    to `NEWS` instances, each a context of its own (203 -> 240 thousand). The fine walk given
    up beside costs its thread more there, 8.0 -> 11.9 s: 10 M joins are more walks. No first
    request told apart (Boot's, node 24, medians of 25 fresh processes in turn: 213.6 and
    221.1 ms of thread CPU, 238.7 and 232.7 of wall).
  - **An order moves bytes, either way**: it decides which instances and contexts are the ones
    kept apart where a limit is met. Of the orders measured on every module each grew one. This
    one: the rest client's Worker 182 B, `ServletParametersMap`'s `clear`, `put` and `remove`
    reached for three methods of `Constructor`. `AT_ONCE` 2: that Worker -622 B, but the
    components of Boot +2,258 and `rest-controller` +534. On fewer modules: 3 and 8, that
    Worker +2,363 and +3,546; with the containers not taken above ("What an answer costs"), no
    call at once `rest-controller` +1,467 B, first in first out +923 and `mvcfn` 49.0 M joins,
    every call at once Boot 127.4 M.
  - No less is found: every walk made once more at the end (`mvcfn`, a measurement build), 193
    find something new, with the order before 129 -- an `ArrayList` past `NEWS` made as its
    class for most, and 12 where the instance known is kept.
- **The fold walks faster without another answer** (2026-12-21, `spring-boot-webmvc` component
  `-Drontolisp.startup-image=true` `.debug=true`, `SOURCE_DATE_EPOCH=1767225600`, base
  `12182a6cd` as `base.jar` against this tree, 2 alternating runs each): fold
  `61,326`/`64,772` -> `51,121`/`51,249` ms (-16.6 / 20.9% each, mean -18.8%); whole compile
  CPU `601.1`/`617.2` -> `557.8`/`579.7` s, wall `260.3`/`271.7` -> `240.6`/`251.7` s;
  start-up `22,109`/`20,758` -> `21,645`/`21,369` ms. Module raw / gzip -9 both
  5,154,353 / 2,496,636 (sha256 `08224d34...`); all four Spring Workers and the 33-program
  java-spec corpus byte-identical raw / gzip -9. The walks' answers are the same; joins/walks
  moved from 183,121,541 / 1,406,178 to 183,126,419 / 1,406,212 (+0.003%). What the walk
  repeats no longer:
  - `StartupFold.Prepared` resolves the program and maps each original form to its copy
    (`sources`, `resolvedOf`) once per `Image`, on the calling thread before the fine and
    full threads (`Image.prepared()`); both read the same forms and maps, written by neither.
    The maps are sized by a cons-count pass and filled with two stacks.
  - `evalDataCons`/`call` resolve a name in one `NameMap` lookup (`Target` over `OP_KINDS`
    and `call`'s callables); `Defun` keeps `intrinsic`/`constantReader`/`classQuestion`/
    `streamTarget` and caches `builds`; `passesTest` caches null as `UNKNOWN_PASSES`; `Scope`
    keeps `nameHash`; `values` makes an exact-size `ArrayList` (mixed `List` implementations
    cost `blocked` 1.5k samples); `calledEach` skips `textsOf` where unmarked; `Readers`
    keeps its four last items; `ItemSet`/`ItemMap` hash by the element id's cached `hash`,
    `ItemMap` allocating at its first `put`; `indexTexts` walks an array stack of conses only
    and makes its alias map at the first aliased `let`.
  - `widened` copies `kept` only where a step replaces or removes, skips the sort where
    nothing is replaced (`ordered`), counts in the filter loop and inserts `OTHER_EL` in id
    order; marks whole classes on `Struct.wholeIn`, makes `placesAsOne` only for an
    empty-context `Made`, skips the marking loop when none of three elements is present, and
    reads `El.elStruct` as `classOf`. `join` tries a singleton either side, `handedJoin`
    hands out without arrays where no class stays apart, `union` copies a disjoint range.
    Pinned: `StartupImageTest`, `JavaSpecE2eTest`, `FetchSpecE2eTest#javaHttpServer`.
- **A new instance known by its class is no other instance** (kept 2026-12-18, `construct`).
  Past `NEWS` instances of a class, and for an exception always, `construct` makes one known
  by its class (`AnyOf`), and wrote what it is made with to the cell a write through any
  instance of the class writes (`byClass`), which each instance's own read reads: every lambda
  made past `NEWS` was in the function slot of every lambda object of its interface, so the
  dispatcher's walk of each object called it with that object's arguments and was walked
  again for each one made (Boot: 84,884 walks woken, 28.3 M joins of walks changing nothing).
  The new instance is read only through a value naming its class (`readAll`, of `all`, which
  every write to an instance of the class reaches) or, handed out, with its class whole
  (`readHanded` reads `readAll` then): only `all` is written now. On the tree with the two
  walks above: Boot 172.4 -> 139.0 M joins (61.0 M of its budget left), 7,072,109 / 2,438,097
  -> 7,072,106 / 2,438,091 B (one test more decided, seven tails more cut; traced, three
  decisions of the base are no more and six are new: which values pass a limit moved); the
  hello world, `rest-controller`, `mvcfn` 0.0 - 0.1 M fewer, and they, the eight Java Workers
  and `spring-di` the same bytes.
  Pinned: `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` (`rarely` dropped:
  the lambda the start-up made calls what it holds, not the last of 601 made past `NEWS`
  that calls `rarely` for its argument; `viaAny` kept: called through the array of all).
- **A class object a run makes later is known before** (2026-12-12). A Java program of 64
  class objects or more makes each where it first asks (`JavaLowering.lazyObjects`:
  `%class-object`, `Class.made`), all by one place of the code, so the walk held one made
  after the start-up as any class and walked every arm of the tables over them.
  `StartupImage.Image.classObjects` has the interpreter make each object the start-up did not
  (`(%class-object place)` for every empty place from 1), tells the fold the vector and those
  places (`StartupFold.filledAsAsked`), and puts back what the start-up left once the walk
  has run -- before the kept globals are scanned and the image written: kept, the objects
  are +48,193 / +26,470 B of the hello world's image. In the walk a read of the vector at a
  place answers its object, and nil too where a run finds it empty; the function that fills
  it (the one function `%class-object` names) is walked for what it reaches and answers the
  vector's object at its place, at a place the walk does not hold any `Class`, and its write
  is dropped. The hello world knows 1,699 objects so (`rest-controller` 1,727, `mvcfn` 1,834,
  `@EnableWebMvc` 2,115, the lite one 166): `%class-object` answers the heap's object alone
  at each of its 879 literal places, `%class-constructor` is walked for 15 class objects and
  `any java.lang.Class`.
  - **Invariants, said at `Class.made` too**: it writes `%class-objects` alone, each call at
    its place; reads nothing else a run changes (`%class-names`, `%class-tests`,
    `%class-constants` are written where the program starts); hands the object to nothing but
    its caller; every field of `java.lang.Class` is final. A making that does not end, or a
    program without the two functions, leaves the walk as it was.
  - **Trap**: the maker's own instance for some calls and the heap's object for others is
    unsound -- an object of the heap and one made after it are never the same to the walk.
  - Not taken: `(%class-is x place)` of the place's own object answers `{nil, t}` (the read
    may be nil); the object in hand says the place is filled, so it is `t`. Unmeasured.
- **Keeping more objects apart moves which values pass a limit** (2026-12-12): with the class
  objects known `mvcfn` reaches 16,309 functions for 16,277 (the hello world 15,476 for
  15,477, `rest-controller` 18,236 both), its module still smaller. The 32: `clear()` of 27
  collection views and three `putAll`/`addAll`, called by consumers walked with anything.
  `AnnotationTypeMappings.<init>` is walked for each class object now and makes a consumer
  in each walk; 25 of that one place pass `OBJECTS` in a parameter of `List.forEach` already
  handed out, are widened to `Consumer$$Lambda`, and the class is handed out whole
  (`handOutClass`). On `mvcfn` 678 classes are widened so somewhere and 828 handed out whole
  (873 before). What would keep it: the instances of one place as one before their class,
  as the containers of one place are (`PER_SITE`).
- **Rejected: the vectors a slot of many instances holds as one container** (2026-12-12).
  `Class.interfaces` read of any `Class` joins 2,818 arrays of the heap, past what a value
  keeps, and hands each out with its class objects (so does
  `ConcurrentReferenceHashMap$Segment.references`, 352). One made container standing for
  them: 6,583 -> 6,560 with the 31 held, the hello world -1 function, `mvcfn` -10, the walks
  up to +3%. Not worth it: every rule for a made container rests on its never being the
  heap's.
- **Not taken: an instance already known kept where its class passed its limit**
  (2026-12-12). A walk made again after its class has 512 instances (`NEWS`) makes the class
  where it made an instance before, so what it answers is handed out: `Class.getConstructors()`
  for any class fills an `ArrayList` instance at 264 made and the class at 512. Asking for the
  known instance first: the reach the same, the hello world -9 B (gzip +9), `rest-controller`
  -12 (+88), `mvcfn` -21 (+15), the lite one the same bytes. Again with the walks' new order
  (2026-12-23): `spring-boot-rest-client`'s Worker +3,414 B, 1,242 more slots in its table.
- **What the constructor tables are reached through** (re-measured 2026-12-17, the hello
  world, the other 30 of the 31 held: all held 5,398). `%class-constructor%placed%make`
  opened alone 5,453: no flood. `LogFactory.getFactory()` still walks `newFactory` with any
  name (`ResourceTable.search` answers a number the walk does not hold, so
  `commons-logging.properties` may be there and its entry any string), but
  `Class.forName` of any name answers the 7 classes the metadata makes findable
  (`%class-named`'s chain), so only their constructors' arms are walked, with
  `LogFactoryImpl.discoverLogImplementation` (20): the cache hit `getFactory` takes in a run
  is no fact of the walk's. `%jdk-methods` opened alone 6,772 (1,087 of it its own tables):
  `Constructor.linedAll` of those 7 classes reads their entries off
  `%class-members%placed`'s text (`%java-text-line`, `%java-line-field`), which the walk
  answers `{nil, other}`, so `owned(module)` is undecided and every use number any. At full
  reach (12,890) neither is that: both are walked for `any java.lang.Class` (bean creation
  reached from step 3's floods: `ConstructorResolver`, `BeanUtils.instantiateClass`, SpEL's
  `ReflectiveConstructorResolver`), so neither moves a module before those stop. Held
  together at full reach: 11,293.
- **Measured, not kept: a call of constants evaluated where the program is compiled**
  (2026-12-17).
  A call of a defun every argument of which is an immediate or a text (16 combinations at
  most) is evaluated by the start-up's interpreter (`Run.evaluates`, a step budget), its
  answer the walk's -- an immediate, a simple string as its text, a vector or a list made at
  the call -- and the callee walked all the same for what it reaches. Evaluable: the
  function and all it may call assign only their own variables, write only a container they
  made, read a global only where its cell is one immediate (read through the cell, so a
  write walks the caller again), compare by identity only with an immediate literal, and
  call a listed pure built-in. Traps it found:
  - **A signalling call's arguments run before it signals**: the scan first let any
    argument of `error` / `%java-throw` through (no run reaches it where the evaluation
    answered); an evaluation that then signalled had filled the lambda classes' table, made at
    its first use then, in the interpreter's heap, and the image held it
    (the hello world's image +1,403 characters, `mvcfn`'s +1,529). Every path is scanned
    now, and an evaluation that changes a global's binding answers nothing, the binding
    restored.
  - A string with a fill pointer (`%java-sb-new`'s buffer) is no text: answered as one, the
    caller's `vector-push-extend` wrote it.
  - The program's own `search` (the compile path's `CL:SEARCH`: `funcall` of `:key` /
    `:test`, `do`, `eql` of two elements) is not evaluable, so neither is
    `%java-split-text`, and `linedAll`'s use numbers stay any number: `%jdk-methods` opened
    alone 6,772 -> 6,763.
  At full reach (`SOURCE_DATE_EPOCH` set, raw / gzip -9): the hello world 2,458,083 / 887,260
  -> 2,457,312 / 886,868 (12,890 -> 12,857 reached), `rest-controller` 2,952,891 / 1,054,763
  -> 2,952,449 / 1,054,686, `mvcfn` 2,537,312 / 913,354 -> 2,537,913 / 913,932: the exact
  member lines keep more `WeekFields$Computed` instances apart, past what a value keeps, so
  `getFrom` is walked for any of them (its week-of-year arm kept); no single function
  evaluated alone does it. Not kept: a module grows.
- **The data does not follow the reach** (2026-12-11): 1,545,762 B of the hello world's
  3,267,789, 1,339,480 of the bound's module (60%), 1,120,564 of the ten requests' (72%).
  Whatever is reached, the texts of the tables over the class objects stay whole
  (`%declared-methods%placed` 242,868 B, `%class-members%placed` 157,251, `%array-of%placed`
  38,807, `%class-object` 29,169, `%class-constructor%placed` 15,503), and so do all 2,154
  layout records with their texts, 220,925 B (records 59,448, tags 132,917, slot names
  28,560): a row or a record goes only where the walk says which class objects reach a table
  and which classes are made after the start-up. Today the kept forms make 1,681 of the 2,103
  Java structures (1,669 by a constructor call, 451 in the image), so the records of the
  other 422 are some 37 KB. The same holds of the zones (`ZoneNames`, `ZoneChanges`),
  `%unorm-mappings` and `mime.types`: a zone, a form or a type goes only where it is asked by a
  constant name. Each is a raw lever of 1% or less, and a text written shorter that deflate had
  already shortened grows the gzip. The framed strings' intern entries (`StringTable.internTable`)
  are no data to drop by the reach alone: `_intern` reads them, and a symbol's name may begin with
  a double quote.
- **An escaped heap group's members are handed out once** (2026-12-20,
  `StartupFold.handOut`, `Group.handedOut`). `handOut(El)` walked every member of a group
  on every call: `WebMvcApplication`'s fold made 20.8 M `handOut(El)` calls, 0.29 M of them
  a group walking 719.4 M members; `ref()` 722.27 M calls (22,382 misses), `handOutInstance`
  724.78 M (720.93 M already out). JFR (profile, 10 ms) put 17.7 s of the fold loop's 61.5 s
  in `ref()`, 2.7 s in `handOutInstance` and 8.4 s in `handOut`. A group remembers that its
  members were handed out; `handOut` returns early for an element already out (a handed
  instance or new instance, an escaped container or made container, a class whose instances
  are handed out, a group walked); `Readers.add` remembers the last item added (15.7 M of
  26.5 M registrations repeated it). Main-thread CPU (probe build, `ThreadMXBean`), fold
  loop before -> after, median of 3 alternating runs: `WebMvcApplication` 61,351 -> 28,546
  ms; one run each: `rest-controller` `Application` 54,029 -> 28,199 ms (fold 56,772 ->
  31,331 ms), `spring-boot-webmvc` Worker 129,409 -> 56,173 ms (fold 136,488 -> 63,551
  ms). Walks, contexts, joins and reached unchanged: 683,602 / 278,057 /
  89,316,120 / 20,450 of 24,478; 633,250 / 240,851 / 67,859,344 / 17,312 of 20,964;
  1,374,240 / 482,279 / 178,971,890 / 46,420 of 54,912. Modules byte-identical:
  `WebMvcApplication` 2,443,893 B / gzip -9 -n 1,205,428; `spring-boot-webmvc` Worker
  5,040,949 / 2,456,291. Pinned by `StartupImageTest`. Clean JVM compiles at load 16-21 on
  2026-12-20 (`/usr/bin/time -v` on the new jar): `Application` 131.6 s wall (611.9 CPU s,
  3.8 GB), `WebMvcApplication` 138.0 s (637.4 CPU s, 4.2 GB) -- under the served corpus's
  300 s limit's half (150 s) -- and `spring-boot-webmvc` Worker 288.4 s (902.1 CPU s,
  4.8 GB), under its 1,200 s limit.

- **The Worker's compile in stages** (measured 2026-12-20 on f2f486ca6, the merged tree with
  the fine walk, probe build without JFR, load 8-10; `spring-boot-webmvc`'s Worker by the CLI
  as the pom's `worker` execution runs it, `-Drontolisp.startup-image=true`; CPU and wall of
  each stage by `ThreadMXBean`, one build: 275.8 s wall / 866.4 CPU s / 5.6 GB RSS):

  | stage | CPU s | wall s |
  | --- | ---: | ---: |
  | `Java.read` (the lowering's passes) | 55.0 | 56.1 |
  | `(load ...)` inlining | 1.7 | 1.7 |
  | user macros | 5.2 | 5.2 |
  | library splices (Java, Clojure, ...) | 4.0 | 4.0 |
  | prelude and the libraries around it | 8.6 | 8.7 |
  | splices after the prelude | 0.7 | 0.7 |
  | the pruner | 7.3 | 7.4 |
  | the start-up run | 32.4 | 32.8 |
  | the fine walk, given up at 10,012,092 joins (set-up 5.7, loop 4.2) | 9.9 | 10.0 |
  | the full walk (set-up 5.1, loop 53.4; 1,374,240 walks, 178,971,890 joins) | 58.6 | 59.1 |
  | `Image` construction (~2.6), the fold (70.2), its scan and rewrite after | 79.8 | 80.5 |
  | exit splice | 0.04 | 0.04 |
  | the backend (`expandTopLevelDefinitions` 17.3, outliner 2.7; CPU not taken) | - | 45.9 |

  `Image` above is `expand:startup-image` (112.2 CPU s) less the run; the fold's own total is
  70.2 s (fine walk, full walk and the fold's scan). The fine walk adds 9.9 s and 0.9 GB RSS
  to this Worker (on 1e2e9250d, before it: 271.0 s wall / 848.9 CPU s / 4.7 GB; fold 61.0 =
  set-up 5.8 + loop 53.8). Both trees' modules are the same bytes
  (`d7eb6b36be43be94...`, 5,040,949 B, gzip -9 -n 2,456,291) with the same walks, contexts,
  joins and reached functions of the full walk.

  **The as-it-came compile on a thread of its own does not run in this build**: with
  `startupImage` true (`<startupImage>true</startupImage>` of the pom, the CLI's
  `-Drontolisp.startup-image=true`) `CompileFrontend.Result.startupLeft` is null, so
  `WasmSourceCompiler.smaller` and its `rontolisp-compile-as-it-came` thread are skipped and
  the main thread is the whole critical path. A JFR `profile` recording of 1e2e9250d moved
  the same build from 271.0 s wall / 848.9 CPU s to 332.8 s / 967.8 s (the backend from
  47.8 to 84 s). Under that recording:
  - **the start-up run**: the interpreted evaluation is ~80% (4427 samples; top exclusive:
    `CompiledForms.arguments` 744, ~8 s, `LispEvaluator.apply` 400, `CompiledForms$Call.eval`
    381, `CompiledForms$Lexical.eval` 334, `CompiledForms$Let.bind` 213); the per-form
    preamble of `Run.evaluate`/`evalSourceForm` ~3 s (`PackageResolver.resolve` 165,
    `SpecialVarCollector` 40, `JavaDeclarations.lower` 32, `resolveStructLiterals` 27);
    `Image.<init>` ~2.6 s (`correspond` 167, `indexLambdas` 52).
  - **the full walk's loop** (5483 samples): map and set calls 1897 (~20 s at 58.8 s): the
    `Readers.add` `HashSet` (putVal 268, exclusive 126, hash 59, resize 21), `itemFor`'s
    `HashMap.getNode` 194, `evalDataCons`'s `getNode` 177 + `containsKey` 40 + `SetN.probe`
    114, `recorded`'s `IdentityHashMap.get` 165, `imm` 66, `widened` 533 exclusive (getNode
    38, putVal 40, resize 40, containsKey 12); `join` inclusive 1715 (widened 1202, union
    173).
  - **the backend** (7623 samples under JFR): `shakeCore` 2638 (~29 s:
    `WasmRefTypeFolder` 497, `WasmOutliner` 431, the merge of callees (since then
    `WasmOperandParams`) 418, `WasmConstantParams` 290, `decode` 275, `WasmDataPack.compress` 85);
    `expandTopLevelDefinitions` 905 (~10 s: `isProperList` 144, `usesSymbol` 132,
    `LispNames.isQuote` 102, `toList` 97, `RuntimeNameProducers.scan` 94, `rebuildSpine` 72,
    `GlobalVarCollector` 72, `BuiltinFunctionWrappers` 69); the expression, let and if
    compilers ~27 s.
  - **Not kept: `Readers`' `HashSet` as an open-addressed identity set** (2026-12-20, probe
    builds without JFR on 1e2e9250d, one old then one new at load 10-12): fold loop
    53,821 -> 52,182 ms CPU (1.6 s, 3%), the other stages within their noise; walks,
    contexts, joins and reached as before, the module the same bytes. Under the 3 s a step
    needs, so not kept.
  - **Where the 33 s outside the table went** (2026-12-20, the same probe build on
    f2f486ca6, `ThreadMXBean` laps): the backend was 83.1 s wall, not 45.9 -- the table's
    row held only `expandTopLevelDefinitions` and the outliner. JVM start to `run()` 1.1 s;
    backend: `expandTopLevelDefinitions` 18.2, `AstOutliner` 3.1, `CrossLambdaExitLowering`
    0.4, the statements before Pass 2a 19.3 (each a scan or rewrite of the whole program,
    0.1-1.9 s: `injectMvSpillGlobal` 1.75, `LambdaLists.desugarProgram` 0.61,
    `WasmArityBundler.bundle` 0.78, `WasmArityBundler.bundleLambdas` 0.66, reading the
    defun forms 1.9, ...), Pass 2a defuns 9.2, lambdas 1.7, module emit 0.1, narrow and
    host-import injection 0.7, `shakeCore` 31.2: `WasmRefTypeFolder` + `WasmCallForwarding`
    6.5, `WasmConstantParams` + the merge of callees 6.5, `WasmOutliner` + `WasmI31Arguments`
    + `WasmIndexOrder` (the size level's) 6.4, `WasmDeadGlobalStores` 1.8,
    `WasmLocalSink` 1.7, `WasmInliner` 1.2, `WasmPeephole` 1.2, `WasmUnusedParams` 0.9,
    `WasmDataPack` 0.9, `WasmLocalOrder`/`Coalesce`/`BracketedCalls` 0.9,
    `WasmLiteralTable` 0.8, `WasmTreeShaker` 0.8, `WasmNullTests` + `WasmCheckedReads` 0.7,
    `WasmSharedConstants` 0.8, `WasmWriteOnlyGlobals` 0.3, `WasmUntargetedBlocks` 0.3,
    `WasmCastMisses` 0.1; GC pauses 3.0 s within those.
  - **Per-function scans of the shake on threads (kept 2026-12-20)**: `WasmParallel` splits
    the defined functions into contiguous ranges on up to 8 threads (stack 16 MiB, the
    CLI's, the first range's too: `WasmParallelTest`; on a JVM one thread at first,
    [optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "What the passes
    cost on a large module"); each item writes its own ordinal's
    slot or its range's accumulator and the
    pass merges in ordinal order, so the answer is what one thread gives whatever the
    thread count (`WasmOutlinerTest`, `WasmConstantParamsTest`, `WasmOperandParamsTest`: the
    same bytes at 1, 2, 3 and 8 threads). Done for: `WasmOutliner`'s
    `analyze`, reference scan and both `windows` passes (`outline` and
    `savingByFunction`), the candidate scan and reference scan of `WasmConstantParams`
    (each round), and the decode and the keys of `WasmOperandParams`. `WasmOutliner`'s counts and
    places are per range and merged in range order, so the greedy selection sees the same
    place order. Worker probe build, f2f486ca6 plus this, load 2-8: `shakeCore` 31.2 ->
    26.0 s wall (`WasmOutliner` + `WasmI31Arguments` + `WasmIndexOrder` 6.4 -> 4.0,
    `WasmConstantParams` + the merge of callees 6.5 -> 5.1), backend 81.3 -> 77.1 s, module
    the same bytes (`d7eb6b36be43be94`, 5,040,949 B, gzip -9 -n 2,456,291).
  - **The shake's per-body rewrites on threads (kept 2026-12-20)**: the same split on the
    body loops of `WasmPeephole` (both passes), `WasmDeadGlobalStores` (decode, `Fn`,
    rewrite), `WasmUnusedParams` (decode, trace, rewrite), `WasmLocalSink`,
    `WasmLocalCopies`, `WasmLocalCoalesce`, `WasmLocalOrder`, `WasmBracketedCalls` (site
    scan), `WasmSharedConstants` (reference scan, site scan, rewrite), `WasmLiteralTable`
    (reference scan), `WasmCastMisses`, `WasmUntargetedBlocks`, `WasmNullTests`,
    `WasmCheckedReads` and `WasmI31Arguments` (scans, rewrite); each writes its ordinal's
    slot and the pass gathers in ordinal order. `WasmOutliner`'s window counts were one
    sequential table: a program's windows are tens of millions of keys and a table per
    range holds them twice at the merge -- the ci-spec corpus (6 compiles at once,
    `-Xmx6g`) ran out of heap with them. Since 2026-12-30 a table per range holds only the
    windows that may stand twice
    ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A run of
    instructions, once", its CPU). **Trap**: `@Nullable T[]` elements are @NonNull to
    NullAway; do not clear a slot to null.
  - **The full walk's inner loops (kept 2026-12-20)**: `Readers`' `seen` is an open-addressed
    identity set (`ItemSet`), `Code.items` an open-addressed identity map (`ItemMap`: an
    element's id hash, or an item's identity hash), `recorded` gets and puts its `int[2]`
    without a lambda, `imm` caches by value identity, `evalDataCons` reads one operator
    kind map (`OP_KINDS`) instead of three sets and tests `defuns` first, and `El` carries a
    final `kind` for `widened`'s counts. Worker probe build, f2f486ca6 plus the backend
    passes, load 10-19: fold loop 53.4 -> 44.9 s CPU (45.4 wall), fine loop 4.2 -> 3.8,
    fold 70.2 -> 60.9 wall, walks 1,374,240, contexts 482,279, joins 178,971,890, reached
    46,420/54,912 and the module bytes all the same.
  - **Not kept: a whole-program census for the `LispMacroExpander` scans** (2026-12-20,
    reverted). One eager table (every symbol name, the members in cons cars and heads, the
    `#'` targets) cost 420-590 ms a build on 80-104k forms, 16 times in one Boot compile
    (each rewrite that prepends or appends a form makes a new list, so the answer is no
    cache hit), about 7.5 s CPU in all; the `expandTopLevelDefinitions` lap ran 10.0 -> 10.7
    s and the pre-expand scans were -0.2 s at best. A scan that finds its name early short-
    circuits (`anyMatch`), a census walks the whole program for every question.
  - **Not kept: the small backend savings together** (2026-12-20, reverted; Worker probe
    pair at load 87 -> 30, module the same bytes `d7eb6b36be43be94`, 5,040,949 B):
    `refreshStructPredicates` read off the cons cells instead of `toList()`, a thread-local
    memo of `FunctionDesignators.dataCalledNames` and `BuiltinFunctionWrappers.functionValueNames`
    for the last list of the same forms, `SpecialVarCollector.collectUnbindable` once
    instead of at two points. `dataCalledNames` 976 -> 732 ms CPU (the list changed
    between the two calls, so the memo hit once at best), `normalizeBuiltinDesignators`
    752 -> 496 ms; the `expandTopLevelDefinitions` lap was 11.5 -> 12.0 s, inside the
    noise: each step under 3 s.

### The fine walk first (kept 2026-12-20)

**Invariant: the fold is walked first with seven things kept apart that a program of a wide reach
cannot pay (`StartupFold.finely`), within 10,000,000 joins (`FINE_JOINS`,
`-Drontolisp.startup-image.fold.fine-joins=N`, 0 for none). Ended within them it is the fold; past
them it is given up for the walk without them, whose budget is what the 200,000,000 have left
(`StartupImage.walked`), so a program it does not close compiles to the bytes it had.** The seven:

1. Every class of exception a walk ends with (`thrownKept`; the other walk keeps 4, then any
   thrown anywhere).
2. Up to 128 class objects of the heap in a value (`CLASS_OBJECTS`, `widened`): past 24
   instances they were the group of every class object.
3. A method of no receiver walked for each class object a parameter past its first is given
   (`eachClassObject`), as a method is for its receiver.
4. A key the start-up left in a table answers its value, no nil beside it, while reached code
   neither stores in nor removes from the table (`gethash`, `removesKeys`). `getClass()` of a
   known object is its class object by its structure (`StartupFold.searched`,
   [java-frontend.md](java-frontend.md), "That object is found"). Not of `%java-interned`, of which the
   image holds less than the heap (`keepPooled`).
5. What 16 questions about a class object answer (`CLASS_QUESTIONS`: its interfaces, members,
   annotations and generic types, `isAssignableFrom`), evaluated by the start-up's interpreter
   (`StartupImage.Run.Questions`); the method is walked all the same, for what it reaches and
   throws.
6. The instances a place makes, by the one instance each is made with first (`ofWhat`): a view by
   its map, an iterator by its view, an entry by its iterator.
7. Whether a constant text starts with another (`STARTS_WITH`), evaluated as the constant readers
   are.

- **The first five or none** (the hello world, nothing held; measurement builds of the o40 artefacts'
  `exp-r8.diff`; functions reached of 16,252 and joins): the five 4,143, 6.6 M; without 1
  13,797, 63 M; without 2 13,841, 128 M; without 3 13,841, 180 M; without 4 13,800, 57 M; without 5
  12,627, 67 M; the walk without them 12,694, 60.9 M. Of the questions `getInterfaces()` alone
  floods where it alone is missing; it and `getDeclaredAnnotations()` without the others flood too.
  What they close is `findMergedAnnotation(ex.getClass(), ResponseStatus.class)` of the first
  request (`process`, rounds 14 and 15 above): each of the 55 classes of exception its class
  object, each scanned for itself, with the interfaces it has. Not needed for it: exact uses of
  `%jdk-methods` (`E6E7E8`), a heap map's lookup answered by the interpreter (`X15`, unsound),
  a walk for data apart (`D1`), the start-up's strings known by their characters (`S1`, `K2`) --
  with all of them 3,848.
- **Traps**:
  - An evaluation writes: the run time records the arrays and the identity hashes it makes in
    tables, the image held them and was declined (`a closure whose lambda form is not the
    program's`; `mvcfn` 1,850,491 -> 2,140,823 B, `rest-controller` 2,145,791 -> 2,399,572). So
    each question is lent what it may write and all of it is taken back once it is answered
    (`Run.Questions`, "The fold": a table of a class's members): a copy of each table a global
    holds, what it writes on a stream dropped, one that assigns a global (but a table made at
    its first use, or `%jdk-types%made`) not answered, one that would run a class's initializer
    ended before it. Nothing is asked where a class object is not made (`classObjectsMade`):
    one a question made would be another than the run's. A question added to those a walk asks
    is checked by the heap before and after (`-Drontolisp.startup-image.fold.check-heap=true`
    prints how many objects differ: 0).
  - An answer is kept by its question and class objects: evaluated again at each walk it is made
    of new objects, and the walk does not end.
  - What it made stands for what a run makes anew each time it asks (`Ref.anew`): whether two
    answers are one object is undecided.
  - **An entry may be trusted only if the image writes it**: with `%java-interned`'s trusted, the
    `intern()` of a text table's line whose constant only dropped code held was a trap. A change
    that leaves another table's entries out of the image passes that table to `finely` too.
  - Only class objects are asked about: a heap array among the arguments may be written.
- **Not closed, and compiled as before** (the same switches):
  - `mvcfn`: its first request initializes its `DispatcherServlet` (`ServletEntry.servlet()`: the
    example sets no `loadOnStartup`), so `refresh` and `createBean` are what a run calls.
    With the walks' order of 2026-12-23 and no limit the five end at 30.5 M joins and cut no
    more: 13,487 functions reached for 13,479, 1,557,662 B for 1,558,012 (`AT_ONCE` 2).
  - `rest-controller`: "The four gates of the rest-controller Worker" below. This list was measured
    with the fault its trap names (a closure with no form).
  - Spring Boot: every switch on, past 200 M joins at 44,875 of 54,912, and the 26 start-up functions
    held too 40,905 (146 M): the sort of the listeners of `publishRequestHandledEvent`
    (`AnnotationAwareOrderComparator`) scans the annotations of heap classes and reads `any Method`.
  - Kept apart in the other walk they decide nothing there and cost joins: Boot 179.0 M -> 184.8 M with
    4 alone, 193.8 M with 2 to 5; `rest-controller` 18,420 reached for 17,309, `mvcfn` 13,533 for
    13,521.

- **The maps of a response (6 and 7, 2026-12-25).** A place names an instance with the `DEPTH` = 2
  receivers behind it, so the third view of a map, the entry an iterator of its entry set gives, was
  every map's: `HttpHeaders.putAll` put in the response of `ServerResponse.ok().body(..)` the
  `Accept` that `HttpMediaTypeNotAcceptableException.getHeaders()` puts in a map of its own, any
  header asked of that response was there, and `AbstractServerResponse.writeTo`'s `getLastModified`
  read one by the patterns that name zones. A view told apart by what it is of costs less than it
  saves; one whose own place is behind it already is told by its receivers alone, so the instances
  end. The one zone a request then asks for is `GMT`, in two initializers: `ZoneId.region` computes it
  before it reads the table, which the fold follows by 7, and the module holds no region.
  hello-mvcfn-spring's Worker on `ac6c69ac0`:

  | kept apart | contexts, joins of the fine walk | functions of 16,246 | raw / gzip -9 |
  | --- | --- | --- | --- |
  | the five | 29,321, 3,508,277 | 4,257 | 600,898 / 385,944 |
  | and 6 | 27,770, 3,224,993 | 3,835 | 550,659 / 358,503 |
  | and 7, the computed names first | 27,573, 3,214,596 | 3,799 | 531,414 / 341,237 |
  | the five, `DEPTH` 3 | given up at 10 M | 12,767 | 1,166,389 / 688,835 |

  Given up too: the receivers of collections alone to a depth of 3, 4 and 6, and an instance told by
  the one whose constructor makes it (88,081 to 171,179 contexts at 10 M). The 112 requests below are
  answered as before, each in an instance of its own and all in one (481,654 / 323,272 B with what
  `3451f9a12` has of others' work, the regions still absent). `rest-controller`'s fine walk
  closes no better with 6: within 60 M joins 17,349 functions of 42.5 M joins, 17,356 of 39.5
  without.
- **Trap: what the walk without the facts finds turns on the order of its steps**, a function being
  walked by class past its cap. `rest-controller`'s ends at 17,331 functions and 39.9 M joins; with
  `startsWith` evaluated in it too, one test more decided, at 17,351 and 36.2 M, +205 / +150 B: so 7 is
  the fine walk's alone, and a change of a library class is measured on that Worker. A heap of a few
  bytes less may pack worse too: the zones asked at Boot's start-up no longer reading the table, its
  image was 16 B shorter, its code 28 B, its packed data 120 B longer.

Measured on c2e0e7cee (`SOURCE_DATE_EPOCH` set; raw / gzip -9; the CLI's Worker build, Boot the
pom's `worker` execution by the CLI), with the first five:

| module | before | after | joins of the fine walk, then of the other |
| --- | --- | --- | --- |
| `hello-mvcfn-spring` | 1,766,123 / 879,151 | 926,861 / 502,749 (-47.5% / -42.8%) | 6.6 M (60.9 M before) |
| `rest-controller` | 2,145,791 / 1,057,159 | the same bytes | 10.0 M given up, 67.9 M |
| `mvcfn` | 1,850,491 / 917,360 | the same bytes | 10.0 M given up, 70.8 M |
| `spring-boot-webmvc` | 5,040,937 / 2,456,277 | the same bytes | 10.0 M given up, 179.0 M |

The fine walk ended for the Java Workers of the servlet container too, 23 to 27 B of each gone
(`hello-servlet` 220,202 -> 220,175, `hello-session` 258,249 -> 258,222, `uploads` 314,819 -> 314,792,
`hello-mvcfn` on `webmvc-fn-lite` 258,206 -> 258,179); `hello-blobstore`, `hello-config`, `hello-java`,
`hello-jdbc` and `spring-di` at `size` are the same bytes. `mvcfn` with `loadOnStartup(1)` (a copy, the
example has none) is not closed: 1,854,417 / 925,253, and with the whole budget for the fine walk
14,620 of 16,948 functions, 113 M joins (first a `Supplier.get()` of a closure handed out, from
`Optional.orElseGet` in `WebContext.sessions()`); no measured switch closes it (14,553 at best).
The first request of the hello world under node 24, process CPU, median of 9: 354 -> 332 ms (459
with its start-up in the module).
Boot has 11 M joins left of the 200 M, where it had 21 M. The hello world's image 114,978 ->
108,224 bytes (14,648 -> 13,578 objects), its code 1,229,667 -> 555,276 B, of which its two requests
enter 239,951. 112 requests of every method and of malformed headers, paths and bodies, each in an
instance of its own and all in one: each answer the module's before. Deployed so (2026-12-20,
`mvn -Pspring package`, wrangler 4.176.0: 910.87 KiB, gzip 498.72 KiB), `/` 200 and `/nope` 404 from
the public address; `rest-controller` and `spring-boot-webmvc` are the deployed ones' size.

### The fine walk beside the walk without its facts (kept 2026-12-21)

**Invariant: the fine walk and the walk without its facts run on two threads, and the answer,
the bytes and the image are what a fixed order gives whatever the threads' progress.
`walkedSequential` (also `-Drontolisp.startup-image.fold.sequential=true`) runs them one after
the other.**

- **Snapshots before threads**: on the calling thread, the fine walk's class-object maker
  (`%class-object` places) runs and its `Starting` is taken (the heap, the defvars' frozen
  values, the class objects' vector data copy); the vector is restored; the same for the full
  walk. The fixed order is fine maker, fine snapshot, full maker, full snapshot. The resolved program and the two form maps (`Prepared`) are made there
  too, before either thread starts.
- **One lock** (`Run.evaluator`): every interpreter evaluation of the two walks
  (`Run.Questions` constructor, `call`, `ask`, `tell`) is synchronized on it, and a question
  lends and takes back inside it: outside a question the globals, the class objects' vector
  and the initializers are the start-up's, whichever walk asked last. Each walk has its own
  copies of the tables and its own class objects in the vector while it asks, so what one
  walk's questions wrote is nothing the other's read. Neither walk reads a `Run.global` (its
  heap and frozen values are snapshots), and a slot a question fills in a heap object under
  the lock -- `publicMethods`, `declaredMethods` of a class object -- is read as the nil the
  image holds (`StartupFold.frozenSlot`). The constant calls (`CONSTANT_READERS`,
  `CONSTANT_BUILTINS`) read their arguments alone.
- **Budget**: the full walk runs with `BUDGET_JOINS`; where the fine walk abandons,
  `StartupFold.afterAbandoning` gives up a full walk whose joins pass `BUDGET_JOINS - fine.joins`,
  the outcome `after` gives a walk started after it (an abandoned walk decides nothing).
- **Fine closes**: the full walk is cancelled (`cancelled` checked at each item: it ends
  abandoned, decides nothing, and its constant calls leave nothing in the heap or the globals).
- **Exceptions**: the fine walk's first; the full walk's only where the fine walk abandoned.
- **The fixed order gives what the sequential one gives** (measured 2026-12-23 on
  `e4ac09c14`, `WebMvcApplication`'s Worker: either way the fine walk abandons at 10,010,681 joins, the
  other ends at 80,097,293, the image is 29,078 objects of 244,278 B and the module the same
  bytes, 2,035,365 / gzip -9 -n 1,015,626). In sequence the fine walk's questions run between
  the two makers, side by side both makers run before either walk's questions: a question
  that left a table it made, or a class object it made, in the run was the difference (+39 B
  of that Worker) until each question took back what it wrote (`Run.Questions`).
- **Tests**: `StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage`: side by side equals
  sequential and 8 repeats print the same program; `ParallelScansTest` for the scan helper.
- **Measured** (2026-12-21, `run-sbw.sh` on `examples/java/spring-boot-webmvc` as the pom's
  `worker` execution: the same jar with `fold.sequential=true` against the default, 2 JVMs
  side by side, 3 pairs, load 10-15, the third pair under a load spike to 45): wall median
  277.0 -> 261.0 s (-16.0 s; deltas -20.0, -16.0, 0.0), CPU (user+sys) median 946.9 ->
  936.2 s, peak RSS +0.3 GB; module `d7eb6b36be43be94` (5,040,949 B, gzip -9 -n 2,456,291) and
  the fold's stat lines in every pair. The fine walk is given up on this Worker: the gain is
  the fine walk's set-up and loop overlapping the full walk's. Closed Workers, base against
  the two changes: `rest-controller` `Application` 2,145,196 / `d8f4e0324db798ec`,
  `hello-mvcfn-spring` 926,861 / 502,749, `mvcfn-spring` 1,850,491 / 917,360, `hello-servlet`
  220,175, `hello-session` 258,222, `uploads` 314,792, `hello-blobstore` 203,846,
  `spring-proxies` 2,686,039: all the same bytes; `rest-controller`'s raised set (26,063
  lines) the same set; only `WebMvcApplication` differs as above.

### The backend's read-only scans on threads (kept 2026-12-21)

**Invariant: a group of read-only scans of the same program list runs on up to 8 threads
(`ParallelScans`, compiler, stack 16 MiB; below `PARALLEL_FORMS` = 512 forms, with one
processor, or where threads cannot be made it runs on the calling thread); each scan writes
only its ordinal's slot, the results are taken in ordinal order and the earliest ordinal's
failure is rethrown, so the answers and exceptions are what one thread gives whatever ran
which.** Parallel now:

- `LispMacroExpander.expandTopLevelDefinitions`'s preamble: 31 program-only scans (`Scans`).
  A prepended form changes the program later scans see: from the first prepend on (`gfProtocol`,
  `metaclassProtocol`, `slotProtocol`) each scan runs again in order on the new program.
  Registry-seeding and registry-reading scans stay in order (`seedMethodMetaobjectClassesNamedIn`,
  `registerChangeClassTargets`, `runtimeErrorDispatchReports`, `recordConditionRouting`).
- `WasmLispCompiler`'s 14 scans between the async lowering and the first rewrite (stream/future
  symbols, `usesRestartSystem`, `needsSignalClauseMatch`, `establishesLandingPad`,
  `runtimeErrorDispatchReports`, `programUsesEhForm`, catch/throw, `readsAnyFile`,
  `anyNameResolvable`, `mayHoldConditions`, `RedefinedDefuns.names`), the 6 gates after
  `RedefinedDefuns.rewrite` (`mayCreateInstances`, `ComplexCapability`, equalp/identity tables,
  `mayCreateStreamValues`, `OpenAdmission`), and the 14 program/wrappers scans after the
  wrappers are final (sort, position, parse-integer, copy-list, keyword checkers, sequence-op
  helpers, seq conversion, sequence check, stream checks, subseq, set, computed symbol-value,
  progv).
- **What the backend asks of the program behind its last rewrite** (`spreadOverArityFuncalls`)
  is `WasmLispCompiler.SettledProgram`: 32 questions, each a `ParallelScans.Asked` -- asked
  once, by its first reader or ahead of it. Ahead they are asked all together, right behind
  that rewrite (`askAhead`; below the threshold none is). One reads another's answer and waits
  for it; one that fails ahead is asked again where it is read, and fails there or nowhere.
  **Invariant: nothing rewrites the program behind it, and an answer that is a set is copied
  before a name is added to it.**
- Not parallel: the pure rewrites, the walks over the expansion's own output, and
  `JvmLispCompiler`'s same scans.
- **A question of names is a look-up** (`macro/SymbolCensus`): one walk collects the names a
  program's symbols spell and the forms each stands in. A pass or a question none of whose
  operators is spelled hands the program back, or answers no, without a walk of its own, and
  one for an operator reads only the forms that hold it (`rewrite`, `formsHolding`,
  `placesHolding`, `anyHolding`): the front end's library splices (`eval/PackageReferences` for the
  bundled packages), `boundp`, the async and package passes, the pruner, and every
  `programUsesSymbol` of both backends. The last program's census is kept (`of`), known by
  its form objects, and the census of the program a pass makes of that one reads only the
  forms the pass made. **Invariants**:
  - a guard names every spelling the walk behind it matches -- `holds` a whole name,
    `holdsMember` an unqualified one -- so it is only ever a necessary condition and the
    output is what the walk gives. `anyHolding` asserts it: with assertions on (surefire; a
    CLI run by `-ea:am.ik.rontolisp.macro.SymbolCensus`) no form without the names passes;
  - a name counts wherever a program can take it from: a list's element or dotted end, a
    vector's element, a structure literal's slot. A runtime gate that counted elements of
    lists alone left out what `(a . cos)` or `#(typep)` calls;
  - a form that was read is not read again: no pass changes one in place, and behind the
    program's own code, which may (a macro that makes its `&whole` form the expansion), the
    census is let go (`UserMacroExpander.expand`;
    `UserMacroExpanderTest#defmacroIsConsumedAndCallSitesExpanded`);
  - the census kept is its thread's: a scan on another thread is handed the census, never
    asks `of`, and forms beside the program (the wrappers) are counted `apart`, or the
    next question about the program reads the whole of it again;
  - the front end and each backend's compile let it go at their ends (`forget`), or the
    program would stay alive.

  Test: `SymbolCensusTest` (each answer against a walk's, a census begun from another's).
  On the Spring Boot Worker (2026-12-23) the front end's first census reads 90,946 forms in
  0.41 s and the nine behind it 2 to 477 each; the backend's first 91,723, then 30,558 behind
  the expansion, 56,570 behind `injectMvSpillGlobal` (0.43 s, the forms its settling made
  again), at most 62 any other. The main thread of the two sections it shortens, against the
  binary before it: [spring-native-lessons.md](spring-native-lessons.md), "What a phase is
  made of".
- **Questions answered as asking one after another answers** (`ParallelScans.anyYes`, `any`;
  2026-12-22): the first in order that says yes, or fails, decides, and one behind a yes may
  not be asked. `UserMacroExpander.expand`'s 19 activating walks are one group; a fact any
  one form shows (`LispPreludeLibrary.Spellings.walkedAny`: the prelude's and the pruner's
  surface facts) is asked of 32 runs of the forms, the first on the calling thread.
  **Trap: a fact shown early is the cheap one on one thread**: asked of every run at once,
  `mentionsPrintControlVariable` took 2.8 CPU s where it had taken 10 ms, and the prelude's
  splice and the pruner were no shorter (JFR, Boot's component); hence the first run alone
  first and no run started behind a yes.
- **Measured, not kept: a scan started ahead of where its answer is read** (2026-12-23).
  `QuotedSharing.of` -- an identity set of every code cons, the longest scan between
  `spreadOverArityFuncalls` and Pass 1, 1.3 to 1.7 s of the Spring Boot Worker's 13 to 18
  behind the expansion -- run on a thread of its own from where the forms are final and
  waited for where Pass 1 reads it: the same bytes, and the phase's main thread 0.4, 0.5
  and 1.1 s shorter in three pairs against the tree's other backend phases (12.8 -> 12.6,
  12.7 -> 11.6, 12.5 -> 13.1 s as measured: a phase moves by more between two compiles).
  The walks beside it slow down by about half of what leaves the thread: not worth a
  thread a compile by itself. It is one of `SettledProgram`'s questions since.
- Test: `ParallelScansTest` (ordinal order, threshold, earliest failure, threads used, the
  first yes or failure of a group and of a list's runs).
- **Trap: the threshold pays for the threads.** Spawning and joining 8 threads costs about
  1-3 ms on this host (2 measurements: 1.2-5.3 ms at load 60); four groups per compile,
  so a program under `PARALLEL_FORMS` = 512 forms stays on one thread. A tiny program
  (`examples/browser/wasm-browser/hello.lisp`) compiled 10 times each: base wall 5.44 s /
  CPU 18.53 s, new 5.53 s / 18.43 s (noise), same bytes.
- Measured (2026-12-21, 3 side-by-side pairs `run-sbw.sh`, base vs both changes this round):
  wall median 290.0 -> 270.8 s (-19.1 s; deltas -23.5, -11.7, -25.0), CPU median 961.0 ->
  933.6 s, module bytes the same in every run. Lever 1 alone (subtracting the lever-2 pairs
  above) about -7 s.

### What is left of the Worker's compile (2026-12-21, measured 2026-12-20 on load 10-15)

- **The start-up run** 30.8-35 s: `CompiledForms.arguments` (~8 s under JFR), the per-form
  preamble ~3 s, `Image.<init>` ~2.6 s (2026-12-23: 3.7 -> 0.6 s of the main thread's CPU, two
  binaries started together at load 97-111: `correspond` pairs only what the resolution made
  another of, and a form it hands back as read, nearly every one, is the program's own).
- **The shake's rest** (`shakeCore` ~25.5 s): `WasmRefTypeFolder` + `WasmCallForwarding`
  5.6 s (whole-module fixpoint), `WasmConstantParams` + the merge of callees 4.8 s (rounds),
  size-level `WasmOutliner` + `WasmI31Arguments` + `WasmIndexOrder` 4.0 s (greedy selection
  and index orders sequential), `WasmDeadGlobalStores` 2.1, `WasmLocalSink` 1.1,
  `WasmPeephole` 1.1, `WasmInliner` 1.1, `WasmDataPack` 0.9.
- `Java.read` (45-70 s depending on load; the Java lowering is outside this item's scope).

### The four gates of the rest-controller Worker (measured 2026-12-20 on 567038e78; nothing kept)

**No set of facts that can be made sound was found that cuts it by 10% within 200,000,000 joins.**
Its 15 requests (498,409 B of 1,498,129 B of code) run Spring's annotation engine and reflection
themselves, so the walk does not close as the hello world's does. What shrinks the module is that
no request reaches the start-up's own functions, and four gates lead there, each opening others:
`main` (a `Method` of any class invoked: the closures of `%class-members`' arms), a constructor
invoked reflectively (a context made anew), `createBean` (a bean asked for by a name the walk lost)
and SpEL (`doParseExpression`: the name or default of a `@RequestParam` evaluated). Held alone in
the plain walk they take 22,349 B (`main`), 62,081 B (creation) and 72,117 B (SpEL) of functions
away, all of them 167,257 B. The bounds -- modules built with what is held called nowhere, each
answering the 15 requests as the base does (raw / gzip -9; base 2,145,791 / 1,057,159):

| held | joins | reached | module |
| --- | --- | --- | --- |
| all four, in the fine walk | 117.4 M | 15,188 | 1,905,556 / 952,181 (-11.2% / -9.9%) |
| creation and SpEL, with the marks and the lookups below | 140.9 M | 14,397 | 1,915,525 / 958,499 (-10.7% / -9.3%) |
| all but SpEL, with the same | 128.4 M | 14,877 | 1,939,697 / 960,436 (-9.6% / -9.2%) |

With SpEL open the module does not lose 10%, whatever else is shut. The sets (`exp-r9.diff` of
`.todo/artefacts/o64-the-fine-walk-closes-the-rest-controller-worker/`, whose README says what each
switch is; `F` the five facts of the fine walk, the plain walk else):

| set | held | reached of 20,962 | joins | what stays open |
| --- | --- | --- | --- | --- |
| none | -- | 17,309 | 67.9 M | all four |
| `F` | -- | 17,333 (18,421 with the trap below) | 112 M | all four |
| `F`, the exact lookups and texts, `MA GC PL` | -- | 17,256 | 203 M | all four |
| the same | all four | 14,141 | 226 M | -- |
| the same, `HT CE KCA` | all four | 12,150 | past 1,500 M | does not end |
| `F MA GC HT PL L1 CE` | -- | 14,979 | past 1,000 M | creation by `helloController`, SpEL by it |
| the marks `MA X14 GC HT PL L1 CE` | -- | 17,345 | past 200 M | constructors, creation, SpEL, then `main` |
| the marks | creation, SpEL | 14,586 | 135 M | neither `main` nor `refresh` |
| the marks, the lookups answered (`OU`, unsound) | SpEL | 15,894 | 138 M | creation by `requestDataValueProcessor` |
| the same, 4,096 texts a value (`S1 P2 GN TX`) | -- | 16,924 | past 200 M | SpEL, then all |
| `F` and the same | creation, SpEL | 10,902 | past 200 M | 186 functions the requests enter not reached yet |

- **`main` can be shut** in the plain walk: "any instance of a class" is the instances a value was
  widened from (`MA`: without it a write through any `LinkedHashMap` fills the listener sets the
  heap holds empty), and the class of a value handed out is one with an instance handed out (`HT`):
  `com.example.Application` has none, and no table but its own arms names its place. What asks a
  class object's arm (`%class-members`, `%class-method`, ..) is asked of each by itself (`CE`), each
  (function, other arguments, class object) a walk of its own: asked again at each walk of a caller
  it costs the square of the classes (`Types.Variable.getBounds()` alone 356 M joins).
- **Creation is not shut**: requests ask the factory for `helloController` and, after a
  `containsBean` that is false, for `requestDataValueProcessor` (`RedirectView`, `RequestContext`),
  of a context that is any one handed out. With SpEL open a bean of any name is asked for.
- **SpEL is not shut by anything measured.** The text it evaluates is the `name()` of a synthesized
  annotation (`$Proxy4`, `Proxy.askedString`), which Spring computes by
  `AnnotationUtils.invokeAnnotationMethod`: a method invoked reflectively, whose answer is what was
  handed out, in both walks.
- **Trap: a closure a question of the fine walk makes has no form.** `lambdaForms` is taken when the
  image is made; the invoker of a `Method` or the maker of a `Constructor` a question answered
  (`CLASS_QUESTIONS`) is then no function the walk knows, and its call a call of anything. With the
  forms taken again where one is missed the five facts reach 13,518 of `mvcfn` (117 M joins) for
  14,722: neither program is closed by it, and the hello world calls none. A next try of the fine
  walk begins by mending it.
- **Not the others' either**: `WebMvcApplication` (20,447 of 24,476, 92.0 M joins; `F` 20,466) is past
  200 M with the marks, `main` open though creation and SpEL are held; `mvcfn` goes from 13,521 to
  13,175 (132 M), its first request running `refresh` and creation itself. Boot was not measured.

## Measured (2026-12-10; raw / gzip -9, against the same tree with the start-up left to the module)

| module (`--optimize=closed`) | start-up in the module | run where compiled |
| --- | --- | --- |
| `hello-mvcfn-spring` Worker | 5,176,407 / 1,528,961 | 4,646,706 / 1,416,445 (-10.2% / -7.4%) |
| `rest-controller` Worker | 5,358,316 / 1,572,877 | 5,119,668 / 1,562,929 (-4.5% / -0.6%) |
| `rest-controller` under `@EnableWebMvc` | 6,349,122 / 1,829,037 | left to the module; asked for: 6,171,423 / 1,873,042 (-2.8% / +2.4%) |
| `hello-mvcfn-one-source` | 514,880 / 169,970 | 461,400 / 155,353 |
| `hello-servlet-one-source` | 410,461 / 139,759 | 374,471 / 130,035 |
| `hello-session-one-source` | 489,888 / 163,753 | 448,354 / 152,546 |
| `uploads-one-source` | 646,815 / 214,077 | 573,522 / 192,568 |
| `hello-blobstore` | 325,055 / 112,819 | 299,558 / 104,997 |

Since every Java program's accessors, stores, static initializations and channel stores were
made smaller (measured again 2026-12-10; left to the module -> run where compiled):
`hello-mvcfn-spring` 4,183,392 / 1,347,523 -> 3,874,039 / 1,272,330
(-7.4% / -5.6%; first request under node 24 229-261 -> 181-207 ms), `mvcfn` on Spring
4,223,932 / 1,360,000 -> 3,937,182 / 1,291,867, `hello-mvcfn-one-source` 450,394 / 155,610 ->
419,178 / 145,911, `uploads-one-source` 503,373 / 176,417 with its image; `rest-controller`
4,317,655 / 1,381,352 -> 4,222,989 / 1,387,351 (kept since 2026-12-11, "The image": the size
rule), and under `@EnableWebMvc` left to the module, 5,092,001 / 1,610,035 where asked for it
is 5,111,010 / 1,677,952 (larger raw too; first request 297-331 ms for 584-653).
Behind the size level's repeated runs (2026-12-11;
[optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A run of instructions,
once": the image's functions keep their bodies there): `hello-mvcfn-spring` 3,536,316 /
1,264,368 -> 3,293,933 / 1,195,452 (237-278 -> 174-210 ms), `mvcfn` 3,571,152 / 1,274,561 ->
3,339,484 / 1,214,141, `hello-mvcfn-one-source` 358,934 / 143,990 -> 336,138 / 135,248,
`uploads-one-source` 438,134 -> 399,862 / 163,232; `rest-controller` 3,643,183 / 1,299,279 ->
3,583,359 / 1,306,099 (318-386 -> 241-287 ms), under `@EnableWebMvc` 4,313,863 / 1,512,288
left, 4,367,222 / 1,586,325 where asked for (605-681 -> 298-336 ms).

With a value handed out an instance handed out (2026-12-11, "The fold"): `hello-mvcfn-spring`
3,293,933 / 1,195,451 -> 3,267,789 / 1,185,459 (first request 203-210 -> 181-186 ms), `mvcfn`
3,339,484 / 1,214,141 -> 3,313,693 / 1,200,773, `hello-mvcfn-one-source` 336,138 / 135,248 ->
328,751 / 132,240 (1,080 -> 991 of 1,608 functions reached), `rest-controller` 3,583,360 /
1,306,101 -> 3,563,902 / 1,299,411 (239-271 -> 227-238 ms), under `@EnableWebMvc` the same
bytes, left (asked for 4,367,223 -> 4,345,298). The walks 345 -> 331, 421 -> 423 and 762 -> 576
thousand, the compiles 112 -> 108, 128 -> 128 and 174 -> 165 s (three at once). The other
Java Workers: `hello-servlet-one-source` 274,895 / 113,069 -> 267,714 / 110,100,
`hello-session-one-source` 316,720 / 129,508 -> 306,469 / 125,625, `uploads-one-source`
399,860 / 163,234 -> 388,129 / 158,611, `hello-blobstore` 232,058 / 95,825 -> 227,749 /
94,482; `hello-config`, `hello-java` and `hello-jdbc` the same bytes. Deployed
(`wrangler deploy` 3,196.95 KiB / gzip 1,175.86 KiB, `rest-controller` 3,486.12 / 1,287.40):
the served corpus's answers, one and fifteen, from the public addresses.

With texts, the walks for each and an element read its container's (2026-12-12, "The fold"):
`hello-mvcfn-spring` 3,267,789 / 1,185,459 -> 3,255,196 / 1,180,645 (first request 173-197 ->
171-200 ms, process CPU 353-395 -> 364-395; five fresh node processes each), `mvcfn`
3,313,693 / 1,200,773 -> 3,302,421 / 1,199,245, `hello-mvcfn-one-source` 328,751 / 132,240 ->
314,614 / 126,970 (991 -> 937 of 1,608 functions reached; 64-73 -> 63-71 ms), `rest-controller`
3,563,902 / 1,299,411 -> 3,553,890 / 1,293,930 (231-269 -> 227-259 ms), under `@EnableWebMvc`
the same bytes, left (asked for 4,345,298 -> 4,332,958 / 1,575,175: 279-345 ms for 602-668).
The walks 331 -> 434, 423 -> 514 and 576 -> 587 thousand, the folds 16.1 -> 18.1, 22.8 -> 18.6
and 28.8 -> 20.8 s (under one load), the compiles 108 -> 114, 128 -> 120 and 165 -> 143 s
(three at once; `@EnableWebMvc`'s alone 136 -> 142 s, its fold 24.4 -> 19.7); with the front
end's speed-ups of the same day 101 and 112 s, `@EnableWebMvc`'s alone 127 s on a JVM (its
fold 19.3 s) and 141 s by the binary (its fold 26.5 s, user time 173 s, RSS 2.1 GB). The
other Java Workers: `hello-servlet-one-source` 267,714 / 110,100 -> 259,104 / 106,573,
`hello-session-one-source` 306,469 / 125,625 -> 306,017 / 125,425, `uploads-one-source`
388,129 / 158,611 -> 381,259 / 156,164, `hello-blobstore` 227,749 / 94,482 -> 227,396 /
94,363; `hello-config`, `hello-java`, `hello-jdbc` and `spring-di` at `size` the same bytes,
as the size report's 39 outputs without the level. Deployed (`wrangler deploy` 3,184.65 KiB /
gzip 1,168.50 KiB, `rest-controller` 3,476.34 / 1,279.84): the served corpus's answers, one
and fifteen, from the public addresses.

With the class objects known before a run makes them (2026-12-12, "The fold"):
`hello-mvcfn-spring` 3,255,196 / 1,180,645 -> 3,253,519 / 1,179,887 (first request 193-209 ->
186-210 ms, process CPU 384-416 -> 355-415; five fresh node processes each, in turn under one
load), `mvcfn` 3,302,421 / 1,199,245 -> 3,301,632 / 1,198,712, `hello-mvcfn-one-source`
314,614 / 126,970 -> 314,600 / 126,982 (the one output larger compressed, +12: three functions
lose the arm of a class with no name; 69-80 -> 70-74 ms), `rest-controller` 3,553,890 /
1,293,930 -> 3,552,623 / 1,293,376 (240-276 -> 241-277 ms), under `@EnableWebMvc` the same
bytes, left (asked for 4,332,953 -> 4,331,696). Of the hello world, `mvcfn`, `rest-controller`
and `@EnableWebMvc`'s: the tests decided 1,255 -> 1,267, 1,162 -> 1,174, 1,364 -> 1,373 and
1,458 -> 1,466, the walks 434 -> 427, 419 -> 486, 514 -> 490 and 587 -> 568 thousand; the
last one's fold 20.9 -> 18.0 s and its compile 133 s either way on a JVM, by the binary 28.0
-> 25.3 s and 144 -> 141 s (each pair side by side under one load). The other seven Java
Workers, `spring-di` at `size` and the size report's 39 outputs the same bytes. **Trap**: a Spring module's bytes
move by one to four with the build's time of day -- the start-up's log lines hold it
(`12:46:29 AM`, `1:33:23 AM`) --, so two builds of one tree differ. Deployed (`wrangler
deploy` 3,183.01 KiB / gzip 1,167.87 KiB, `rest-controller` 3,475.11 / 1,279.43): the served
corpus's answers, one and fifteen, from the public addresses. Deployed again 2026-12-13,
once the table of the names each class declares had left them (`.kb/java-frontend.md`,
`%declared-methods`): 2,892.73 KiB / gzip 1,107.05 KiB, `rest-controller` 3,165.60 /
1,216.65, the same answers under `wrangler dev` and from the public addresses.

- `@EnableWebMvc`'s image is 345,280 bytes for 34,534 objects (the run 6.6 s, the fold 33 s:
  731,193 walks, 22,595 of 25,002 functions reached; the compile 153 s / 3.6 GB); asked for,
  the first request of a fresh node process is 319-350 ms wall / 0.8-0.9 s process CPU against
  633-686 ms / 2.1-2.2 s. A program of more beans leaves more objects and decides no more
  code: what would take it is a smaller image.
- **The image's bytes by kind of object** (2026-12-20, objects / bytes, making and filling them):

  | | hello world | `rest-controller` | `spring-boot-webmvc` |
  | --- | --- | --- | --- |
  | instances | 4,136 / 40,551 | 6,902 / 66,777 | 32,740 / 371,923 |
  | vectors | 1,696 / 17,769 | 3,268 / 28,072 | 18,218 / 136,334 |
  | strings joined of two | 4,582 / 20,574 | 5,911 / 27,308 | 16,727 / 84,558 |
  | strings cut of the own text | 2,060 / 11,315 | 2,664 / 15,027 | 6,804 / 40,004 |
  | hash tables | 5 / 6,716 | 6 / 12,782 | 8 / 77,034 |
  | packed vectors | 4 / 8,249 | 141 / 10,261 | 732 / 30,821 |
  | the image | 108,224 | 166,456 | 790,750 |

  Not tried: a slot no kept code reads by name needs no value, nor what only such slots hold an
  object -- sound by the kept forms' names alone, as the globals are left out.

- Spring's hello world: the run 3.6-4.9 s, the fold 13-21 s (329,144 walks of 140,710 contexts,
  1,168 of 15,065 tests decided, 5,591 tails cut, 3,192 functions dropped, 1,679 of 3,013
  globals kept); the image 164,487 bytes for 17,341 objects (383 closures, 1,046 literal
  strings, 8,345 made ones). The compile 91 -> 113 s, RSS 3.0 -> 3.3 GB.
- `rest-controller` reaches 18,390 of 20,486 functions: the annotated controller's request path
  (`ServletInvocableHandlerMethod.invokeAndHandle`, `DispatcherServlet.render`) is 1,731
  functions the hello world drops, so its gzip barely moves.
- No output grows for the image (2026-12-10, before the tag's name): 14 programs of
  `examples/java` at Preview 1, component and jar byte-identical, at closed 5 smaller (`shop`
  176,908 -> 103,218: a `main` that only prints leaves its text) and 9 identical;
  `size-report`'s 39 rows identical; the served corpus's inline programs smaller or identical.
  With the size rule (2026-12-11, against the weight on the same tree): `examples/java/mvcfn` at
  closed 484,349 / 167,908 -> 463,776 / 160,088 and `rest-controller` compiled unasked
  4,317,647 / 1,381,343 -> 4,222,981 / 1,387,351, the one output larger compressed; the other
  55 outputs of the 14 examples, `size-report`'s rows and the ten Workers the same bytes (the
  two Spring ones but the build's time). Every program kept is smaller deflated too but that
  one.
- Declined, and why: `hello-config` (reads a WIT config import as it starts), the served
  corpus's `files` (an unseeded `Random`), `shiori` (`%host-exit`); a program that starts no
  thread and serves nothing has no entry
  form (`hello-java`, `spring-di`). `hello-jdbc`'s Worker is compiled at `size`.

## What the non-Spring blocks cost and what pulls them (2026-12-18)

Measured on the integration of that day with `-Drontolisp.startup-image.fold.reached=FILE
-Drontolisp.startup-image.fold.edges=FILE -Drontolisp.startup-image.fold.stats=true
-Drontolisp.wasm.debug-func-sizes=true` (`stats=true` is what makes `reached` and `edges` be
written; `.debug=true` only prints the summary). `rest-controller` `Application` (start-up
kept, 2,922,950 / 1,052,056 B; code 1,567,780 B in 14,169 functions): names containing
`java.time.` 65,256 B / 615 functions (`format` 33,123 / 248, `zone` 8,082 / 51),
`java.text` 27,521 / 133 (`DecimalFormat` 18,646 / 64, `MessageFormat` 5,228 / 22),
`%REGEX-` in the name (lambdas included) 36,619 / 189 + `java.util.regex` 1,314 / 30,
`java.lang.annotation.Annotation.annotationType()%v` 8,782 / 1. `hello-mvcfn-spring`'s kept
module (size rule, 2,411,019 / 873,362 B; 1,284,416 B in 11,499 functions): 64,481 / 609,
27,529 / 134, 37,515 / 191 + 1,350 / 33 and 2,627 / 1.
- **The reflection tables carry most of `java.time` and `java.text`**: entry edges from
  outside the region are `%jdk-methods%3..%9` / `%jdk-tests` / `%class-*` (16,619 B of entry
  functions for `java.time`, 8,502 for `java.text`; 99.9% of `java.text` is reachable through
  them alone, "only tables" 4,235 B). Cutting the direct callers would drop almost nothing
  there.
- Direct entry calls: `org.springframework.http.HttpHeaders.<clinit>%run` ->
  `DateTimeFormatter.patterned`/`withZone`/`<clinit>`, `ZoneId.ofId`, and
  `DecimalFormatSymbols.new(Locale)`; `java.util.Conversions.Accessor` (the `%t` conversion of
  `java.util.Formatter`, gated by `namesConversion('t')`) -> `DateTimeFormatter.format`,
  `TemporalAccessor.getLong`/`query`; `java.util.TimeZone.region`/`host`/`getTimeZone(ZoneId)`
  (from `ServletWebRequest.<clinit>%run`, `ServletRequestMethodArgumentResolver.resolveArgument`,
  `StringUtils.parseTimeZoneString`) -> `RegionZone`/`ZoneChanges`; `java.text.MessageFormat`
  `format(String,Object[])` from `jakarta.servlet`'s `HttpServlet.service`,
  `Cookie.createErrorMessage`, `NoBodyOutputStream.write`, `ServletOutputStream.print` and
  SpEL's `SpelMessage.formatMessage` -> `DecimalFormat`/`ChoiceFormat`.
- **The tz data is whole in the Workers of annotated controllers although no request names a
  region**, and not for the default zone (none of a `--no-wasi` module's: java-frontend.md, "The
  default zone of a module with no WASI"); hello-mvcfn-spring's holds none ("The maps of a
  response"). What names a region computed where the program runs and is still reached after the
  fold (`fold.reached`, 2026-12-25): in rest-controller `HttpHeaders.getFirstZonedDateTime`, whose
  patterns read a zone's name (`zzz`), `TimeZoneEditor` / `ZoneIdEditor.setAsText` and
  `StringToTimeZoneConverter.convert`, through `PropertyEditor` and `Converter`; in Spring Boot's
  also logback's `DateConverter` and `DateTokenConverter`, log4j's
  `StatusLogger`, Boot's `TemporalAccessorParser` and Jackson's `JDKFromStringDeserializer` and
  jsr310 deserializers. Each is a table asked for a type no closed build can say is never asked.
- **What the regions cost** (raw / gzip -9 B, 2026-12-25, against a build noting none): 43,391 /
  39,343 in rest-controller, 45,098 / 40,996 in Spring Boot's, 31,428 / 28,092 in
  hello-mvcfn-spring while it held them. In the packed data the rules were 16.8-17.7 KB, the names
  written 9.3, the names read 4.6-5.4; the rest is code. Smaller tables since (java-frontend.md,
  "The encoding", "The names of every region") took 7,417 / 7,349 of rest-controller's
  (1,417,039 -> 1,409,622).
- RegExp: no single owner: Spring's `RegexPathElement.buildPattern`, `AntPathMatcher`,
  `CaptureVariablePathElement`, `StringUtils.parseLocaleString`, `InternalSpelExpressionParser`
  static init, `LogFormatUtils.<clinit>%run`, `ContentDisposition`/`DataSize`/`UriComponents`
  parse and the `%JAVA-CHAR-COMBO` Unicode-table entry each enter it directly; 7,624 B reachable
  through the reflection tables too.
- `Annotation.annotationType()%v` is a lowering-generated virtual dispatcher over the program's
  267 `.annotationType()` bodies (222 `...A$NNNN` annotation classes); 23 direct callers (Spring's
  annotation scanning, `AnnotatedElement.getDeclaredAnnotation`, `rontolisp.internal` annotations)
  and `%jdk-methods`. It is `JavaLowering`'s, not the fold's.
- The direct entries of levers 2 and 3 own almost nothing the tables do not: from the edges of
  `5eb717508` (`o23r4/base`), `java.time` 64,303 B / 603 functions is reached via direct
  entries 40,587 / 349, via tables 50,103 / 484, via virtual dispatch 8,309 / 122, via roots
  18,329 / 221 -- only direct 828 B / 5 functions, only tables 3,220 / 41, only dispatch
  1,966 / 23; `java.text` 27,521 / 133: only direct 0, only tables 4,235 / 15. Cutting
  `HttpHeaders.<clinit>%run`, `Conversions.Accessor` or `MessageFormat.format` can save at
  most those 828 B of `java.time`. Regex is the one with direct-only bytes: 37,933 / 219 in
  the module, only direct 7,592 / 36.

## Pinned by

`StartupImageTest`: the heap a start-up left made again from the image on the interpreter,
global by global with one object for each (closures' code but the fold's traps), the writes in
order, the globals no handler code reads left out, a text the start-up made held once, the
decoder holding the kinds of this heap only; a static regex `Pattern` whose loop of
alternatives ties its step to the body with a cell; the flag the start-up set deciding the
handler's test into a trap, the body of a heap closure no run calls a trap; what a method
called on an object read back from an array's copy calls kept, what the same method of an
instance the program kept to itself calls dropped, what a function asked two literal names
answers for neither dropped, no entry of a map compared, the constructor asked of a class
object the handler alone asks for that class's alone, what reading back a write through one of
nine arrays of one place leads to kept, what only a call no run makes (an argument never
returning; a built-in's too, `xored`, but not where one walk makes it, `mixed`) or an `if`
whose test never returns names dropped, what the objects in more arrays
than a function's walks keep apart lead to kept and none of them handed out (`Hidden`), what a
lambda the start-up made calls dropped beside more lambdas of one place than a value keeps
(`unsupplied`), the structure of a class only a start-up given arguments makes left out where
the handler tests for it, what follows a dropped call of a function returning only after a
later write kept (`afterWait`), a clause taking what a function throws only after a later
write kept in a function throwing anything (`lateCaught`), what a lambda the start-up made
calls kept apart from the lambdas made past `NEWS` (`rarely`, `viaAny`), what a test of a
text's character at a constant place no run passes leads to dropped and a test of a string
the run makes kept (`charred`, `charKept`), what the answer of a switch for another integer
leads to dropped (`keyed`), a record's `toString` the search over the classes' layouts calls
for what was handed out, no instance of whose class was, dropped (`K17`), what a null test of a
local a try assigned leads to dropped where no clause runs (`settled`) and kept where one may
(`untried`), what the test of an object of one array leads to dropped where another array's
group was written through (`grouped`, `groupKept`), what tests of a numbered object's
identity hash, a heap vector's length and a remainder of known integers no run passes lead to
dropped (`numbered`, `sized`, `remmed`; their `Kept` twins kept), what a test after a cast
of a class the cast's type excludes leads to dropped and a test of nil kept (`castAway`,
`castKept`), what a test of a class a string's, a class's or an interface's parameter excludes
leads to dropped and tests of null, of a class implementing the interface and of an `Object`
parameter kept (`wordTold`, `binTold`, `markTold`; `noneKept`, `lentKept`, `anyKept`), the call
initializing a class the start-up initialized dropped with the initializer and one only the
handler uses kept (`Early`, `Later`), what a
test of a match's text as a `String`, and a method taking it for one, lead to kept (`matchKept`,
`matchedKept`), what the fine walk's rules decide dropped, each by one function that stays where its rule
is off (`thrownAway`, `pickedAway`, `givenAway`, `keyedAway`, `askedAway`, `viewedAway`), what they may
not decide kept (`givenKept`, `unkeyedKept`: a key a run may take out, `anewKept`: two answers to one
question, `viewedKept`), a program holding every region whose requests ask for `GMT` left with no table
of them, what the
last link of a chain a join hands out calls kept (`linked`), and the call letting a waiting thread
into a monitor a trap in `%java-monitor-exit`; the clock's program runs
`intern()` of a text whose entry the image left out (`rareAgain`); the lowest long and the
text of an object of a class with no `toString` among what the heap holds; a literal no code
spells a piece of the decoder's text; `intern()`'s table without the constant of a function the
fold drops; the bytes naming hot objects (an array of one gate in each element), a map's table
as kind 15, the structure of a class only a dropped function makes left out; a start-up reading
the clock frozen with the build's time where it keeps minutes it divided as a `double`
(declined at `config`), its
readings in a unit -- seconds in an `int` past 2038, a deadline in a field, nanoseconds boxed,
milliseconds in an `int` -- and two `Instant`s of it (`now()`, `ofEpochMilli`) written again from
another instance's clock, a seed it made of the reading by integer operations computed again
and a calendar of the reading made again there (`seeded`, `calendar`), and no test of them
decided (`restamped()` kept), a reading's digits in
a `char[]`, an `Instant` half a second on, a value it compared and a calendar it set a field of
declined (`Digits`, `Ahead`, `Compared`, `Midnight`), a `--no-wasi`
module's `PORT` and file questions answered at `auto`, a component's `(int) nanoTime()` written
again from its monotonic clock and its minutes as a `double` declined; declined: one drawing entropy, one making an unseeded
`Random`, one that does not end; the module of a program whose heap outweighs its code byte for
byte the one of its start-up left, the first program's smaller than that, and the smaller
stored kept whatever it deflates to.
What the second thread's compile is given: `CompileWarningsTest` (its warnings held there,
placed and counted where released), `SourceProvenanceTest#theInnermostFrameToNoteALocationWins`
(a rewrite's position its own, a failure placed where adopted),
`LispMacroExpanderTest#fletDropsAnUnreferencedLocal` (its names those of the forking thread).
`FetchSpecE2eTest#javaHttpServer`'s
`closed` leg serves every program of the corpus from its image under node -- `started-at`,
compiled at a clock of years ago, answers there, and under `wasmtime serve`
(`component-closed`), that its seed and its calendar are those of the time the instance
started at, minutes ago at most --, and under
`-Drontolisp.fetch-spec.profiles=spring` Spring's six (`hello-mvcfn-spring`, `mvcfn-spring`,
`rest-controller`, `rest-controller-webmvc`, `spring-proxies` and `spring-boot-webmvc`).
