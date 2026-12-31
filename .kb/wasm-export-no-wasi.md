# `rontolisp:wasm-export` (host-callable Lisp functions) + `--no-wasi` reactor mode

> JVM twin: [jvm-export.md](jvm-export.md) — `rontolisp:jvm-export` + `--no-main`; shares
> `compiler/BoundaryType` and the exact-or-trap rule.

`(rontolisp:wasm-export 'name :as "alias" :params '(T...) :returns T)` exports a top-level `defun` as
a host-callable WASM function. `LispNames.WASM_EXPORT`, `rontolisp` package, not CL standard. `:as` =
`Decl.exportName()` (default the Lisp name). No-op on interpreter/JVM. Under `--component` an export
is core-exported then lifted -- sync canonLift by default (WAVE-invokable), scalars option-free,
`:string`/`:s-expr` via the canonical string ABI, an I/O-bearing body needing `:async t` or it traps;
ignored outside `--component`, rejected under `--no-gc --component` (`.kb/wasi-component.md`).

## Boundary types

`compiler/BoundaryType`, WIT spelling (`:s8`..`:u64`; `:int`/`:long` = permanent parse-time aliases
of `:s32`/`:s64`). Table + exact-or-trap range rule: `.kb/wit.md` ("The integer boundary") -- export
boundary and WIT world are one contract.

- <=32-bit integer <-> i32 via `_int_new` on GC (i31 if it fits, else boxed exact,
  `.kb/wasm-bignum.md`), outbound through `emitNarrowIntResult`'s exact lane (`_int_val`, the
  declared range enforced on the i64) with the f64 lane only for a float/ratio result
  (`.kb/wit.md`, "The integer boundary"); `:s64`/`:u64` <-> i64 on every backend, u64 >= 2^63
  traps.
- `:float` <-> `TYPE_FLOAT` f64; `:bool` <-> nil/t i32; `:string`/`:s-expr` <-> `(ptr,len)` in linear
  memory; omitted/nil/`:void` returns = void.
- `:bytes` (both directives, GC core modules only): `(unsigned-byte 8)` vector, no UTF-8,
  caller-passes-the-buffer -- trailing `(ptr,cap)`, answers the FULL length as one i32
  (`.kb/wasm-import.md`).
- **`:float` is f64 deliberately**; there is no internal f32 (`WasmLispCompiler.TYPE_FLOAT =
  struct{f64}`). Renaming it is a silent ABI break -- an f32 boundary must be additive
  (`:single`/`:f32`).
- IMPORTS are deliberately narrower: `WasmImportCompiler.KNOWN_PARAM_TYPES` =
  `{:s32, :float, :bool, :string, :s-expr, :bytes}`. Widening is its own change (`.kb/wit.md`).

## Export names

`WasmExportCompiler.checkNames`, from both compilers before anything is emitted: a name two
exports give is refused, and so, where the core module exports its memory (every core module,
the reactor component), is one of the module's own: `memory`, `_initialize`, `_start`, and
the helper namespaces `__ronto_` and `cabi_`. Until 2026-11-24 (l94) both compiled to a module
every engine refuses ("Duplicate export name"), the Java reactor's method named `memory`
among them. `am.ik.wasm.ExportDef` refuses a second export of one name too, the backstop.
Pinned by `WasmExportCompilerTest.anExportNameTheModuleExportsAlreadyIsRefused` (both
backends).

## Emission

- `WasmExportCompiler` parses + emits wrappers; helpers `WasmExportRuntimeBuilder`; wiring
  `WasmLispCompiler` (Pass 1 collects `Decl`s from `topLevelExprs`, validates name-exists/arity,
  builds `ExportPlan`s).
- Memory types add `__ronto_alloc` (bump allocator) + `_string_from_mem` after lambdas at
  `FUNC_USER_BASE + numDefuns + numLambdas`, so `FUNC_*` stay fixed; a data segment seeds
  `HEAP_PTR_ADDR` so host calls work without `_start`.
- `--no-gc`: the internal integer IS i64, so `:s64` pins param/return to i64 (no
  `i64.extend_i32_s`/`i32.wrap_i64`) -- an explicit `S64` branch in
  `NoGcWasmCompiler.compileWrapperBody`, `boundaryTy` falling through to INT, `requireSupported`
  rejecting only `:s-expr`. A `:string` parameter's `(ptr, len)` must come from the
  exported `__ronto_alloc` (the full in-place contract: `.kb/no-gc-scalar-wasm.md`,
  "Boundary").
- **Pass-through wrapper elision** (`NoGcWasmCompiler.isPassThroughExport`): every param and the
  return crossing identically (`:s64` over inferred i64, `:float` over inferred f64 -- the only two
  needing neither range guard nor narrowing) AND `Mem.used()` false => the export names the internal
  function directly. A `:long` return over an inferred f64 body still gets a truncating wrapper.

## `--no-wasi` (reactor mode)

CLI `--no-wasi`; `WasmLispCompiler.builder().noWasi(true)`. No `wasi_snapshot_preview1` imports,
so a host instantiates with no import object. Init entry exported as `_initialize` (reactor ABI)
instead of `_start`, keyed off `noWasi`; a tree-shaker root either way. **Index stability**: the nine
WASI import slots (indices 0-8, `IMPORT_FUNC_COUNT`) are filled with internal stubs carrying the SAME
type indices, so every `FUNC_*` constant stays valid.

**THE rule** (the invariant; the slot list is its consequence): a stub may answer when the answer is
*true of this module*; it may not answer when answering invents a value the program cannot tell from
a real one. A value the HOST hands over is not an invention.

| slot | behaviour |
| --- | --- |
| `fd_write` | SINK: `*nwritten = iovs[0].len`, errno 0; a host import under `--host-output` |
| `environ_sizes_get` / `environ_get` | EMPTY environment: 0 vars, 0 bytes, errno 0; no caller, `_getenv` is a nil body |
| `path_open` | errno 44 `ENOENT` |
| `fd_close` / `fd_readdir` | errno 8 `EBADF` |
| `random_get` | SplitMix64 over `RANDOM_STATE_ADDR`; a host import under `--host-random` |
| `fd_read` | `unreachable` — answering would invent input |
| `clock_time_get` | `unreachable`, BACKSTOP only — clock built-ins read `HOST_TIME_ADDR` |

**A reactor that quits** is refused (`uiop:quit needs a host exit call ...`) only where a
`%host-exit` reference survives the pruner: `ExitLibrary.process`, the one exit splice, runs
after `LibraryDefunPruner` on every target. Ahead of the pruner, a spliced library's quit no
export reaches -- `java.lisp`'s `System.exit` and thread ends, named under every Java
program -- refused the module, and gave a Java component a `wasi:cli/exit` import.

The two `unreachable` bodies are stack-polymorphic, so one shape fits every signature. `random` no
longer CALLS its slot (inlined at the draw site, `.kb/random.md`); only `--host-random`'s seeding
call reaches it. Bodies in `WasmIoRuntimeBuilder` (`buildNoWasiFdWriteSinkBody`,
`buildNoWasiEnvironSizesGetBody`, `buildNoWasiRandomGetBody`, `buildNoWasiErrnoBody`,
`buildNoWasiHostForwardBody` for the two opt-ins); the emit loop
is the `if (this.noWasi)` block in `WasmLispCompiler`'s code section. **Trap**: emitters pass ONE
iovec and drop the errno, so a caller looping on `*nwritten` needs a wider stub. The sink is what
lets `clack:clackup` load on a reactor (`.kb/clack.md`). Pinned WHOLE, all nine bodies byte for byte,
by `WasmExportCompilerTest.noWasiStubsAnswerWhereverThereIsATrueAnswerAndTrapWhereThereIsNot`; also
`noWasiModule*` in `WasmLispCompilerIntegrationTest` and the `--no-wasi` leg of
`examples/cloudflare-workers/`.

## `--component --no-wasi` = a reactor component that imports nothing

The core module keeps the Preview 1 no-WASI contract (stubs, fd_write sink,
`NoWasiFilesystemStubs`, `DATA_BASE_OFFSET` 256) but declares/exports its OWN memory, keeps
`TYPE_START` at `() -> ()`, exports NO `run`/`_initialize`, and carries a core start section
(`WasmWriter.writeStartSection`, between export and code; the shaker roots and renumbers
it) naming `_start` -- or `_lit_init`, which calls `_start` behind the literals it builds, in a
module with a literal inside a function (every shape of module has that start section then:
`.kb/wasm-gc-strings.md`, "A literal is one object"). **Top-level forms run at instantiation** -- the one component shape where an `--invoke`d export
sees `defparameter` globals assigned.

- `WasmComponentBuilder.buildReactor`: no import block/adapter/mem module at either `--optimize`
  level; core module 0 -> core instance 0 -> per-export alias/type/lift/export via
  `appendFuncExports`, every cursor 0; string boundaries lift over the core's own memory + its
  `cabi_realloc`/`cabi_post_*`. `--emit-wit` = `WitEmitter.VARIANT_REACTOR` (`nogc` empty world).
- `Ctx.component` = `component && !noWasi`; `Ctx.noWasi` feeds reject messages;
  `Ctx.reactorComponent` = the raw shape `Ctx.component` deliberately reports as false; `asyncMode`
  off. The CLI gates the five wasi:*-binding library splices (http/wait/sockets/stdin/environment) as
  ONE decision (`spliceBackend` = `WASM_GC` for a reactor) and the compiler enforces it
  (`componentImports` non-empty + reactor = an error naming the interface; so does a world whose
  exports name a resource the component would import, [wit.md](wit.md), "A resource the
  component imports"); serve + `--no-wasi` = a ctor hard error. `reactor = noWasi || noGc` in the CLI, so `#+rontolisp-reactor` selects the
  reactor branch under the component too.
- **Trap**: a trap in a top-level form kills INSTANTIATION; no `_initialize` exists to wrap in
  try/catch, so what a top-level form may hit is decided by the stub policy.
- Plain `--component` and plain `--no-wasi` outputs stay byte-unchanged. Pinned by
  `componentNoWasiIsAReactorThatImportsNothing`, `componentNoWasiReactorRecordsTheEmptyWorldWit`
  (both optimize levels), the `componentNoWasiReactor*` invoke tests; jco `--instantiation sync -b 0
  --bindgen-enable-wasm-exnref` output instantiates with `{}` on plain node.

## `wit-export :reactor t` = a reactor that keeps its WASI imports (2026-11-24, l85)

A plain `--component` is a command: `run` (an async lift of `_start`) runs the top level, and a
world's exports sit beside it. A host that `--invoke`s an export, or a component composed with
it (`wac plug`), never calls `run`, so an export reading a top-level global finds it unset
(measured: `(defvar *n* 5)` read by an export traps, a `defparameter` list reads as nil; a Java
static field read the same way traps with `cast failure`). `:reactor t` on the directive
(`WitExportDirective.Directive.reactor`, `CompileFrontend.Result.reactor`,
`WasmLispCompiler.Builder.reactor`) makes the exports the entry points, the top level run at
the first call instead:

- **The init-once flag is serve's**, generalized (`Ctx.initOnceGlobalIndex`, until then
  `serveInitGlobalIndex`): a `mut i32` after every other mode global, so every other output is
  byte-identical; every export wrapper (`WasmExportCompiler.emitBody`, `ctx.reactor`) sets it
  and calls `_start` before its body, the flag set BEFORE the call as serve's is. `_start`
  answers nonzero when an uncaught condition escaped the top level (after its report), and the
  wrapper then traps: nothing is left for an export to run on.
- **No `run` is lifted** (`WasmComponentBuilder.build(.., run)`): the export wiring takes the
  indices the run alias/lift (one core and one component function) and the run instance plus
  its export (two component instances) took -- the GOTCHA in [wit.md](wit.md) ("an instance
  EXPORT consumes an instance index"); `T_RUN_FUNC` is not declared. `--emit-wit` prints the
  base world without `export wasi:cli/run` (`WitEmitter.VARIANT_BASE_REACTOR`), byte-identical
  to `wasm-tools component wit` (`WitOracleE2eTest`, a flat and an interface export).
- **Why not the `--no-wasi` reactor's start section**: a core start function runs before any
  task exists, so it cannot call the adapter's WASI imports; a call can (a sync export prints
  through the adapter, measured). The cost: the top level must not wait on the host there.
- Refused by the CLI on a WASI command module (Preview 1 without `--no-wasi`, `--native`): its
  one entry ends the instance. `--no-wasi` and `--no-gc` outputs are reactors already; the
  interpreter and the JVM ignore the option.
- Measured (2026-11-24, wasmtime 51.0.0): `examples/wit/rust-calls-lisp/counter.lisp` 11,657 B
  as a command, 11,611 B as a reactor, which imports nothing (no print); a program with a
  `defparameter` and a top-level `format` answers `--invoke` after the top level printed once.
  Pins: `WasmLispCompilerIntegrationTest.componentNoWasiReactorRunsTopLevelAtInstantiationAndInvokesExports`
  (both reactors), `WitOracleE2eTest.gcMixedFlatAndInterfaceExportsMatchWasmToolsByteForByte`,
  `WitExportInlinerTest.aWorldIsRefusedAnOutputThatCannotExportIt`.

## `rontolisp::%trap`: a program that ends as a process does (2026-11-24, l95)

A reactor has no process, so `uiop:quit` there is a compile error (`ExitLibrary`). A Java
program cannot be told "return from the export instead": what its `main` left uncaught,
`System.exit` and a wait refused by name all end it through `%host-exit`. `exit.lisp`'s
reactor arm, spliced for a program holding the Java run time alone, is
`(defun %host-exit (c) (rontolisp::%trap))`; `%trap` (`LispNames.TRAP_INTERNAL`, a case of
`WasmExprCompiler`'s `rontolisp:` chain, WASM only) is the bare `unreachable`, which no
`handler-case` takes and after which no cleanup form runs. Measured under the generated
`worker()`: the call throws `RuntimeError: unreachable`, the glue answers `500 internal
error`, retires the instance and instantiates anew for the next request -- a counter in a
static field read 1 again. The report written before the trap goes to the `fd_write` sink,
so nothing tells the host why -- unless the build says `--host-output` (below, l99), which the
two Java Workers do (`.kb/java-frontend.md`, "A server as a reactor").

## Randomness, the clock, and the host opt-ins

SplitMix64 (golden-ratio gamma + two xor-shift-multiply rounds) over the 8-byte cell at
`RANDOM_STATE_ADDR`; its zero start state is a valid seed, so no data segment seeds it. EVERY wasm
build draws from it (`.kb/random.md`); a build with a host seeds from eight `random_get` bytes on its
first draw. `--no-wasi` alone keeps the fixed start state -- unseeded, every instance walks the same
sequence, which is inside the CL contract. The entropy API is deliberately NOT served from it:
`rontolisp::%random-byte` (behind `rontolisp:random-bytes`) and `%random-long` (behind the Java
subset's `SecureRandom` and `UUID.randomUUID()`) lower to a call-time error under `--no-wasi`.

- **`__ronto_seed_random (i64) -> ()`**: a `--no-wasi` CORE module exports a one-instruction hook
  overwriting `RANDOM_STATE_ADDR`; call it before `_initialize`, early enough for a library's
  LOAD-TIME `(random ...)`. An EXPORT, since a core wasm import is not optional and would break
  instantiation with `{}`. Emitted when `noWasi && !component`, after the memory helpers
  (`memoryHelperCount`: only COMPUTED wrapper/ABI bases shift), `(i64)->()` type at `abiTypeBase`.
  NOT on the reactor COMPONENT (top level runs at instantiation, so there is no window before the
  load-time draws). **Seeding does NOT re-enable `random-bytes`** -- SplitMix64 is invertible from
  one output.
- **`__ronto_set_time (i64) -> ()`**: the twin, writing nanoseconds since the Unix epoch (preview1's
  `clock_time_get` unit) into `HOST_TIME_ADDR` (cell 224, 8 bytes, under the `DATA_BASE_OFFSET=256`
  headroom, no data segment -- zero-initialized memory IS the unset state).
  `get-universal-time`/`get-internal-real-time`/`get-internal-run-time` read THAT cell
  (`WasmTimeCompiler.compileFromHostCell`). **While the cell is zero the three built-ins SIGNAL** --
  a catchable condition naming the operator and the hook, under an `i64.eqz` guard; zero is 1970, an
  answer a program could not tell from a real one. The clock does not advance between host calls,
  matching a Worker's request-frozen clock; a Worker's host (the generated `worker.js`, httpbin's own
  `index.js`) calls the setter before `_initialize` and once per request. Emitted independently of the
  seed hook (`--host-random` retires that one and leaves this one), sharing its type; NOT on the reactor
  component (different refusal message via `Ctx.reactorComponent`). **`sleep` refuses on `--no-wasi`**
  -- it imports no timer (Preview 1 blocks in `poll_oneoff`) and its clock cannot advance during
  a call -- unless `--host-timer` (below).
- **`--host-random`** (first opt-in out of the zero-import contract): the module-local generator is
  SEEDED from the host on its first draw and `rontolisp:random-bytes` takes the host's bytes one at a
  time -- the property the flag exists for. Slot `FUNC_RANDOM_GET` becomes a forwarding body
  (`WasmIoRuntimeBuilder.buildNoWasiHostRandomGetBody`) over ONE injected import
  `env.random_get(buf, len) -> errno` (module `env`, preview1's signature, so no WASI function is
  imported); the other eight stubs are untouched. Appended LAST in `hostImports`, reusing the fixed
  `TYPE_INTERN` `(i32,i32)->i32` rather than appending a type, so program import ordinals/bytes and
  `abiTypeBase` are untouched. `seedRandom = noWasi && !component && !hostRandom`;
  the gate of the two entropy primitives becomes `ctx.noWasi && !ctx.hostRandom`. Rejected without
  `--no-wasi`, with `--component`, and (in the CLI) with `--no-gc`.
- **`--host-output`** (2026-11-24, l99): the twin for `fd_write`. The slot forwards its four
  parameters to `env.fd_write(fd, iovs, iovs_len, nwritten) -> errno` (preview1's signature, on
  the slot's own `TYPE_FD_WRITE`), appended after `--host-random`'s import; the shake drops it
  from a module that never writes. `outputSink = noWasi && !hostOutput` replaces `noWasi` in the
  three report gates (`uncaughtReportPad`/`uncaughtTrapPad`, `entryReportOnly`,
  `unreadReports`), so the top level reports what escapes it as Preview 1 does (measured: a
  top-level `(error "boom ~a" 42)` in an EH-mode module prints `Unhandled condition: boom 42`
  under node, as `wasmtime` prints it for the Preview 1 module; outside EH mode both trap bare).
  An export still traps unreported, as on Preview 1. `--emit-js-glue` IMPLEMENTS the import
  (`HostGlueEmitter.Surface.output`): descriptor 1 to `console.log("%s", line)`, 2 to
  `console.error`, any other EBADF; one streaming `TextDecoder` per descriptor (a character split
  between writes is one), a line not yet ended flushed by a microtask -- so what a call wrote
  before it trapped is shown, after the glue's `handle-request failed` line. Refused like
  `--host-random`: without `--no-wasi`, with `--component`, and (CLI) with `--no-gc` or a
  non-`.wasm` output, and with `--native`. A build without the flag is byte-identical
  (`hello-servlet` 801,347 B either side of the change). Cost (2026-11-24, `--optimize=size`,
  raw / `gzip -9`): `hello-servlet` 801,347 / 198,302 -> 802,835 / 199,121; `hello-mvcfn`
  1,026,977 / 244,557 -> 1,028,473 / 245,087; a Java `main` that prints and throws 3,606 ->
  46,919 (default `--optimize`; cause not measured). Pins:
  `WasmExportCompilerTest.aHostOptInForwardsItsSlotAndHostRandomRetiresTheSeedHook`,
  `aHostOptInIsRejectedWhereThereIsNoSlotToRoute`,
  `WasmImportCompilerTest.hostOptInsJoinTheOrdinalSpaceLastAndHostRandomIsTheOnlyImportOnItsOwn`,
  `underHostRandomTheEntropyApiReachesTheHostAndAnUnusedImportIsStillShaken`,
  `HostGlueEmitterTest` (the two Java Workers' glue), `JavaReactorTest` (an export's output under
  node), `FetchSpecE2eTest#javaHttpServer`'s reactor leg (the log and `reactorReports`).
- **`--host-sockets`** (2026-11-25, m44): `rontolisp:tcp-*` at the host's sockets, the
  `tcp.*` imports of `compiler/HostSockets`, spliced only for a program naming a socket
  (`SocketsLibrary`) and answered by `--emit-js-glue` over `connect()` of
  `cloudflare:sockets`; three of them suspend. Refused without `--no-wasi`, with
  `--component`, `--no-gc`, `--native` and `--reentrant`. All of it:
  [tcp-sockets.md](tcp-sockets.md), "A reactor's sockets".
- **`--host-timer`** (2026-11-25, m01): the host waits for the module, through JSPI.
  `eval/HostTimerLibrary` splices `rontolisp:wasm-import` directives (`compiler/HostTimer`):
  `env.sleep(ms: :float)`, `:async t`, which `sleep` lowers to where it is declared
  (`WasmExprCompiler`: `(* seconds 1000.0)`), the call keeping the module; and for the Java
  run time `env.idle(token: :s32, at: :s64)`, `:async t`, a call that gives the module up
  until `env.ring(token)` or `at` (ns since the epoch, 0 for none), its wrapper lowering the
  re-entry guard around the host call; `env.wake(at: :s64)`, the host to call the
  `__ronto_turn` export at `at` (0: at once) where the run time's threads have something left
  with no call idling. The host moves the clock before each returns. Every
  export and `_initialize` are entered through `WebAssembly.promising`, so a top-level sleep
  is no load-path refusal there (`NoWasiLoadPathRefusals.warn` drops the `SLEEP` line under
  the flag) and the two are no `:async t` obligation either (the build prints the flag's own
  line). `--emit-js-glue` implements the four (`.kb/wasm-import.md`). Refused without
  `--no-wasi`, with `--component`, `--no-gc`, `--native`, `--reentrant`, and without `-o`. A
  module without the flag is byte-identical. The Java design: [java-frontend.md](java-frontend.md),
  "A server's waits through its host".
- **`--host-fetch`** (second opt-in): splices a LISP lowering (`eval/HostFetchLibrary`) whose
  `rontolisp:wasm-import`s ride the ordinary synthetic-defun machinery, appended after the program so
  program import ordinals are unchanged -- `env.fetch` (`:string :octets`->`:string`) and
  `env.readResponseBody(ptr, cap) -> i32` (`:bytes`, `:async t`), the reply BODY out of band. Same
  guards as `--host-random`; the BUILD prints the standing host obligation (a synchronous `env.fetch`
  is always valid; a `WebAssembly.Suspending` one requires `promising`-entered exports and serialised
  calls). A build that never fetches gets no splice and no import. `.kb/fetch-http.md`.
- Pins: `noWasiCoreModuleExportsTheHostSeedHook`, `noWasiCoreModuleExportsTheHostClockHook`,
  `noWasiModuleSignalsForTheClockAndForRealEntropy`,
  `noWasiModuleRefusesToSleepInsteadOfSpinningForever`,
  `hostRandomForwardsTheRandomGetSlotAndRetiresTheSeedHook`,
  `hostRandomJoinsTheOrdinalSpaceLastAndIsTheOnlyImportOnItsOwn`,
  `underHostRandomTheEntropyApiReachesTheHostAndAnUnusedImportIsStillShaken`
  (`WasmImportCompilerTest`). With the hook set, `get-universal-time` =
  `floor(Date.now()/1000) + 2208988800`, `get-internal-real-time` = `Date.now()`.

## The build names every refusal the load path can reach

`compiler/NoWasiLoadPathRefusals`. A refusal is a call-time condition, right for a call SITE; from a
TOP-LEVEL form nothing catches it and output is a sink, so the host sees a bare
`RuntimeError: unreachable` naming nobody. `WasmLispCompiler.compile` runs an AST reachability pass
under `--no-wasi` (right BEFORE `NoWasiFilesystemStubs.rewrite`), emitting ONE `CompileWarnings.warn`
line per primitive: operator, source position, the chain that reached it, the way out where there is
one. Where a hook exists (clock, entropy/`--host-random`, `Kind.FETCH`) the line is a build-time HOST
OBLIGATION, not a refusal. GC backend only; output untouched, the pass only prints.

Roots = every top-level form that is not a `defun`/`defmethod`/`defmacro`/`defgeneric`; edges =
OPERATOR position plus an immediately-applied `(lambda ...)`. Binding forms
(`let`/`let*`/`do`/`do*`/`flet`/`labels`/`macrolet`/`symbol-macrolet`, and slot lists) are walked
structurally so `(let ((app ...)))` forges no edge to `(defun app ...)`. `rontolisp:async-defun` is a
DEFERRED head, `async-lambda` a value like `lambda` -- else every fetch-capable handler is falsely on
the load path. Five approximations:

1. A function VALUE is not an edge (`#'app` into `lack:builder`) -- keeps EXPORT-only refusals quiet.
2. A `handler-case` protected form / `ignore-errors` body is not reported (the guard propagates
   through call edges; a definition later reached UNGUARDED is re-walked). `Kind.STDIN` reports even
   when guarded -- every other refusal is catchable.
3. A `defstruct`/`defclass` slot initform counts as load-time -- the one shape a name-based graph
   cannot reach (lack reaches `(get-universal-time)` in `cookie-state`'s `expires` default); the line
   names the definition.
4. A `with-open-file` BODY is not walked, mirroring the rewrite below, else clack's
   `(read in nil eof)` reports a stdin trap the module does not contain.
5. A call edge carries the SHAPES of the actual arguments (`compiler/ArgumentShapes`), bound to the
   callee's parameters; a `typecase`/`etypecase` clause (or `if`/`when`/`cond` test that is a
   `typep`) whose type a known shape cannot have is not walked. `ArgumentShapes.Shape` is a set of
   kinds of value, INSTANCE (`(make-instance 'class)`, disjoint from `pathname`) one of them, or
   UNKNOWN (satisfies EVERY type, prunes nothing); what a form's is, `compiler/ProgramShapes` says
   ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "What a form says of its
   value").

**A wrong prune is a missed refusal**: memoization keys on shapes as well as name and guard; a
`flet`/`labels` body is walked at its CALL SITES with shapes bound, plus once with nothing known if
taken as `#'name`; a name rebound outside the modelled scoping (`dolist` variable, `loop` `with`,
`setq` target) drops to UNKNOWN for the whole body.

- **An application a `lack:builder` composes states its shape** (it is a `reduce` over functions), so
  the `WITH-OPEN-FILE` line via `CLACK:CLACKUP -> CLACK:EVAL-FILE -> CLACK::%LOAD-FILE` is printed for
  one built over a path or over a middleware nothing is known of, and for none built of `#'f`s, lambdas
  or lack's own keywords. hello-clack with `:accesslog` or `:backtrace` prints nothing; with
  `(:session)` the clock's obligation, with `(:static ...)` trivial-mimes's `BUILD-MIME-DB`, both
  true. A shape `ProgramShapes` has no rule for is UNKNOWN and keeps the line: the answer to a false
  one is another rule, never a name.
- The same predicate takes the branch OUT of the module under `--optimize`
  (`compiler/DeadTypeBranchPruner`, `.kb/optimize-dead-code-elimination.md`). A position is missing
  when `PackageResolver` rebuilt every cons of the form (`.kb/source-positions.md`); it falls back to
  the innermost SURVIVING located ancestor.
- Pinned by `NoWasiLoadPathRefusalsTest`, notably `aBranchTheArgumentRulesOutIsNotOnTheLoadPath`,
  `aTopLevelVariableStatesItsShapeTooAndARebindingRetractsIt`,
  `anApplicationMiddlewareWrapsStatesItsShapeToo`,
  `aNameTheBodyRebindsCannotCarryTheCallersShape`. The `examples/cloudflare-workers/*` builds of a
  `worker.lisp` print no load-path line, and `ExamplesE2eTest`'s `wasm-reactor` legs, one of a
  `lack:builder`, hold every example to no `WITH-OPEN-FILE` one.

## Filesystem: `with-open-file` / `open` lower to call-time error stubs

`compiler/NoWasiFilesystemStubs`. `WasmLispCompiler.compile` rewrites every reachable
`(with-open-file ...)` / `(open ...)` form in a code position (`CallSiteWalk`: quoted data, lambda
lists and binding lists excluded, so lispresen's `(defun fenced-box (open close ...) ...)` keeps its
parameter; `open` left alone when the program defines its own `(defun open ...)`) -- into `(progn <path-expr> (error "... requires WASI; a
--no-wasi module has no filesystem"))`. It SIGNALS, it does not fabricate a stream, and does not make
`path_open`'s errno redundant: the errno backstops what the rewrite cannot see (`probe-file`,
`directory`, `load`, an `open` reached through `funcall`).

**Ordering**: the rewrite runs FIRST, right after `flattenTopLevel`, so every downstream scan
(`usesRead`/`usesEval`, EH mode, the funcall-dispatch gate) reads the program actually compiled --
the `read`+`eval` inside clack's dead `%load-file` no longer drags the reader+eval runtimes into
every Worker module (`.kb/optimize-dead-code-elimination.md`). WASM `--no-wasi` only.

**The front end leaves the bodies out ahead of its splices** (`withoutBodies`, in `CompileFrontend.expand`
right behind user-macro expansion). The splices take in what the program names: for the `(read in nil eof)`
of that body the prelude brought its `read`, `%rd-feature` and `%read-from-string-full`, and
`EvalReferences` a `#'read-from-string`, all of which name `read` past the rewrite. They held the
funcall-dispatch gate open and `DeadTypeBranchPruner` declined, so clack's whole file loader stayed.

- The `with-open-file` form stays without its body: the load-path warning and the rewrite read it.
- **An open that may answer nil keeps its body** (`:if-does-not-exist`, or a key that is no literal): the
  start-up run at compile time answers it nil and runs the body (`.kb/startup-image.md`; `localtime.lisp`).
- Packages are unresolved there: `PackageResolver.currentPackageRereadsClName` tells a package's own
  `with-open-file` apart.
- Pinned by `NoWasiFilesystemStubsTest#withOpenFileKeepsItsPathAndDropsTheBodyItCouldNeverRun`.

Raw / gzip -9, `--optimize=size`, 2026-12-28:

| Worker | before | after |
| --- | --- | --- |
| hello-clack | 155,717 / 87,423 | 150,111 / 83,000 |
| httpbin-clack | 160,928 / 90,463 | 155,581 / 86,109 |
| hello-ningle | 588,919 / 287,393 | 583,648 / 286,131 |
| httpbin (no such form) | 72,648 / 37,719 | the same bytes |

**Non-call `open` positions** (measured 2026-12-22): `CallSiteWalk` already excludes binding
lists and lambda lists, so `(let ((open nil)) ...)` and `(defun f (open) ...)` keep their binding
and `(open ...)` inside them still stubs. Pinned by
`NoWasiFilesystemStubsTest#aVariableNamedOpenIsNotACall` (extended with those exact shapes and
calls inside them; 5 tests, 0 failures).

## Host arena API on the GC backend

A memory-EXPORTING module (`memoryHelpers && !component`; `--component` uses the canonical
`cabi_realloc`/`cabi_post_*` instead) also exports `__ronto_alloc_mark () -> i32` /
`__ronto_alloc_reset (i32) -> ()`, the wasm-GC counterpart of the `--no-gc` pair
(`.kb/no-gc-scalar-wasm.md`). Host input buffers are untraced linear memory, so a resident host
allocating one per call grows memory forever.

- Bodies `WasmExportRuntimeBuilder.buildAllocMarkBody`/`buildAllocResetBody`, appended after
  `__ronto_alloc`/`_str_from_mem` (`helperFuncCount` 4: only COMPUTED wrapper/ABI bases shift),
  signatures at `abiTypeBase` (exclusive with the component string-ABI block).
- **The pop is guarded**: `HEAP_PTR_ADDR` is a stack pointer over the PERMANENT interned-symbol byte
  pool (`.kb/wasm-gc-strings.md`), so `__ronto_alloc_reset` does
  `HEAP_PTR = max(mark, RT_INTERN_HEAP_ADDR)`; cell 172 is the pool's high-water mark, written by
  `_intern` in host-arena modules only, so every other module's `_intern` is byte-identical.
- Stateless, so it nests, and a stale mark cannot corrupt anything. The `--no-gc` automatic
  scalar-return reset is deliberately NOT ported (cons/closures/hash/global `setq` exist here).
- **Re-entry guard**: a module whose host import may SUSPEND (`wasm-import :async t`, or
  `--host-fetch` with fetch used) can be re-entered while a call is parked (JSPI), and the arena
  bracket cannot survive that -- interleaved marks are not nested marks, and a `(ptr,len)` result
  sits at un-advanced `HEAP_PTR` until the host reads it. Every export wrapper of such a module sets
  a guard global on entry (a second entry TRAPS) and clears it on return; a module that cannot
  suspend is byte-identical. `.kb/wasm-import.md`.

## The boundary RESOLVES a future its target answers

An export declares a scalar/string, so a target answering a FUTURE -- the settled `TYPE_P1_FUTURE` a
degenerate async body produces outside asyncMode (`.kb/async-await.md`), or the one a
`wasm-import ... :async t` wrapper builds -- must be resolved before the unbox, **or the wrapper
casts the struct to the declared type and traps with `illegal cast` on the very first call**.

- `WasmExportCompiler.emitBody` calls `_p1_future_await` right after the target call; the
  `--component` wrapper's `asyncTarget` poll/`_sched_loop` branch is the same courtesy; the reactor
  transport's `rontolisp::%future-force` (`http-reactor.lisp`) is the by-hand spelling.
- **DYNAMIC, not keyed on the target being an async-defun**: a plain defun handing back someone
  else's future has the same problem, and `_p1_future_await` passes a non-future through -- one
  unconditional call, no `ref.test`. Costs bytes only on a module that can hold a future at all
  (`Ctx.p1Futures`), nothing elsewhere, including a `:void` export whose value is dropped.
- **asyncMode (`--component`, non-reactor) makes the SAME dynamic decision**: the gate is
  `Ctx.asyncFuncBase >= 0`, so every asyncMode export polls and a callback-lifted export takes the
  callback driver unconditionally. An export whose target IS an async-defun stays byte-identical.
- asyncMode async-defuns are excluded from `Ctx.inlinableDefuns` (`.kb/wasm-int-fusion.md`): the
  fusion inliner splicing a one-form async-defun's raw body into a synchronous caller made `futurep`
  answer NIL and masked the trap.
- Pinned by `WasmExportCompilerTest.anExportResolvesADegenerateFutureOnlyWhereOneCanExist`,
  `WasmLispCompilerIntegrationTest.preview1ExportResolvesTheFutureItsTargetAnswers`,
  `anExportHandsBackAnAsyncImportsFutureWithoutForcingItByHand`,
  `componentExportResolvesTheFutureItsTargetAnswers`,
  `componentAsyncDefunKeepsItsFutureThroughASyncCaller`, ci-spec
  `async-future-survives-a-synchronous-caller`.

## Tests

`WasmExportCompilerTest` (structural, no Docker); `WasmLispCompilerIntegrationTest`
(`wasmtime --invoke`); `WasmImportCompilerTest`; `NoWasiLoadPathRefusalsTest`. Limitations: README
"Exporting Lisp functions". Component typed exports: `.kb/wasi-component.md`. Unfinished: memory-ABI
CI.

## Both hooks are DROPPED from a module whose program cannot use them

The two setters above are emitted on every `--no-wasi` core module the emitter builds, and every
`--optimize` level but `off` then drops the ones the program cannot use. On a module that draws no
random number and reads no clock that is **65 bytes** -- two bodies, two function-section entries and
two names in the export section -- out of 1,723, and the export names are 41 of it.

An export is a root, so a tree shaker can never reach this on its own: the hook survives precisely
BECAUSE it is exported. Nor is the decision a call graph question -- nothing calls a setter, the cell
is the whole channel between it and its reader, and `random` is INLINED at the draw site
(`.kb/random.md`), so there is not even a reader function to ask about. What decides it is the same
kind of OBSERVATION `WasmTreeShaker.DroppableDataRange` already makes about data: a hook is kept when
some function that survives the shake WITHOUT it -- any function but the hook's own body, which names
the cell it writes by construction -- holds an `i32.const` equal to the cell address where it may be
an address.

`WasmTreeShaker.HostCellHook(exportName, cellAddress)` is the vocabulary;
`WasmLispCompiler.shakeCore` offers both hooks on every build shape (a build that exports neither has
nothing to decide) and the shaker runs a small fixpoint: root everything but the undecided hooks,
close the call graph, keep a hook whose cell a survivor names, repeat. Keeping a hook only widens the
survivor set, so it settles in at most one round per hook. A dead hook's export ENTRY goes with its
body -- an export naming a dropped function is not a module.

**The value alone does not tell.** 216 and 224 are small integers: 224 is 0xE0, the lead byte of a
three-byte UTF-8 character, in every module that encodes or decodes a string, and 216 a table's length.
What takes the constant does: an address is never computed with (the readers are `i32.const 224;
i64.load`, `WasmTimeCompiler`, and `i32.const 216; i64.load`, SplitMix64), so one in front of a numeric
instruction or `ref.i31`, or given last (`WasmLateConstants`), is a number. In front of anything else --
a call, a `local.set` -- it KEEPS the hook, the safe direction: `WasmConstantParams` may hand an address
to a merged body. What that leaves is about 36 B where a call takes 216 or 224 in a module that uses
neither cell. Rejected (2026-12-26):

- another address for the cell: the next emitter that needs that constant collides as silently;
- a reader function every clock read calls: by count 2 to 8 B more in a module with one read;
- the address in the load's memory operand (`i32.const 0; i64.load offset=224`): exact and as small, but
  for the generator's cell too it changes every wasm build that draws, on every target;
- a constant in front of a load only: exact as emitted, but a pass that moves the address then drops the
  hook of a module that reads the clock.

Measured 2026-12-26 over 91 modules (the Workers, the browser demos, 41 more examples, probes) against
the value alone: 47 lose the clock hook, 27 to 38 B each; the other 44, every one that reads the clock
among them, are byte-identical; no hook is kept without a reader. Raw / `gzip -9`:

| Module | Value alone | What takes it |
|---|---|---|
| httpbin | 75,749 / 37,964 | 75,713 / 37,940 |
| ring-hello-one-source | 154,394 / 79,349 | 154,357 / 78,197 |
| hello-servlet-one-source | 115,496 / 61,897 | 115,460 / 61,880 |
| hello-mvcfn-one-source | 138,325 / 77,671 | 138,288 / 77,654 |
| hello-blobstore | 106,649 / 57,754 | 106,612 / 57,724 |
| minesweeper | 41,727 / 16,793 | 41,691 / 16,770 |

The contract is unchanged: call the hook before `_initialize`. Pinned by
`WasmExportCompilerTest.anOptimizedModuleDropsTheHostHooksItsProgramCannotUse` (a program that crosses a
string keeps neither hook, one that draws only the seed hook, one that reads a clock only the clock hook,
`--optimize=off` keeps both)
and `WasmTreeShakerTest.dropsAHostCellHookNoOtherSurvivorReads`.

**Every host calls both through `?.`, the generated glue included**: a plain call of a dropped hook ends
every request in a `TypeError`. The glue is written from the declarations alone (`.kb/wasm-import.md`).
Rejected: a glue that calls the hooks the shake kept. A checked-in `worker.js` is then right for one
compile only, and which hooks a program keeps moves with every size change. Measured 2026-12-27: the
checked-in glue of nine of the eleven Lisp Workers called two hooks their modules had stopped exporting,
a 500 for every request, while its pin, compiled from a stand-in, stayed green. The `?.` calls cost a
module with no hook 241 to 360 B of JavaScript (comments aside), 81 to 114 B gzip. Pins:
`WasmHostGlueE2eTest.oneGlueFileServesEveryModuleOfItsDeclarations`; `WasmReactorBodyE2eTest`, which
drives two checked-in hosts under node over httpbin's module, exporting neither hook: the hand-written
`examples/cloudflare-workers/httpbin/src/index.js` and the generated
`examples/cloudflare-workers/httpbin-clack/src/worker.js`.
