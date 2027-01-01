# Time / environment built-ins (`get-universal-time`, `get-internal-real-time`, `get-internal-run-time`, the universal-time codec and the local time zone, `uiop:getenv`, and the environment-enquiry family)

## The three time built-ins
- Return an **integer on every backend**. In `LispNames` / `PackageRegistry.CL_FUNCTIONS`.
- Interpreter/JVM: `JvmTimeCompiler` via a `systemOps` methodref map on `Ctx`. WASM
  (`WasmTimeCompiler`): WASI `clock_time_get`; under `--no-wasi` all three read ONE cell a
  host writes through `__ronto_set_time` and signal while unset
  (`.kb/wasm-export-no-wasi.md`). i64 normalized through `_int_new` (`.kb/wasm-bignum.md`).
- `get-universal-time` = Unix seconds + 2208988800; `internal-time-units-per-second` is a
  reader constant **1000** beside `char-code-limit`.
- `%nano-time` (2026-11-09, a CL internal): the monotonic clock in nanoseconds, the Clojure
  front end's `System/nanoTime` -- `System.nanoTime` on the interpreter and the JVM, the same
  `clock_time_get(CLOCK_MONOTONIC)` reading `get-internal-run-time` divides (no division) on
  wasm, the host cell under `--no-wasi`. Same compiler classes and `NoWasiLoadPathRefusals`
  `CLOCK` kind as the three.
- `%unix-nano-time` (2026-11-10, a CL internal): the wall clock in nanoseconds since the Unix
  epoch -- `ChronoUnit.NANOS.between(Instant.EPOCH, Instant.now())` on the interpreter and the
  JVM (exact in a long until 2262), `clock_time_get(CLOCK_REALTIME)` on wasm (the component
  adapter answers it from `wasi:clocks/system-clock`'s `now`, seconds and nanoseconds), the
  host cell under `--no-wasi`. Same compiler classes and `CLOCK` kind. Public API:
  `rontolisp:unix-time`, a prelude defun answering `(values seconds nanoseconds)` -- local-time's
  `%get-current-time` shape, which its tier-4 arm calls (`.kb/asdf.md`, local-time).
  `NoWasiLoadPathRefusals` and the `--no-wasi` signal report both as `rontolisp:unix-time`.
  Pinned by ci-spec `time-functions` (a nonzero fraction among three readings) and
  `NoWasiLoadPathRefusalsTest#theClockIsNamedAsAHostObligationRatherThanARefusal`.
- WASM clock/environ *imports* exist in both modes to keep import indices identical; the
  component's `environ_*` imports are DEAD WEIGHT kept because the fifteen preview1 slots
  (`IMPORT_FUNC_COUNT`) are index-pinned. **Pinned does not mean closed**: a WASI function
  the backend did not import before is added as an APPENDED import, not a sixteenth slot,
  and then costs nothing on a program that does not reach it (`.kb/wasm-import.md`, "This,
  not a new index-pinned preview1 slot" -- `args_sizes_get`/`args_get` and `fd_seek`).

## `uiop:getenv` is a LISP definition over a per-backend primitive
- Public name = `uiop-os.lisp`'s defun: consults the `(setf (uiop:getenv x) v)` OVERRIDE map
  (prelude `%getenv-override` / `-set` over `%getenv-overrides`), falls back to
  `rontolisp::%host-getenv` (`LispNames.HOST_GETENV`), the name every backend lowers. A write
  must be an overlay because no host lets a process rewrite its own environment
  (`.kb/uiop.md`).
- **Spelled `uiop:getenv` and ONLY that** — there is deliberately no `cl:getenv`.
  `LispNames.GETENV` / `LispNames.UIOP_GETENV` (`"UIOP/OS:GETENV"`); `PackageRegistry` exports
  from `uiop/os`, re-exports from `uiop`, keeps it OUT of `CL_FUNCTIONS`.
- Preview 1: `_getenv` (`WasmGetenvRuntimeBuilder`) fetches the whole environment above `HEAP_PTR`,
  whatever its size, and scans it (`.kb/wasm-linear-memory-layout.md`).
- `--component`: `environment.lisp` over wit-imported `wasi:cli/environment@0.3.0`
  (`eval/EnvironmentLibrary`). `WasmExprCompiler` does NOT dispatch the name in component
  mode, so a skipped splice is a COMPILE error, not a runtime undefined function. The WASI 0.3
  **service** world carries no `wasi:cli/environment`, so `WasmComponentBuilder` binds
  `get-environment` from the base block (`BLOCK_INTERFACES`) and as an appended
  `appendUserImports` instance for serve; the import is conditional on a `uiop:getenv` call.
- `%host-environ` (Scheme's `get-environment-variables`, the Java subset's `System.getenv()`) lists the whole environment as
  "NAME=value" strings, the one shape every backend can answer. Interpreter: `LispEvaluator`
  (with `%host-getenv`, over `setEnvironmentVariables`, default `System.getenv()`); JVM: an
  `_environ` helper over `System.getenv()` (`JvmEnvironRuntimeBuilder`, gated on the name);
  Preview 1: **`_getenv` called with a nil name**, an extra arm built only for a program naming
  the primitive (`WasmGetenvRuntimeBuilder.build(listing, ...)`), so no new function slot
  and every other module keeps its bytes; `--component`: the `environment.lisp` defun over
  `get-environment`, spliced per NAME. `--no-wasi`: `_getenv` is nil, for a name and the listing.
- `%host-argv` rides the same seam: `uiop/image`'s command-line family is one
  `uiop-image.lisp` definition over `LispNames.HOST_ARGV`. Preview 1 uses an `_argv` helper
  over `args_sizes_get`/`args_get` as APPENDED user imports (no preview1 slot moves).

## Universal-time codec and the local time zone
`encode-universal-time` / `decode-universal-time` / `get-decoded-time` are `LispPreludeLibrary`
defuns: era-based proleptic Gregorian integer arithmetic, exact at any year, `days*86400 +
h*3600 + m*60 + s + zone*3600` with **25567** as the 1900->1970 day offset.
`get-decoded-time` is in `LispMacroExpander.passesMultipleValues` (its tail is a call; without
the entry its eight extra values died at every caller -- `LispPreludeLibraryTest` only catches
a literal `values`).

**A missing `time-zone` is the LOCAL zone, DST included (since 2026-10-24; GMT before).**
One per-backend primitive, `%local-time-offset` (`LispNames.LOCAL_TIME_OFFSET`, CL_INTERNALS):
Unix seconds in, `offset-east-seconds * 2 + (dst ? 1 : 0)` out. The prelude's `%local-zone`
clamps the argument to +-8.64e12 s (a JS `Date`'s range) so every host can answer.
- decode: `time-zone` returned = STANDARD zone, west-positive hours, rational
  (`(/ (- (if dst 3600 0) east) 3600)`), `daylight-p` = the dst bit -- CLHS's one-hour-DST
  model, SBCL's exact formula (Lord Howe's 30-minute DST reads `T -10` like SBCL). The wall
  clock uses the real total offset.
- encode without a zone: SBCL's two lookups -- the zone at the wall-clock HOUR read as UTC,
  then at the instant that guess names; gap/overlap times land where SBCL's do (checked
  against SBCL 2.6.5 for New York 2026: 02:30 on 03-08 -> 3981940200, 01:30 on 11-01 ->
  4002499800, the EDT reading).
- Interpreter: `eval/LocalTimeZone.offset` (`ZoneId.systemDefault()`). JVM:
  `JvmLocalTimeRuntimeBuilder`'s `_localTimeOffset`, the same three java.time calls emitted into
  the class, gated on the name (no travelling runtime class: `-o X.class` stays one file).
  Browser playground: `src/web/.../Target_LocalTimeZone` -> `BrowserTimeZone` (JS `Date`;
  DST = offset east of min(Jan, Jul)). The native-image binary is the interpreter: GraalVM
  reads `TZ` at run time.
- WASM: `eval/LocalTimeLibrary`, spliced right INSIDE the prelude (keyed on the codec's
  SURFACE names, so the prelude then supplies what it needs; prunable). Three arms:
  Preview 1 / `--component` = `localtime.lisp`, a guest-side reader of `TZ` -> TZif file under
  `TZDIR`/`/usr/share/zoneinfo` (v2+ block + footer POSIX rule) or a POSIX rule string, `TZ`
  unset -> `/etc/localtime`, nothing readable -> UTC; read once per run. `--native` = a
  `rontolisp:wasm-import` of the runner's `rltime.local_offset` (`(i64) -> i64`, the host C
  library's `localtime_r`; `rontolisp-native/runner/src/localtime.rs`). `--no-wasi` = UTC.
  A module the playground runs takes the `--native` arm (`CompileFrontend.Options.pageHosted`),
  answered by `web/BrowserModule` in `BrowserTimeZone`'s encoding, so both routes of the page
  answer one zone (`web/playground-check.js`, under `TZ=Asia/Tokyo`).
- **Why the runner and not the guest reader under `--native`**: the stub preopens `/`, but
  `/etc/localtime` is an ABSOLUTE symlink on macOS (`/var/db/timezone/...`, and
  `/usr/share/zoneinfo` itself is one) and on Debian/Ubuntu; cap-std refuses to follow it and
  `path_readlink` refuses an absolute target (`.kb/read-load-streams.md`). Measured
  2026-10-24: `(open "/etc/localtime" ...)` under `wasmtime run --dir /` answers nil. The
  same wall stops plain `wasmtime run` with `TZ` unset -> UTC; `--env TZ=<name> --dir
  /usr/share/zoneinfo` works (the host resolves the preopen's own symlink).
- Remaining host differences (documented in `guides/clock-and-random.md`): the JVM does not
  parse a POSIX rule `TZ` (it becomes the fixed offset at JVM start); JVM zone data is the
  JDK's tzdb, WASM/native's the system's. Measured 2026-10-24 on macOS against SBCL 2.6.5 over
  UTC, Asia/Tokyo, America/New_York, Australia/Sydney, Asia/Kolkata, Australia/Lord_Howe,
  `EST5EDT,M3.2.0,M11.1.0`, `JST-9`, TZ unset: `--native` identical everywhere; interpreter/JVM
  identical except the POSIX rule; Preview 1/component (with `--env TZ --dir zoneinfo`)
  identical except TZ unset.
- Size: a `.wasm` asking for the local zone carries the reader (+2,258 B on a one-line decode,
  7,638 -> 9,896 B). A program whose every call passes a LITERAL zone (`(decode-universal-time t 0)`,
  HTTP dates) gets the UTC arm instead, so it imports nothing new (no env, no file reads).

## `rontolisp:random-bytes`
Cryptographic sibling of `random` (`Math.random` on interpreter/JVM): a prelude defun over the
per-backend `rontolisp::%random-byte` primitive. Interpreter = process-wide
`java.security.SecureRandom`; JVM = `_randomByte` from `JvmSecureRandomRuntimeBuilder`, gated
on a reference so an entropy-free program never loads `java.security`; WASM = low byte of WASI
`random_get`.

## `sleep`
`LispMacroExpander.expandSleep` does the shared `(round (* n 1000))` conversion and the
non-positive guard, ending in `%SLEEP-MS`. The wait is per backend: interpreter/JVM park
(`JvmSleepCompiler`'s `Thread.sleep(J)`, pool entries minted at the call site); Preview 1 (so
`--native`) calls `_sleep_ms` (`FUNC_SLEEP_MS`, `WasmIoRuntimeBuilder.buildSleepMsBody`), which
blocks in WASI `poll_oneoff` on one relative monotonic-clock subscription; `--no-wasi` SIGNALS
at call time naming `sleep`, argument still evaluated (`WasmExprCompiler`), because its clock
only moves on a host write -- unless `--host-timer`, where the host waits
([wasm-import.md](wasm-import.md)); `--component` is NOT a lowering but the spliced `wait.lisp` DEFUN
(`eval/WaitForLibrary`, triggered by `rontolisp:wait-for` OR `sleep`) FORCING a
`wasi:clocks/monotonic-clock` timer future through `rontolisp::%future-force`.

Preview 1 detail (since 2026-11-06; it spun on `get-internal-real-time` before, a core per
wait, and `usocket:wait-for-input`'s 10 ms polls made every `--native` socket wait one):
- `poll_oneoff` is an APPENDED import (`.kb/wasm-import.md`), fd_write's shape so no type is
  added, gated on what Pass 2 EMITTED (`Ctx.sleepCompiled`, set by the `%SLEEP-MS` site), not a
  source scan, so `_sleep_ms` is never the nil stub where a sleep compiled. A module compiling
  no sleep imports nothing new even at `--optimize=off`; one whose sleep site is unreachable
  loses the import to the shaker.
- `_sleep_ms` loops on the monotonic clock around the poll: a host that wakes early, or
  refuses the poll and returns at once, is polled again for the rest, so the interval always
  elapses -- at worst by the old spin. Counts past an i64 of nanoseconds (limb tier included)
  wait the i64 maximum.
- Measured 2026-11-06: a 2 s sleep took 2.03 s user CPU spinning and 0.04 s blocking (plain
  `wasmtime run`; `--native` 0.00 s), and a `--native` `usocket:wait-for-input` on a quiet
  socket for 2 s 0.01 s. Under wasmtime 49 fuel a 0.5 s spin burned 100-200 M against a
  start-up of ~17 M, which `WasmLispCompilerIntegrationTest#sleepBlocksOnPollOneoffOnPreview1`
  turns into a 40 M budget.

The component arm must stay a FORCING defun: `await` is legal only at top level or inside
`async-defun`/`async-lambda`, a lowering would run too late for the async pass and yield a
`#<FUTURE>`, and only a defun makes `#'sleep` work. `#'sleep` is in
`BuiltinFunctionWrappers.REFERENCE_GATED_FUNCTIONS` — ungated it would put `(sleep x)` into
EVERY component. Accepted cost: the host timer puts the module in async (therefore EH) mode.

## Introspection helpers and `time`'s stream (2027-01-01)
- `time` writes its `; Elapsed real time: N ms` line to `*trace-output*` (ANSI time.1-.8;
  before it wrote to standard output). A compiled program that calls `time` gets the standard
  variable `*trace-output*` declared by `injectMvSpillGlobal` (it starts holding `t`), and
  `StartupBuiltins.VARIABLES` lists it so the startup image reads the module's own.
- **A word as common as `trace`, `time` or `room` selects nothing by being mentioned**: only a
  call does (`CallSiteWalk.anyCall`), or for a function the name as a function value. `java.lisp`
  has a parameter named `trace`, and by the mention every Java program carried the trace
  runtime: java-http +3,220 bytes (+2,502 gzip), hello-servlet +7,608 (+6,369). Pinned by
  `LispPreludeLibraryTest#bareClNamesStillSelectTheirPreludeEntry` and
  `RedefinedDefunsTest#aLiteralWriteNamesTheDefinition`.
- `room` prints one line (`Room: dynamic memory statistics are not available.`) on
  `*standard-output*` and answers nil; its optional argument is accepted and ignored.
- `file-author` answers nil on every backend (a string needs a host the WASI targets have
  not); a wild pathspec signals `file-error`.
- `user-homedir-pathname` is `#P"/"` without a `HOME`: a WASI module is given none by default,
  and CLHS has a call without a host never answer nil.
- `disassemble` checks a function designator (function, symbol, `(setf name)` or `lambda`
  form), prints a placeholder line and answers nil: the compile paths hold no code at run
  time.
- `yes-or-no-p` and `y-or-n-p` ask on `*query-io*`. The prompt's control goes through
  `(format *query-io* "~? " ...)`: on the compile paths `#'format` as a value takes the `t`
  `*query-io*` holds for its own `t`, standard output, not for the terminal.
- `proclaim` of a quoted proper list is nil on the compile paths and the checked form only
  where the specifier is computed or malformed (`expandProclaim`, `%proclaim-check`): a dotted
  specifier is a `simple-error` on all four backends (`proclaim.error.3`-`.11`). Its `special`
  proclamation still reaches compile-time collection; a computed one declares nothing.
- **`trace` puts a wrapper in the function namespace**, and its entry of `%traced-functions%`
  is `(key name reader wrapper . function)`. On the compile paths a traced name is one of
  `RedefinedDefuns`, and its definition forms (nested ones too, `NestedDefunNamespace.install`)
  bind it through `%trace-defined`, which changes the function behind the wrapper; the
  interpreter does it in `LispEvaluator.bindDefinition`. A name whose function is not its
  entry's wrapper was written since, and `untrace` leaves it. The entry's closure reads the
  name by its literal spelling: a run-time name would root every function of the program. A
  wrapper whose entry ended has nil in its own place and is transparent, so a function value
  or a generic function metaobject that holds one prints nothing. ci-spec
  `trace-wraps-the-function-a-name-has` is SBCL's output. Differences kept: a macro is not
  traced, `compile` of a traced name drops the trace, and no `eval` row exists. One use:
  12,603 bytes (6,383 gzip) at `--optimize=size`.
- `%proclaim-check`, `%trace-*` and the other new internals are `CL_INTERNALS` (not
  `ImplementationNames`, which is for `%` names outside that set).
- ANSI rows passed, interpreter / JVM / wasm (2027-01-02): `environment` 200 / 182 / 182 of 210,
  `eval-and-compile` 307 / 307 / 306 of 318, `files` 87 on each. The 18 more the compile paths
  fail in `environment` are definitions in a computed `eval`.

## Environment-enquiry family (CLHS 25.1.5)
**All nine are CONSTANTS, and only `machine-type` differs between backends.**
`LispPreludeLibrary` defuns, so `#'software-type` is first-class. `lisp-implementation-type` =
`"rontolisp"`; `lisp-implementation-version` = `Version.getVersion()` BAKED into the prelude
source at class-init (equals `(getf (rontolisp:version) :version)`); `software-type` =
`"Unix"`; `machine-type` = `"JVM"` / `"WASM32"` via the one per-backend piece
`%target-machine-type`; `software-version`, `machine-version`, `machine-instance`,
`short-site-name`, `long-site-name` = `nil`.

**The host is NOT consulted anywhere, including interpreter and JVM**:
`System.getProperty("os.name"/"os.arch")` are deliberately unused — a compiled `.class` runs on
a machine the compiler never saw, and a run-time query would break emitted-output determinism.
Everything unknowable answers `nil`, never a fabricated string.

## Tests
Local zone: `LocalTimeLibraryTest` (the guest reader against java.time around every
transition 1972-2045, POSIX rules, the arms), `LocalTimeZoneTest` (interpreter, JVM, Preview 1,
component as child processes under `TZ`, against SBCL's lines),
`NativeOutputE2eTest#theLocalTimeZoneIsTheOneTzNamesAsWasmtimeGivenTheZoneFilesDecodesIt`, the
runner's `localtime::tests`, ci-spec `time-functions` (TZ-independent round trips).
`LispEvaluatorTest#evalGetenv`, `#bareGetenvIsNotACommonLispFunction`,
`#evalSleepParksAndReturnsNil`, `#environmentEnquiryFamilyAnswersPerBackendConstants`;
`JvmLispCompilerTest#compileAndRunGetenv`, `#compileAndRunSleep`;
`Jvm/WasmLispCompilerTest#namestringHalvesNstringCaseAndEnvironmentEnquiry`;
`WasmLispCompilerTest#getenvInServeModeImportsWasiCliEnvironment`,
`#getenvInBaseComponentBindsTheBlocksEnvironmentInstance`;
`WasmLispCompilerIntegrationTest#componentGetenvFromWasiEnvironment`,
`#preview1GetenvDoesNotCorruptNewline`, `#sleepBlocksOnPollOneoffOnPreview1`,
`#componentSleepUsesTheHostTimerInsteadOfSpinning`; ci-spec
`getenv-does-not-corrupt-newline`, `clack-enablement-builtins`,
`namestring-halves-nstring-case-and-environment-enquiry` (its `expectedByBackend` carries the
one `machine-type` divergence).
