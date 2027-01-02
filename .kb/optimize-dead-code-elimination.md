# `--optimize` (levels; dead-code elimination, WASM + JVM)

On by default in the CLI (`--optimize[=LEVEL]`). `WasmLispCompiler` / `JvmLispCompiler` / `NoGcWasmCompiler` builders all take a
`compiler.OptimizeLevel` through `optimize(...)`.

## The levels

| spelling | `eliminatesDeadCode()` | `prefersSizeOverSpeed()` | `assumesOneThread()` |
| --- | --- | --- | --- |
| `--optimize=off` — `NONE` | no | no | no |
| (absent), `--optimize`, `--optimize=default` — `DEFAULT` | yes | no | no |
| `--optimize=size` — `SIZE` | yes | yes | no |
| `--optimize=closed` — `CLOSED` | yes | yes | yes |

`CLOSED` pays with what the program may do: a program its assumption does not hold for is
refused by name where it runs. The one assumption so far is that no thread leaves a
function in its middle ([java-frontend.md](java-frontend.md), "One thread": the
`rontolisp-one-thread` feature, -41.7% on the Spring Worker); outside a Java program that
starts threads or serves on a Preview 1 or `--no-wasi` module its output is `SIZE`'s.

- **Invariant: the level-less compiler constructors are `DEFAULT`, not `NONE`** -- the browser
  playground (`RontoPlayground.compileJvm`/`compileWasm`) calls exactly those and has no flags.
  **A test asserting on the UNOPTIMIZED shape must say `OptimizeLevel.NONE` out loud.**
- **Invariant: the bare `--optimize` is `DEFAULT`**; an ABSENT flag is `DEFAULT` too
  (`OptimizeLevel.parse(null)`), and `NONE` is spelled `--optimize=off`. A near-miss spelling
  (`none`, `no`, `high`) is an `IllegalArgumentException`, never a silent `DEFAULT`.
- Those predicates ARE the level: `OptimizeLevelTest.everyLevelIsDistinguishableAndSpellable`
  fails if two levels answer both the same way -- **do not ship a level that is an alias**.
- **A VALUE, not a second flag**: `--optimize` stays an `OPTIONAL` entry of `CliOptionTable` (no following value) and the
  parser takes the `--key=value` form -- making it a `VALUE` would make
  `rontolisp app.lisp --optimize -o out.wasm` read `-o` as the level.
- Pins: `OptimizeLevelTest.theBareFlagIsTheDefaultLevel` / `theAbsentFlagIsTheDefaultLevel` /
  `theOffSpellingIsNoOptimizationAtAll`, `CliOptionsTest.theBareFlagKeepsItsEmptyValue`,
  `JvmLispCompilerTest.theFlaglessBuildIsTheOptimizedOneAndOffIsTheWayBack`.

### What `SIZE` declines
Speed-for-size trades, on at `off` and `default` alike. **wasm-GC**: integer expression-tree fusion
where it is not the smaller emission (`.kb/wasm-int-fusion.md`) and unboxed dual-representation
locals (`.kb/wasm-unboxed-locals.md`),
both switched by `WasmIntFusionCompiler.speedTradesEnabled(ctx)`; the smaller inline fast paths
(vector element access, `length`, defstruct predicates/readers, comparison fixnum arms, a `position` of a
character in a string, host string copy, `_hash`) each test `Ctx.prefersSize()` where the choice is a
site's ("A function written for its bytes" below) and `prefersSizeOverSpeed()` where it is the module's --
grep the names for the lists; and four
module passes in `shakeCore` (`prefersSize`) call one function where sites repeated a shape: the
operator register's, a null test's, a trusted read's and, last, any run of instructions (below);
a fifth makes functions the same but for their constants one, a sixth lets the calls that box
a last argument pass the `i32` (below), and a seventh makes functions the same but for their
callees one body taking those callees as `funcref` parameters (below). Six more turn dispatches
into tables: `WasmKeyedConstants`, `WasmLadderArms`, `WasmKeyedCallees`, `WasmTabledArms`,
`WasmKeyedFunctions`, `WasmTableParts` (below).
**JVM**: typed numeric loops (`.kb/jvm-typed-loops.md`), integer fusion + unboxed locals
(`.kb/jvm-int-fusion.md`) -- `Ctx.typedLoops`, `Ctx.intFusion` -- and the value tails' dispatcher
copy `_vtcd<n>` (`.kb/jvm-tail-bounce.md`). **`--no-gc`** accepts the level and emits byte-identical
output (`NoGcWasmCompilerTest.theSizeLevelIsADocumentedNoOpOnThisBackend`), as does any program
without those shapes (`JvmLispCompilerTest.theSizeLevelChangesNothingWithoutASpeedForSizeTrade`).

The size win is -34% to -54% (2026-12-11, `doc/en/compiling/wasm.md`'s table; -16% to -24%
before the repeated runs); the run-time price varies more than thirtyfold, because only INTEGER
arithmetic fuses. **A fused site that is the smaller emission is no trade**: the size
level measures each site and keeps those fused (`.kb/wasm-int-fusion.md`, "The size level: the
smaller emission of each site"); a Java `int` operation is one. `WasmLispCompilerTest`'s level
program uses a shadowed accumulator, so its sites keep their fallbacks and decline.
**The two wasm trades are ONE level, not two switches**: "fusion off / unboxed locals on" is
DOMINATED on both axes (larger than declining both, slower than keeping both).
`-Drontolisp.debug.norawlocals=true` still switches the locals alone.

### A function written for its bytes (every level)
**At a speed level, a function whose head declares `(declare (optimize (speed 0)))` is what the size level
makes of it** (2027-01-02; the two trades alone until then): `Ctx.prefersSize()` is true in it, as in a
leaf's cold copy ([wasm-int-fusion.md](wasm-int-fusion.md), "A leaf compiled twice"), and every choice made a
site asks that. Behind the emission `shakeCore` is told which functions they are (`Generated.sized`), and
four passes that make a repeated shape one function take it in those alone: `WasmNullTests`,
`WasmCheckedReads`, `WasmBracketedCalls` and `WasmOutliner.outlineAside`, beside the cold code of every
function. A lambda in one has its own speed. Still the level's: what is made of a module as one (the tables of
dispatches and of constants, the numbering of cells, the operands' merge) and a site's choice that goes with
it: the run of function values `WasmCountedArrays` takes, the check of `char`'s index (the shared reader
makes it at the speed levels), the sequence types' names as data.

- **Which are**: what runs once, or once a class, a locale, a zone or a file, and what a host's call
  outweighs; never what a loop calls for each element. The library's Java says it by `@Cold`
  ([java-frontend.md](java-frontend.md), "`@Cold`"), its Lisp by the declaration
  ([declarations-type-checks.md](declarations-type-checks.md), "The run time's own Lisp").
- **Measured**, raw / gzip -9, spring-di at the default level: 1,716,287 / 714,630 -> 1,617,062 / 706,451,
  of which the Lisp functions declared before 19,111 / 506, the library's marked Java 52,170 / 4,045, what
  makes an exception 8,979 / 1,320, the generated tables and the rest of the Lisp 11,722 / 134. 522 functions
  found under one name in both are 162,109 B -> 85,362 (71,390 at size, where the calls' indices and the
  tables of dispatches are smaller too). None of 31 programs is larger: java-server -1,198, hello-servlet
  -2,009 / +608, hello-clack -11,246, hello-ningle -14,268, Booking -19,658; the ci-spec corpus as one
  program 5,343,501 / 1,579,314 -> 5,324,873 / 1,578,775, at `off` -12,547 / -2,351, at size +7 / +5.
  Where the level prefers size no method declares it, and 42 rows of 42 (size, off, `--no-gc`) are the same
  bytes; what the library's own text changed: spring-di -87 / -15, its component +55 / -232 (a body of
  `TreeMap` moved into another caller), the Workers hello-mvcfn-spring the same bytes, rest-controller
  -17 / -6, spring-boot-webmvc -37 / -33.
- **Time**: a function of arithmetic and reads takes up to twice as long (`Macro` with the whole library at
  speed 0: 2.18 / 2.11, the least / the median), so the bound of it all -- the whole Java library at speed 0,
  spring-di 1,498,064 / 688,695 -- is not for the taking. What is taken: a program's start (spring-di's own run,
  120 rounds in turn) 0.97 to 1.04 / 1.01 to 1.02; a reflective call, a field's read, a construction 0.95 to
  1.03 of the least, `printf`, a decimal format and a message 0.99 to 1.06; a method looked up by its name,
  an annotation's first read, a class's members and `Locale.forLanguageTag` 1.3 to 1.9.
- **Not taken**: the operands of a `throw` in a function that is not cold (-1,518 / -571) and the
  class initializers with `%initialization` (-1,476 / -73): each a second emission within a body, or a
  function a program enters once whatever it holds.
- Pins: `WasmLispCompilerTest#theSizeLevelShrinksTheModuleAndTheDefaultLevelIsTheBareFlag` (the speed-0 programs), the four
  passes' own tests (a function that is not named stays as it is), `JavaLoweringTest`.

## Before the wasm shaker: the type-test fold and the forwarder redirect
`am.ik.wasm.WasmConstantGlobals.initialize` ("An object an initializer makes"),
`WasmRefTypeFolder.fold`, `WasmCallForwarding.redirect`, `WasmColdLiterals.build`
(`.kb/wasm-gc-strings.md`, "A literal is one object"), `WasmWriteOnlyGlobals.rewrite`
and `WasmPeephole.rewrite` run in that order in `WasmLispCompiler.shakeCore` ahead of
`WasmTreeShaker.shake` at every level but `off` (`.kb/wasm-ref-type-fold.md`: the licence, the
lattice, the numbers). All rewrite bodies in place and renumber nothing, so the claims below still
speak in pre-shake indices. `WasmCallForwarding.redirect` runs again behind `WasmUnusedParams` (same
file, "What follows it").

## Before the shakers: a `typecase` clause no call can select
Both shakers are name reachability, so neither can see a clause dead because of what the CALLER
passed. `compiler/DeadTypeBranchPruner` DELETES such a clause from the AST before Pass 1. Gated on
`eliminatesDeadCode()`; on wasm it runs **after** `NoWasiFilesystemStubs`, which closes the
funcall-dispatch gate on a clack Worker (its front-end half included, `.kb/wasm-export-no-wasi.md`) -- the
pruner declines while the gate is open. Shares
`ArgumentShapes.maySatisfy` with the `--no-wasi` build warning (`.kb/wasm-export-no-wasi.md`).
Pinned by `DeadTypeBranchPrunerTest`.

- **Deletion is the ONLY rewrite**, so no evaluation-order reasoning is needed; an
  `(if (typep x 'pathname) ...)` is left alone.
- A dropped clause of an `etypecase` or a `ctypecase` leaves its type behind, for the `type-error` of a
  value no clause takes ([error-handling.md](error-handling.md), "A value no clause takes"). A restart-mode
  `ctypecase` keeps every clause, for a stored value may be of any type; the compilers pass
  `usesRestartSystem(program)` to `prune`.
- A parameter's shape is the JOIN over EVERY call site, one that passes no argument for it included
  (UNKNOWN: the default's value); a name with two definitions, or also a
  `defmacro`/`defmethod`/`defgeneric`, is left alone; the pass declines entirely under
  `RuntimeNameProducers.anyNameResolvable`.
- **Any mention of a function's name but a call's operator and its own top-level definition is a use
  of it as a VALUE**, which states nothing: `#'f`, quoted data, a bare name in an option
  (`:print-function`, `:report`), `(satisfies f)`, a nested `defun`, and where the program holds a
  symbol builder or a `~/name/` directive any string that spells it, keyword or symbol of its name. A
  keyword put into `*features*` is the one exception: clack conses `:clackup` onto it, and counting
  that loses every clack Worker its prune. A `flet` local's `#'f` counts the same.
- Over-COUNTING a call site is harmless (it widens the join toward UNKNOWN), so the call scan is
  deliberately dumb; missing one is the unsafe direction, covered by the escape rules.
- A `labels` local's parameters stay unknown.

## What a form says of its value
`compiler/ProgramShapes` evaluates a form over `ArgumentShapes.Shape` -- a set of kinds, with the
functions one of them may be and what a list holds -- for `DeadTypeBranchPruner`,
`GenericDispatchNarrowing` and `NoWasiLoadPathRefusals`. It reads through the conditionals (a
`typecase` narrows the variable it tests, a `functionp` the read it repeats), `let`, a call of a
program's function (its last form over its parameters) or generic (its methods joined), a `funcall` of
a known function or closure, `list`, `remove-if`, `reduce`, and the `symbol-value` of a name an
`intern` assembles (`NameTemplates`: the join of every variable of such a name, how lack finds
`:session`'s middleware). Anything else, a recursion and what takes more than 2,000 steps is UNKNOWN,
which prunes nothing.

- **What a `reduce` can answer**: its initial value, always (the sequence may be empty), and what the
  function makes of the value so far and an element, until that adds no kind. UNKNOWN with a `:key`,
  a function or an element not known, a `:from-end` neither known true nor known false, and no
  initial value where the sequence may be empty or is bounded.
- **A name says something only while nothing in the program can make it mean something else**, or the
  JVM's and both wasm outputs answer wrongly in silence under `--optimize`, the interpreter and SBCL
  being right. A function: one definition, at the top level, of a body no `return-from` leaves; no
  local function, slot accessor or structure function of its name; no write through
  `fdefinition`/`symbol-function` that can name it. A top-level variable: one definition at any
  depth, no assignment, no binding, no `set`/`progv`/`makunbound`/`(setf symbol-value)` by a name
  that can be its. A parameter or a `let` variable: no assignment in its scope (a lambda list's
  defaults and, with restarts, `check-type`'s `store-value` assign too) and not special, a callee
  assigning those. What a list holds: only in the expression that makes it, since whoever else has
  the list can store into it.
- Every one of those conditions has a program that answered wrongly without it:
  `DeadTypeBranchPrunerTest.aClauseAValueNoCallSiteStatesCanSelectIsKept` is the table. Run, on both
  backends: `JvmDeadMethodEliminationTest.valuesTheCallSitesDoNotStateAnswerAsUnoptimized` and
  `WasmLispCompilerIntegrationTest.optimizedModulesPrintExactlyWhatTheUnoptimizedOnesDo`. A new rule
  here needs its row there.
- hello-clack with its application through `lack:builder`, `--no-wasi --optimize=size`, raw/gzip -9 B
  (2027-01-01), a builder being UNKNOWN before: no middleware 139,600/78,913 -> 137,818/78,016, one
  139,745/78,993 -> 138,024/78,114, two 139,828/79,072 -> 138,103/78,162, `:backtrace`
  139,655/78,877 -> 137,948/78,054, `:accesslog` 160,274/91,037 -> 159,633/90,675. The application
  handed over as it is: 137,982/78,072 -> 137,705/77,919, `clackup` composing one by a builder of its
  own; the other clack Workers lose 225-386 B. `:session`'s program `eval`s: nothing is pruned.

## A dispatcher branch no call site can select
The defgeneric twin (`.kb/clos.md`): `compiler/GenericDispatchNarrowing` joins `ArgumentShapes`
over every call site of each generic, and `generateDispatcher` omits each branch no site's shapes
may satisfy; the SHAKERS drop the then-unreferenced method bodies. Only an optimizing, early-bound
compile narrows (not the interpreter, `ShadowedBuiltins`, `--dynamic` or `NONE`).

- **Satisfiability leans permissive**: DEFAULT and EQL specializers always keep a branch; a CLASS
  specializer needs INSTANCE/UNKNOWN; a TYPE name defers to `maySatisfy`, except that INSTANCE
  satisfies ANY type name.
- **Escape rules** mirror the funcall-dispatch gate's probes: `#'g` outside the direct funcall/apply
  target position, `g` in quoted data, a `satisfies` or a user macro call's arguments, and -- only
  while a symbol BUILDER or a `~/name/` directive is present -- any string/keyword literal spelling
  `g`'s member name. `anyNameResolvable` or any async operator declines the analysis; so does a
  program that appends registry-derived runtimes after the slot fill (MOP family, `#'make-instance`
  as a value, symbol-function forwarders). Excluded wholesale (call sites synthesized in Pass 2):
  `cl`-symbol names, accessor/writer generics, `%`-internal names, gray-stream packages, short-form
  combinations, any generic with a nested method defun.
- **The liveness fixpoint**: only the method-body defuns of narrowable generics, and plain defuns
  whose every head-position reference sits inside such bodies, may be dead; everything else is live
  with UNKNOWN parameters. An `apply` with a literal target is a CALL SITE (leading arguments
  only), not an escape.
- Pinned by `JvmDeadMethodEliminationTest.anUnselectableGenericBranchAndItsMethodShakeOut`, its
  `WasmTreeShakerTest` twin, and a program in `optimizedModulesPrintExactlyWhatTheUnoptimizedOnesDo`.
  Open: async programs are declined wholesale; an EQL specializer is never ruled out; a
  struct-name specializer is undecided in the lattice.

## The wasm tree shaker
`am.ik.wasm.WasmTreeShaker` (language-independent) runs on the finished **core module** bytes --
**including under `--component`**, after `WasmImportInjector.inject` and before the component
wrapper is built. Reachability from the roots (exports + `_start`/start section) over the actual
`call`/`ref.func` immediates; drops the rest **including unused WASI function imports**; renumbers
every surviving function AND type reference. Reachability is exact: with `eval`/`load`/`apply` the
dispatch bodies contain real `call`s to every registered function. **This is the one place the
fixed-index invariant is deliberately broken**, and only because every reference site is rewritten
in lockstep.

### Type section
- **roots** -- each surviving function's and import's type, every tag (tag section copied
  verbatim), each SURVIVING global's value type and initializer, every type immediate in a
  surviving body.
- **edges** -- type-to-type references inside the type section.
- **a `rec` group is atomic**: its structural identity under wasm-GC canonicalization is a property
  of the whole group -- which is what makes `ref.test $limbs` discriminate against `TYPE_I32ARR`
  (the same `array (mut i32)` in a different group). Naming one member keeps them all.
- A `typeidx` is an unsigned LEB; a `heaptype`/blocktype is a signed s33 whose NEGATIVE values are
  abstract shorthands naming no definition (`WasmTreeShaker.RefKind`), so only non-negative heap
  types are rewritable. Two decoder gaps throw rather than emit a corrupt module: a
  `table`/`element` section, and the four GC ops carrying a `dataidx`/`elemidx` (the pass DROPS
  data segments). The backend emits none.
- Pins: `dropsTypesTheSurvivorsNoLongerName`, `keepsTheTypesAnEhModeModuleStillNames`,
  `WasmTreeShakerCorpusTest` (`wasm-tools validate` over the `ci-spec.yaml` corpus, both WASI modes).

### Global section
The backends emit one `(mut (ref null eq)) = null` per top-level Lisp variable whether or not the
program reads it.

- **roots** -- every IMPORTED global (its index is part of the host contract), every EXPORTED
  global, and every global a SURVIVING body reads or writes (`WasmSections.RefKind.GLOBAL`).
- **edges** -- a live global's initializer may name another global.
- A dead global's initializer may name a concrete type, whose whole `rec` group then retires with
  it: a shaken `(print 1)` carries no `rec` group at all, which is why
  `WasmLispCompilerTest.wasmContainsRecTypeGroup` asks the UNOPTIMIZED module.
- Pins: `WasmTreeShakerTest.dropsGlobalsNoSurvivorReadsAndRenumbersTheRest`,
  `keepsAnExportedGlobalAndTheOnesItsInitializerNames`.

### Host cell hooks: an export decided by who reads its cell
`WasmTreeShaker.HostCellHook(exportName, cellAddress)` drops an export that exists only so a HOST can
write one linear-memory cell, when no surviving function reads that cell. Claimants: the
`--no-wasi` setters `__ronto_seed_random` and `__ronto_set_time`; reasoning, fixpoint and pins in
`.kb/wasm-export-no-wasi.md`, "Both hooks are DROPPED from a module whose program cannot use them".

### Owned data segments
`WasmTreeShaker.OwnedDataSegment(segmentIndex, ownerFuncIndices)` names a segment whose bytes are
referenced exclusively by those functions, dropped when every owner is unreachable. **The shaker
cannot verify the exclusivity claim** (a linear-memory reference is an indistinguishable
`i32.const`), so it is the CALLER's invariant. Only claimants: the five Unicode character-class range
tables (`WasmCaseFoldRuntimeBuilder`: upper 4,830, lower 4,718, canon 4,872, isLetter 3,385,
digit 560 B; 18.4 KB total on JDK 25), each owned by its sole reader
(`_char_upcase`/`_char_downcase`/`_char_canon`/`_char_alpha_p`/`_char_digit`) -- owner
indices shifted by the injected host-import count, because the shake runs after
`WasmImportInjector`. Pinned by `orphanedCaseFoldTableSegmentsAreDropped`.

### String blob: droppable ranges
One segment holds the whole `StringTable` blob, so whole-segment ownership cannot express it.
`WasmTreeShaker.DroppableDataRange(segmentIndex, start, end)` cuts the range out and re-emits the
segment as one active segment per surviving run, **each at the address it already had**.

- **Candidacy is decided by OBSERVATION**: a range survives when any SURVIVING body or global
  initializer holds an `i32.const` in `[address, address + length)` -- **HALF-OPEN**, because no
  emitter produces a bare one-past-the-end pointer (the only computed pointer is
  `WasmLiteralPrint`'s `framed.offset() + 1`, interior) and a closed interval pinned every range
  whose end abutted a LIVE neighbour's start. An unrelated constant landing in a range only KEEPS
  bytes.
- **A constant `ref.i31` boxes at once is no citation** (2026-12-17, `WasmSections.scanInstr`): it
  is a value -- a fixnum, an id --, and no emitter boxes an address it reads through (a string's
  id is compared as a bare `i32.const`, `emitStringIdTest`). Counted, a dispatch's fixnum pinned
  whatever dead range it landed in, at an address that moves with every string before it:
  `%class-annotations%placed`'s place code 538,624 held `mvcfn`'s 808 B packed literal of
  `MethodWriter.STACK_SIZE_DELTA` (in `%initialization`, which the start-up image drops) the day
  its strings moved 32 bytes; Spring's hello world kept a 22,973 B literal of
  `unicode-normalization-tables.lisp` and the same 808 B. Measured (raw / gzip -9, the Workers'
  CLI build, `SOURCE_DATE_EPOCH` set; Boot by its pom's `worker` execution): `hello-mvcfn-spring`
  2,448,268 / 887,611 -> 2,424,367 / 876,487, `rest-controller` 2,941,070 / 1,054,210 ->
  2,940,060 / 1,054,052, `mvcfn` 2,527,035 / 913,897 -> 2,526,826 / 913,805, `spring-boot-webmvc`
  7,159,013 / 2,444,695 -> 7,157,037 / 2,442,909, `hello-blobstore` 222,283 -> 222,232,
  `spring-di` at size 1,799,875 -> 1,799,615, the size report's `zlib` -32 (optimize and size),
  `httpbin` -55, `httpbin-component` -47; the other Java Workers, the size report's other rows
  and the ci-spec corpus as one program (optimize, size) the same bytes. Pinned:
  `WasmTreeShakerTest#whatAnUnrelatedConstantEqualToABlobsBaseKeeps`, which pins the next as well.
- **Nor is a number** (2026-12-28): what an order comparison, a product, a quotient, a mask, a shift
  or a rotate takes (`WasmSections.takesNumber`), and one handed to a call that is written as a number
  (`WasmEmitHelper.number`: the shape `_arr_check_rank` takes, a class run's span). An address is
  added to, subtracted from or told equal; no emitter orders one against a table's. The shape is
  `given | operatorId << 8`, an address in any small module: 8,703 held 13 dead bytes of the httpbin
  Worker, and a dead report of 95 once the strings before it were 40 bytes fewer, so a module of 327 B
  less code and data was 50 larger. **An emitter that hands a call a number of 256 and up says so by
  `WasmEmitHelper.number`**: what the number holds changes with every string before it. Only there:
  it is longer until `shorten`, and the inliner moves no body over 64 B (a span in front of its
  `i32.lt_u` written so kept three programs of 669 from a move). Left in spring-di: 12 ranges, 260 B,
  held by a literal's length (`_lit_init`), an operand of `add` or `sub`, or a number handed to a
  call; none in the other programs of `error-handling.md`'s table.
- **A cut of fewer bytes than the segment it would open costs is written as zeros**
  (`rebuildDataSection`, 2026-12-22): the run before it goes on through the cut, by the exact
  bytes of the two shapes (flags, address, length: 6-8 B a segment; a tie splits). The memory
  is the same -- a cut reads as zeros either way, and a packed module's image is byte for
  byte what it was -- and a dead string is as absent. What made it due: the intern table's
  byte of a cut string, a cut of one byte.
- **A range may follow others** (`DroppableDataRange.followedBy`, `namedBy`): cut exactly when
  each of them is. For a byte a table holds of a string, which the table's reader must find zero
  where the string's bytes are, whatever cites either; and for a string that records of the data
  name, which a body's own citation keeps as well. The leaders stand in front of it in the list.
  All pinned by `WasmTreeShakerTest#aRangeProbedElsewhereStaysWhileItsOwnBytesAreStillCited`.
- **An instance layout is a candidate, and each text the layouts name follows them** (2026-12-30,
  `StringTable.addLayoutRecord`, `addLayoutText`): a record's address is in the body that makes or
  tests the instance. Two blobs hold such addresses where no scan sees them and pin what they name
  (`pinLayoutRecord`): the `#S` reader's directory and the image's instance maker's table. A new
  one owes the same, and its function is a reader of `WasmRefTypeFolder.Identities`
  (`WasmLispCompiler.layoutReaders`): a test for a layout nothing the module runs makes is false, so
  only what is made keeps a record ([wasm-ref-type-fold.md](wasm-ref-type-fold.md), "A number a struct's
  values are told apart by").
- **A closure's funcId is such a constant** (the `TYPE_CLOSURE` field is i32): on Preview 1 /
  `--no-wasi` the funcIds (~330 on a small program) fall inside the blob that starts at 256, so each
  live one keeps the string it lands in. Exact size equality across a funcId shift holds only under
  `--component`, whose data starts at 0x60000; the test
  (`WasmTreeShakerTest#aNameOnlyAFunctionNothingReachesSpellsHasNoCaseAndNoRow`) pins it there.
  **An i64 funcId does not pay**: no data section of the corpus shrank (a Worker's blob is nearly
  all live) and the code grew.
- **The COMPILER decides candidacy through a window**: `StringTable.attributing(true/false)`
  brackets passes 2a-2c, where a body's own `i32.const` is the only consumer;
  `StringTable.addBodyString` is the same grant spelled explicitly. **Interning with the window
  CLOSED retracts candidacy for good**, whichever came first -- which the `_lookup` rows, the
  `eval` special-form offsets and the reader's char-name / struct-directory tables rely on.
- **A baked packed-vector literal is a candidate too** (`StringTable.appendShakeableBlob`): a
  literal `(unsigned-byte 8|16|32)` table of 16+ elements, raw little-endian, never deduplicated.
  **The loop must take its base from an `i32.const`, not the load's memarg offset** -- the probe
  skips memargs, so a base hidden there would let the shaker cut a live table.
- **An OVERLAPPING entry is never a candidate** (`StringTable.addTailOf`): a cut range must own its
  bytes outright. Any future byte sharing owes the same rule.
- **TRAP: no generated string literal may spell a function name exactly.** `dispatchableFuncIds`
  reads a framed literal equal to a defun's name (or bare member name) as something `intern` could
  hand to `funcall`; shortening a dispatcher's `"No applicable method: X on "` literal to `"X"`
  grows the hello-clack Worker by ~11.5 KB, so it keeps the `" on "` separator
  (`LispMacroExpander.noApplicableMethod`).
- **A runtime table whose readers the compiler builds is decided by THOSE READERS, not observed**
  (`StringTable.appendReaderOwnedBlob`, `DroppableDataRange.readBy`): the fdlibm reduction tables
  (the `addressesTables` functions) and the operand-type operator table (`_type_err`), each kept while a
  registered reader (`StringTable.readBlob`) survives, and what `_fun_name` alone reads of the
  functions' names (`WasmFunctionNames.Span`) -- probed instead, a live constant equal to the
  base (chipz's `2048`) pinned dead tables. The table printer's 523-byte powers are the same
  shape as the case-fold tables: an `OwnedDataSegment` behind the character tables, owned by
  `FUNC_DEC_G`, so a module that never prints a float drops it without moving any other address.
  **Two obligations**: every body handed the base
  registers (for fdlibm,
  `WasmLispCompilerTest#everyFdlibmBodyThatCitesTheTablesIsOneTheShakerCountsAsTheirReader`), and
  `shakeCore` pins each reader against `WasmInliner`, which would otherwise move a small reader
  into its caller and leave the claim naming a function the shake kills. Pins:
  `anIntegerLiteralEqualToARuntimeTableAddressDoesNotKeepTheTable`,
  `WasmTreeShakerTest.whatAnUnrelatedConstantEqualToABlobsBaseKeeps`.
- **The runtime intern table** (`StringTable.internTable`) names a string by its length, a byte
  that FOLLOWS the candidate's range: string and byte are zeros together, and `_intern` passes
  a zero byte's string by ([symbol-runtime-api.md](symbol-runtime-api.md), "`_intern` is a hash
  table", which has the entry's shapes and which are never cut). A candidate first interned
  AFTER the snapshot is not in the table, which is why `T` is interned before it.
- **`_fun_name` is the inverse shape**: a name's bytes are decided by the table's reader, but a
  deduplicated name is also a symbol a live body builds (`VECTOR`, `-`), so `ownCitationKeeps` keeps
  it while any body cites it, and `StringTable.addFunName` claims only a name no OTHER blob pinned
  (`WasmTreeShakerTest.aRangeProbedElsewhereStaysWhileItsOwnBytesAreStillCited`: `type-of`'s
  `VECTOR` printed as NULs).
- **The printer prologue is not exempt**: `StringTable`'s constructor interns fixed entries plus
  `T`, each read by a RUNTIME body baking the offset as its own `i32.const`, so they go through
  `addBodyString` and stand or fall with those bodies.
- Pins: `dropsStringsOnlyDeadBodiesInterned`,
  `anInterningProgramOffersPerEntryRangesRowsFallingWithTheirBytes`,
  `dropsThePrinterPrologueNoLiveBodyReads`, `aBareOnePastTheEndPointerDoesNotKeepARange`, and
  behaviorally `optimizedProgramKeepsEveryStringALiveBodyStillAddresses` +
  `optimizedModulesPrintExactlyWhatTheUnoptimizedOnesDo` -- differential, because a wrongly-cut
  range prints garbage rather than trapping.

### The shake, twice (every level)
`shakeCore` shakes the module, sweeps the bodies left, and shakes again. The passes in front of
the first leave a handler nothing is thrown to, a store nobody reads and an object only dropped,
and each names a function, a type or an address. The sweep: `WasmIdleHandlers.drop`,
`WasmDeadEnds.mark`, `WasmUntargetedBlocks.unwrap`, `WasmLocalSink.sink`, `WasmPeephole.rewrite`.

- **The data is cut by the second alone, and must be cut there**: `WasmKeyedConstants` and
  `WasmLiteralTable`, behind it, move constants out of the bodies, where no scan finds them.
- A claim on a function (`OwnedDataSegment`, `readBy`, the pure calls) is in the first shake's
  input's numbers: `finished` and `DroppableDataRange.renumbered` take it over.
- **A `try_table` nothing is thrown in is a `block`** (`am.ik.wasm.WasmIdleHandlers`). What throws: a
  `throw`, a call of a function value, of a function holding one, of an import -- but a preview-1
  function other than `proc_exit`, which only returns. A Java `main` stands in a handler that
  reports the uncaught exception: the reporter, the tag and the exceptions' types of a program that
  throws nothing.
- Measured 2026-12-30 with the layouts above and the rule for a dropped object below (raw /
  gzip -9), none larger:

  | program | before | after |
  | --- | --- | --- |
  | Java's hello world, default level | 1,148 / 740 | 329 / 300 |
  | the same with `main(String[])` | 1,204 / 776 | 329 / 300 |
  | `(handler-case (write-line ..) (error ..))` | 1,278 | 456 |
  | size-report's hello world | 336 | 329 |
  | its zlib, default / `size` | 81,501 / 32,061, 48,298 / 25,390 | 81,178 / 31,802, 48,121 / 25,172 |
  | httpbin's Worker | 72,405 / 37,502 | 72,300 / 37,368 |
  | hello-clack's | 146,876 / 81,728 | 146,459 / 81,385 |
  | hello-ningle's | 495,775 / 250,433 | 495,468 / 249,918 |
  | spring-di at `size` | 1,030,600 / 622,517 | 1,028,651 / 620,557 |

CPU of a whole compile, before / after: hello-ningle's Worker 133.6 / 133.3 s, spring-di at `size`
258.0 / 249.6 s.

Pins: `WasmIdleHandlersTest`, `WasmTreeShakerTest#everySpellingOfHelloWorldReachesTheSameFloor`.

### The print family's literal fold
An output built-in whose argument is a LITERAL does not call the generic printer: the text is a
compile-time constant (every printer-control variable that could change it is inert,
`.kb/pretty-printer.md`), so `WasmLiteralPrint` interns the pre-rendered form and writes it through
`FUNC_WRITE_STR`, keeping the `*standard-output*` redirect semantics. The point is reachability:
the generic printer's integer arm alone pins the whole bignum print chain, the f64 renderer and the
ratio accessors.

**It is the FAMILY, not `print`.** `print`/`prin1`/`princ` are one emitter (`WasmPrintCompiler`)
precisely so the fold cannot exist for one spelling and not the others; `write-string`/`write-line`
fold through the same helper. Floats select the same Schubfach shortest decimal as
`LispDouble.print()` (`FloatText`). A COMPUTED argument reaches this fold when the computation is
itself constant (`.kb/pure-builtin-fold.md`). Pins: `everySpellingOfHelloWorldReachesTheSameFloor`
(< 1 KB), its `…ComponentFloor` twin (< 2 KB), `aFoldedLiteralPrintsWhatTheRuntimePrinterWouldHave`.

### The print family's static-TYPE shortcut
In `WasmPrintCompiler`, above the literal fold: **`princ` of a certainly-STRING form compiles as
`write-string`** (`compiler/StringValuedForms.certainlyString`), and **`princ`/`prin1`/`print` of a
certainly-DOUBLE form unboxes the `TYPE_FLOAT` struct and calls `_print_f64_no_nl`**
(`compiler/DoubleValuedForms.certainlyDouble`; only for the hard-coded standard output).
**The two predicates are the whole risk surface** -- a form wrongly admitted prints as the wrong
type or traps: `(princ (+ 3d0 #c(1d0 2d0)))` trapped on the `ref.cast` to `TYPE_FLOAT` while the
complex scan shared one pass with the double scan (it is a pass of its own now, ahead of it). A new
entry is earned by checking every backend's emission for that operator, and a new disqualifying
TYPE by checking it over every operand. Pinned by
`staticallyTypedPrintArgumentsPrintWhatTheValueDispatchWouldHave`, ci-spec
`statically-typed-print-arguments`.

### `%string-concat` byte-copies instead of rendering through the value printer
`%string-concat` (what `format` and `concatenate 'string` lower through) is a byte copy
(`WasmStringRuntimeBuilder.buildStringConcatBody`), not a capture-mode render, so a site of it does
not drag in the value-printer family. Its operands are strings by contract -- the interpreter throws
and the JVM `CHECKCAST`s otherwise; on wasm a non-string traps on the cast. It pays only where concat was the only printer edge (a print-free
concat-only module halves; `zlib` does not move). Pinned by
`LispEvaluatorTest#internalStringConcatCopiesBytes` and ci-spec
`internal-string-concat-copies-bytes`.

### The `name` section is DROPPED, not copied
It maps **function and type indices** to names and this pass has renumbered both. Dropped in
`WasmTreeShaker` (`SEC_CUSTOM`); every other custom section is index-free and still copied.
Pinned by `dropsTheNameSectionRenumberingHasInvalidated`.

### Identical bodies are emitted once
`am.ik.wasm.WasmBodyFolder` runs as the tail of `WasmTreeShaker.shakeWithRemap` at every
`eliminatesDeadCode()` level: functions with canonically-equal types and byte-identical code
entries collapse to one body, every reference redirected, to a fixpoint. "Canonically equal" = same
index, or same position in byte-identical `rec`-group entries NEITHER of which references its own
members (inside a self-referential group byte equality proves nothing). Matters only on `--no-gc`.

**Why folding is sound**: nothing observes a function's identity through its code index. A
first-class function value is a closure STRUCT whose dispatch id is plain `i32` data, so two folded
definitions keep distinct funcIds, `_lookup` rows and ladder arms; `eq` on WASM has NO closure arm
(`WasmEmitHelper.emitEqComparison`), so `(eq #'f #'g)` is NIL either way -- ci-spec
`identical-function-bodies-keep-distinct-identity` (`(eq #'f #'f)` is T on every backend through
the canonical per-defun box, so only DISTINCT definitions are pinned). `ref.func` values have no
comparator, and the component wrapper reaches core functions by export NAME only.

Identical bodies compress well, so on small clack Workers the RAW win comes with a few hundred
bytes MORE gzip. Pins: `WasmBodyFolderTest`; `-Drontolisp.wasm.debug-func-sizes` labels a folded
group by its survivor. **The JVM twin is measured, not implemented**: JVM methods are reachable BY
NAME, so the survivor set needs its own soundness argument.

### The adjacent-instruction peepholes
`am.ik.wasm.WasmPeephole.rewrite` runs between `WasmCallForwarding.redirect` and
`WasmInliner.inline` on BOTH wasm backends (`WasmLispCompiler.shakeCore`;
`NoGcWasmCompiler.compile`), at every `eliminatesDeadCode()` level, on the wasm-GC backend
once more behind `WasmLocalSink`, and on both over the finished bodies (`finish`, behind
`WasmCallSites` and, at the size level, `WasmOperandParams`). Every rewrite is decided by two or
three ADJACENT
instructions in one block -- no dataflow, no renumbering -- and all DELETE bytes, so raw and
gzip move together (`size-measurement.md`).

The rules are listed in `WasmPeephole`. What the source does not say:

- The `if (result T) call F else ref.null end; ref.is_null` -> `i32.eqz` rule needs the caller to
  vouch for `F` as a pure non-null producer (`WasmLispCompiler.peepholePureNonNullCalls(importShift)`,
  shifted by the host-import count like the case-fold owner claims; `_t_sym`, plus `_str_build`,
  `_str_lit` and the id tests for `call F; drop`). The `call` there is the lazily built `t` symbol of
  a predicate boxed into t/nil (`WasmEmitHelper.emitBoolFromI32`), not an error signal. The box is
  as often the other way round, `if ref.null else call F end`: an `if` compiles its test negated.
- `i32.eqz; i32.eqz` is removed only in front of an `if` or `br_if`, or behind an instruction that
  answers 0 or 1 -- an `i32.and` would see the value.
- `call F; drop` of a function whose whole body is one pure value -- a constant, `ref.null`, a
  `local.get` or a `global.get`, as the first pass leaves the body -- goes, and the drops of its
  arguments with it. **Why a second run, behind `WasmLocalSink`**: what the passes between
  leave. `%java-volatile` (the lock every Java `volatile` access names) clears the
  multiple-value channel at the first run; `WasmDeadGlobalStores` takes the clear and
  `WasmLocalSink` the local it went through. And a `_str_build` the sink leaves dropped is the
  vouched-for call's rule: size-report's hello world at `size` 484 -> 349, the string it built
  for nobody. Measured 2026-12-23 behind the `with-mutex` lever ([mutexes.md](mutexes.md)): the
  Boot Worker 3,951,833 -> 3,945,943 (71 functions fewer, 805 calls of `%java-volatile` among
  what went), a Lisp Worker some 300 B; none larger.
- **`finish` alone rewrites a test**: a negated integer comparison is the opposite one, one with
  zero an `i32.eqz`, or nothing in front of a branch, a constant widened an `i64.const` (unsigned too,
  where it is not negative: a name's id searched for, 144 sites in hello-clack), one narrowed an
  `i32.const` (372 literal subscripts and stored bytes in the PBKDF2 component) and what is widened
  only to be narrowed itself (an element copied). In front of `WasmOperandParams.merge` the narrowed
  constants are operands it takes as i32 parameters: `http/Server.java` at `size` 13 B larger, behind
  it 12 B smaller. The passes
  in front read the longer forms (`WasmFrameEnds`, `WasmNullBranches`, `WasmUntargetedBlocks`): with
  the rules in the runs above, too, httpbin's Worker is 13 B larger and `http/Server.java`'s 20. The
  rest of what it finds is `WasmCallSites`': a constant every call boxed, moved into the callee that
  unboxes it. Measured 2026-12-24, raw / `gzip -9`: 71 small programs 602,697 -> 600,988 raw and
  552,098 -> 550,387 at the size level, none larger; httpbin's Worker 120,077 / 54,326 -> 119,875 /
  54,251, `http/Server.java`'s 156,597 / 75,916 -> 156,373 / 75,859, hello-clack's 533,278 / 230,110
  -> 532,828 / 229,973, hello-ningle's 1,078,139 / 438,833 -> 1,077,566 / 438,660; `--no-gc` 0-1 B. A
  run over Boot's 3.2 MB is 0.4 s of CPU.
- **An object made only to be dropped is the drops of its values** (2026-12-30): a constructor moved
  to its one call leaves `struct.new; drop` where nothing reads the instance (Java's `new Main()` in
  front of an instance `main`). Declined past as many values as the two instructions are bytes, but
  for those pushed right in front.
- `call F` of a function whose whole body is `i32.const K` is a SECOND pass (the fold's debris hides
  the constant). The case is `_eql_tail` in a module with no boxed number or character
  (`.kb/eq-numbers.md`): **a never-taken call still costs the caller ~8-10% in a tight loop**
  (wasmtime), which the byte count does not show.
- `br 0; end; unreachable; end` -> the `unreachable` goes. **Two conditions, and the rule is
  unsound without either.** The `end` must close a LOOP whose last instruction is that `br 0` (over
  a plain `block` the same `br 0` LEAVES the block and lands on the trap). And the loop must be the
  whole of an enclosing block that takes and leaves nothing -- otherwise the trap is what makes the
  module validate. That narrow form covers 185 of 185 sites on `zlib` and 1,481 of 1,488 on the
  Worker. **Every such site is the type-test fold's own**; the fold writes none where the frame
  around takes what the loop leaves (`.kb/wasm-ref-type-fold.md`), so the rule's sites are the
  loops whose frame around was an arm the fold spliced in. A second `fold` writes no trap back
  (`WasmRefTypeFolderTest.theIntegerOnlyReactorLosesTheFloatAndRationalTiers`).

Pins: `WasmPeepholeTest` (one hand-assembled body per shape, including the two the loop-tail rule
must refuse and the box the pass must keep when nobody vouches for the call;
`foldsACallOfAFunctionWhoseWholeBodyIsAConstantOrAPureValue`), and
`WasmTreeShakerCorpusTest`, which runs the pass over the whole `ci-spec` corpus in the compile
path's position with the same pure-call predicate -- it must shrink the module, and what it leaves
must validate and re-encode to itself.

### A test is compiled as a test, not as a value

`WasmConditionCompiler.compile(test, ctx, negated)` is what `if`, `while` and a value-position
`not`/`null` hand their test to: a raw i32, non-0 exactly when the test is true (false when
`negated`, which an `if` -- whose wasm THEN arm is the Lisp else arm -- and a loop's exit `br_if`
want). Predicates, `eq`/`eql`, numeric comparisons (`WasmComparisonCompiler.tryCompileConditionI32`)
and `and`/`or` chains never materialise a box; `WasmIfCompiler` selects the arm of a constant test
at compile time, and `LispMacroExpander.expandCondClauses` folds a `cond`'s `(t ...)` clause and
`expandAnd` emits nested `if`s, for every backend. Anything else is a value tested with one
`ref.is_null`, and the peephole above takes the predicates this compiler does not name. Pinned by
`WasmLispCompilerIntegrationTest#compileAndRunTestsCompiledAsTests` (the same program on the JVM
and the interpreter) and the corpus guard.

**Through a form, and over literal symbols** (wasm-GC). The last form of a `let`, `let*` or `progn`,
the clauses of a `cond` and a compound `typep` are compiled as tests too; `(if test t nil)` is its test
and `(if test nil t)` the complement (what a `typep` expands to: without it one costs `http/Server.java`
83 B). `(member x '(a b ..))` over 1 to 32 literal symbols is the id of `x` against theirs, with no list
in the module, as `eq` with `t` is, and an integer, a character or nil among them is a test of its own
([eq-numbers.md](eq-numbers.md)). The symbols were nearly all of the win: 523
sites in hello-clack, some 100 in httpbin, ~65 B each, most of them arms a dispatch by a slot's name had
([clos.md](clos.md), "A slot name known at run time"; hello-clack at a bound of 16 names was 70 B larger,
with none 108).

- **At the size levels an id test is a call**: `_sym_is(x, id)`; `_obj_is(x, record)` for one layout
  record, `_obj_in(x, start, span)` for a run of them, `_obj_among(x, table)` for many runs of numbers
  ([java-frontend.md](java-frontend.md), "In a test position no tree"); `_chr_is(x, code)` and `_chr_in(x, start, mask)`
  for characters ([eq-numbers.md](eq-numbers.md), "A set of characters"). The type-test fold is told what each answers by
  its argument's type (`WasmBulkRuntimeBuilder.idTestAnswers`; "A classifier" in
  [wasm-ref-type-fold.md](wasm-ref-type-fold.md)) and the peepholes that it is pure, or a test of a value
  of known type stays: a dead `when` over a vector was 483 -> 668 B.
- **The records of a class and of the ones under it mostly stand in a row**, so `%obj-is` compares with a
  run once, at every level (`WasmInstanceCompiler.runsOf`): `condition`'s 42 tags are one run, `error`'s
  25 four. A call a tag made a small module with one `handler-case` larger than its tests in line had.
- An id test moves to its only site in a runtime function as well (`inlineLast`'s `tests`), where its
  instructions stood in line; else a module with one site pays for the function (11 B).
- Their body is a `ref.test` and an `if`, not one `br_on_cast_fail`: a byte less, but three more
  where a module's only site takes the body in line.

Measured 2026-12-25, raw / `gzip -9`, none larger; 58 of the ci-spec's cases one by one, 795,941 ->
792,565 at the size level and 1,006,373 -> 998,670 at the default one, none larger either:

| module | before | after |
| --- | --- | --- |
| hello-clack's Worker | 461,835 / 199,301 | 420,181 / 193,406 |
| httpbin-ningle's | 1,015,768 / 426,299 | 935,003 / 415,815 |
| httpbin's | 111,745 / 52,615 | 106,030 / 51,414 |
| `http/Server.java`'s | 147,795 / 73,864 | 146,240 / 73,327 |
| hello-servlet's | 158,941 / 80,455 | 157,502 / 79,534 |
| hello-mvcfn `-Pspring`'s | 623,420 / 392,392 | 620,004 / 391,375 |
| rest-controller's | 1,424,611 / 819,011 | 1,419,197 / 818,410 |
| spring-di at `size` | 1,181,737 / 641,720 | 1,177,095 / 641,735 |
| zlib at `size` | 55,917 / 26,899 | 55,087 / 26,685 |
| at the default level: hello-clack | 1,031,511 / 264,328 | 952,410 / 256,295 |
| httpbin | 205,412 / 65,173 | 194,621 / 63,170 |
| `http/Server.java` | 283,569 / 93,871 | 281,033 / 93,284 |
| zlib | 103,362 / 34,383 | 101,632 / 34,151 |

hello world, pi_approx, dom_reactor and hello-java are the same bytes. A loop of nothing but the test, user
seconds at the default level (wasmtime, before and after in turn, medians): `(eq x t)` 1.21 ->
0.84, `member` of one name 0.80 -> 0.40 and of five 1.02 -> 0.33, `(typep x 'error)` and a `warning` behind
it 1.13 -> 0.76, a run-time `slot-value` 2.20 -> 1.84; bench-report's `clos` 0.34 -> 0.33. At the size
level the call is no slower.

Pins: ci-spec `a-test-over-literal-symbols-and-through-a-let` (four backends),
`WasmLispCompilerTest#aNameDispatchArmIsAnOffsetCompare` (a site's bytes at the default and size levels,
none over a vector, forty records as one),
`WasmLispCompilerIntegrationTest#compileAndRunInstancePrimitives` (runs at both levels).

**Answering a `call` at the call site does NOT pay** (identity / constant callees in
`WasmCallForwarding`): the matching functions are already UNREFERENCED when the pass runs, so the
shaker collects them anyway, and the population is a fixed set of runtime helpers.

### The locals, coalesced

`am.ik.wasm.WasmLocalCoalesce.coalesce` runs in front of `WasmLocalOrder` on both wasm backends at
every `eliminatesDeadCode()` level: two locals of one type whose values are never needed at once
share a slot (liveness over the basic blocks, `WasmLocalFlow`; an interference at each write, greedy
colours in the order the body first names the locals, a copy's partner's colour first), and a copy
between two that share goes. A colour takes the slot of the first local declared with it, so no index
grows and the declaration vector gets no more runs: raw cannot grow.

**It pays twice** (2026-12-14, against the same tree without it): V8's baseline compiler takes a
time of the locals times the blocks open (a chain of 512 `if` arms: 33 ms with a fresh local an
arm, 2 with one shared; 256: 10 / 1), and `Ctx.allocTemp` never recycles one, so a reflection
table had some 500 ([[startup-image]], "The first request"). And a temporary's own index made
every site of a shape different bytes: gzip loses four to six times the bytes raw does. The Spring
Boot Worker 8,379,641 -> 8,342,669 B, gzip -9 3,012,670 -> 2,862,637 (its locals 100,518 ->
45,449, the widest frame 42); `rest-controller`'s 3,208,814 -> 3,192,718, 1,220,761 ->
1,149,229; the ci-spec corpus 13,225,811 -> 12,973,213, 3,254,371 -> 2,101,964 (`=size`
5,871,103 -> 5,659,865, 2,122,476 -> 1,595,629; its output on both wasm legs x `--simd` the
same); 30 builds of the Java examples -178,444 B, gzip -1,085,404 (spring-di 1,303,366 ->
1,089,308); size-report's 21 Workers -191,609, gzip -681,528, zlib 146,469 -> 144,839, 49,396
-> 39,402. Nothing grew; a module with few temporaries (hello world, the `--no-gc` Worker) is the
same.
The pass: 0.5 s warm (1.8 cold) over the Boot module, 0.15 over `rest-controller`'s. Under
`wasmtime serve` the Boot component's first request is the same (`=size`, six each in turn:
8.2-8.8 s without it, 8.4-9.0 with it). Deployed (`wrangler deploy`, KiB): `rest-controller`
3,123.64 / gzip 1,139.01, hello-mvcfn-spring 2,614.57 / 961.70, the Spring Boot Worker 8,153.00
/ 2,832.08; each public address answers as the JDK.

- **An exception reaches a handler from every call and throw inside a `try_table`**: an edge to
  each catch label (resolved outside it) and to the next `try_table` out; a tail call's callee
  throws past the frame. **`call_ref` and `call_indirect` end their block there as `call` does**: a
  local written behind one in the same block reads as dead at the catch otherwise. The first was
  missing until 2026-12-23, which the landing pads' refresh hid; the second stands behind the table
  passes alone, where the liveness is asked too (below, "A store no path reads").
- **Every local holds its type's default where the function starts**: one read before any write
  is live from the entry, and two such hold one value until a write.
- **Parameters keep their slots and take no local's**: a written parameter makes
  `WasmI31Arguments` skip its callee.
- **The flow follows exactly `WasmCodeModel`'s subset**: the decoder refuses the rest (the
  legacy `try`) and the body stays as it is. An instruction it reads that is neither a branch the
  flow knows nor `Instr.isPlain` is a defect ("A body a pass leaves alone"). A call the decoder
  learns is plain: it has to be taught to this flow, `calls`.
- A body whose solution would take more than 2^27 bits (candidates x flow nodes, candidates
  squared) stays as it is.

Pins: `WasmLocalCoalesceTest` (a shared slot and its copy gone; a local live at the other's write
by a later read, its default, a loop's turn, a catch after a call, direct or not) and
`WasmTreeShakerCorpusTest` (must shrink, validate and round-trip over the corpus).

### The local renumbering

`am.ik.wasm.WasmLocalOrder.reorder` runs last on both wasm backends, over the shaken module (on
wasm-GC only `WasmLiteralTable` follows, `.kb/wasm-gc-strings.md`, "A literal is one object"). Past
128 locals every `local.*` immediate costs two bytes, and `Ctx.allocTemp` is `nextLocal++` (never
recycled). The pass gives the one-byte indices to the most-used locals (ties keep declaration
order), groups the hot and the cold set by type so the declaration vector stays a few runs, keeps
every parameter in place, and asks no liveness. A frame that fits in one byte is left
byte-identical. It is a permutation, so gzip follows raw (a percent or two on the real programs).
Sharing slots is the coalescing's, in front of it (above). Pins:
`WasmLocalOrderTest` (the hot local, the regrouped vector, the frame left alone) and
`WasmTreeShakerCorpusTest` (must not grow, must validate and round-trip over the corpus).

### Sparse arity ladders

`WasmRuntimeBuilder.emitCaseSelector`: the selector over a dispatcher's case blocks is one of
three shapes, chosen by exact byte count -- a `br_table` over `[0, max]`, the same table BIASED to
the smallest live id (a smaller id wraps to a huge unsigned index, which is the default), or a
comparison chain (`i64.const id; i64.eq; br_if depth` per live id, `br default` after) when the
chain is under HALF the table. A tie keeps the plainer shape, so a dense ladder is byte-identical.
Under `--optimize` a ladder carries only the callables taken as VALUES (the funcall-dispatch gate),
so a library program's ladders are sparse by nature. Two rules, each a measurement
(`size-measurement.md`):

- **The half rule is the raw/gzip trade.** A chain's bytes are incompressible (a distinct id per
  case) where a table's holes are a run of one byte gzip folds away: "chain whenever shorter" gave
  a raw win with a gzip LOSS.
- **The ids are i64 constants, never i32.** The tree shaker keeps any string-blob range a surviving
  `i32.const` lands in ("String blob: droppable ranges"), and funcIds live where the small literals
  do: spelled as `i32.const`, the chains pinned a large slice of `zlib`'s string blob. An i64 is
  never an address: the bias is `i64.extend_i32_u; i64.const min; i64.sub; i32.wrap_i64`.

**In two digits where that is fewer bytes** (`WasmRuntimeBuilder.pagedSelector`): the page digit
(`id >>> 8`) selects a block per 256-id page holding a live id, and the page its case by a table
over its slots (plain or biased) or a chain -- taken only where strictly fewer bytes than the shape
the rules above pick, so every other ladder is byte-identical. A miss is a live id too (a callee of
another arity, reported by shape), so a Java program's flat ladders tabled every id of the space:
the Spring Worker's `_dispatch_0/2/3/4/8` held some 4,000 live of 36,918, 270 KB, now 45 KB. **Trap:
a block takes nothing off the stack** -- the selector drops the id the caller pushed and reads it
again inside the page blocks (the first cut, `WasmRefTypeFolder`: operand stack underflow).
Measured 2026-12-08 (raw / gzip -9): hello-mvcfn-spring's Worker 6,046,096 / 1,609,291 ->
5,820,588 / 1,610,033; spring-di Preview 1 4,340,602 -> 4,210,869 (1,457,532 -> 1,457,170), at
size 3,107,859 -> 2,978,126, the component 4,347,537 -> 4,217,784; the lite hello world's Worker
581,008 -> 566,950 (183,767 -> 182,455); every other Worker and size-report row equal or smaller
raw, gzip -1.7 KB to +0.7 KB (the Clack Workers -11 KB raw, +0.1 to +0.6 KB gzip).

The paged dispatcher's leaf pages use the same selector. `wasm-function-body-size.md`'s early-out
("the flat shape is not built when its label count alone settles the gate") is conservative rather
than exact now, and stays, because paging is always correct and the gate is about the body bound,
not bytes. Pinned by `WasmDispatchPagingTest#aSparseLadderSelectsByComparisonAndADenseOneByTable`
(each shape, the two digits among them) and
`WasmLispCompilerIntegrationTest#aSparseArityLadderDispatchesTheSame` (a ladder of each shape
dispatching the same).

### A chain over integer keys, a table (every level)
`compiler/KeyDispatch` matches an `if` chain whose tests are `(eql v K)` / `(eq v K)` of one
variable over integer keys (bare, quoted, key first) or an `or` of them (spelled, or expanded
`(let ((g t1)) (if g g t2))`): a `case` over integers, a Java `switch`, the Java tables' kind,
use and arm numbers. A key an earlier arm tests is dead and dropped. `WasmKeyDispatchCompiler`
compiles it on wasm-GC as one `br_table` over `[lo, hi]` where its bytes, counted as written,
are fewer than the chain's counted short (a key boxed as a 3-byte `global.get`; a key test 11 B
with its `if`, an `or` link 6 more): the subject tested `ref.test i31` once (anything else is the
miss, as `ref.eq` against a boxed fixnum is), `i31.get_s`, the bias an `i32.const` written a byte longer than
it needs (`WasmEmitHelper.number`: a shorter one can pin a string-blob range, "Sparse arity ladders"),
**the miss's block innermost**
so a hole is the one-byte label 0, arms of most keys next (one-byte labels), each arm ended by
`return` in tail position outside a catch region (1 B against `br` 2-3), the last arm falling
through (the miss outermost, holes the label `n`, two bytes past 127 arms, and every arm
branching out: the Spring Boot Worker 9,077 B larger).
**Character keys** (2026-12-31): `ref.test $char` and the code, else the same; a chain ends where its keys
change kind, what is behind being the miss.
Only a subject in a plain eqref local, or in an unboxed local of no shadow whose range is within
32 bits (`rawLocal`, 2026-12-25): the slot less the smallest key, wrapped to 32 bits, is the
index with no test in front -- an integer of 32 bits less a fixnum is its low 32 bits and no
other's, so what is no key lands on no key's label. Its chain, where the table is not the fewer
bytes, compares the slot with each key ([eq-numbers.md](eq-numbers.md)), and is weighed so
(`rawChainBytes`). A cell, capture, global, special or any other unboxed local reads otherwise.
A Java `switch` over an `int` its method keeps raw: ASM's `ClassReader.readCode` 21,628 ->
15,868 B by the comparisons and -> 12,970 by the table; spring-di -3,509 B / -1,297 gzip by the
table. **Which variable is raw is still counted with a key test as a boxed read**
(`DeclaredIntegerTypes.readMostlyRaw`, the JVM's rule too): a selector tested more often than it
is computed with stays a reference and takes the table above. The levels
below a weighed head are recorded by identity (`Ctx.keyChainsWeighed`), so a rejected chain is
not walked again a level (quadratic in the chain). The interpreter, JVM and `--no-gc` are
untouched: the semantics are the chain's. Measured 2026-12-18 (raw / gzip -9, against
79e2823f1, the Java tables' constructor makers by place included, [java-frontend.md](java-frontend.md),
"The tables over the class objects are segmented"): spring-boot-webmvc Worker 5,194,985 /
2,485,950 -> 5,138,310 / 2,476,697 (code -54 KB; br_tables 247 -> 621; the makers by place
-18.5 KB of it); rest-controller `Application` 2,199,139 /
1,069,894 -> 2,174,289 / 1,064,342, `WebMvcApplication` 1,853,338 / 864,947 -> 1,826,727 /
857,651; hello-mvcfn-spring 1,813,260 / 892,877 -> 1,792,168 / 887,723; mvcfn-spring 1,902,478 /
931,469 -> 1,880,654 / 926,061; spring-proxies 2,128,789 / 1,082,018 -> 2,102,178 / 1,074,493;
the lite hello-mvcfn 258,775 / 113,557 -> 258,563 / 113,525; spring-di Preview 1 3,609,810 /
1,055,480 -> 3,587,871 / 1,049,962, size 1,704,743 / 813,554 -> 1,678,683 / 807,907, component
3,622,168 / 1,061,355 -> 3,600,229 / 1,055,719, size component 1,715,973 / 820,038 -> 1,689,911 /
813,871; the 31 Java examples at default 14 smaller / 17 same / 0 larger (raw -31,649, gzip
-7,703), at size 14 / 17 / 0 (raw -35,727, gzip -8,302, `uploads` gzip +6); size-report 19 / 20
/ 0 (raw -1,870, gzip -68, gzip up 5-157 B on eight Workers). Largest single chains: `%jdk-fields`
-3.5 KB, ASM's `ClassReader.readCode` switch -3.2 KB, each `%jdk-methods%N` -1.2 to -2.2 KB. The
first request CPU the same or less (5 runs each, node 24, load 22: 1.89-2.07 s against
1.92-2.31). Pinned by `WasmLispCompilerTest#aChainOverIntegerKeysIsATable` (256 arms over keys
0..255 against keys 1,000 apart: 2,140 B apart, 310 as two chains; 256 characters in a row against 80
apart) and ci-spec
`case-over-integer-keys-as-a-table` (multi-key clauses, a dead key, negative keys, an `or`, a key
first, `eq`, and subjects of no key -- a fixnum past the table, a bignum, a float, a ratio, a
character, a string, nil -- in tail, value and effect position, on the four backends and SBCL).

**At the size levels, keys too spread for a table are searched** (`WasmKeyDispatchCompiler`,
`Form.SEARCH`): where the span passes `MAX_SPAN` or the table is not fewer bytes, the keys
less the smallest are three bytes each in the data, in order (a byte of padding behind the
last, which a four-byte read takes), and a halving loop in front of the arms' blocks leaves
the subject's place in an i64 local -- the keys' count, the `br_table`'s default, for a
subject that is no fixnum or no key. The index is that local's read, so where the arms
leave the function they are a table of functions ("The arms of a dispatch"); a search inside
the blocks kept them out (`site` takes straight code in front of the index). Weighed against
the chain as written (the data as its raw bytes, some 130 B of code, a local's index two
bytes); a probe's 44 keys stay a chain, its 69 are searched. The table's address is the
two reads' `i32.const`, every other constant an `i64`. The default level, the interpreter,
the JVM and `--no-gc` are as they were, and so is the ci-spec corpus as one program at
every level (no chain of it pays).
Measured 2026-12-23 behind the arms' own call (raw / gzip -9): Boot's Worker 3,984,134 /
2,044,083 -> 3,969,431 / 2,042,157 (`%class-constructor%placed%make` 4,687 -> 141 B,
`%method-default%placed` 2,625 -> 136, `%jdk-methods`, `%3` and `%4` 21,086 -> 11,751,
`%class-uses%placed` 5,351 -> 2,747), its component 4,111,849 / 2,081,677 -> 4,098,048 /
2,082,240, spring-boot-rest-client's Worker 4,070,769 / 2,079,886 -> 4,057,809 /
2,079,834, rest-controller's 1,811,844 / 905,441 -> 1,809,451 / 905,892, its component
1,876,325 / 927,481 -> 1,874,288 / 927,600, mvcfn `-Pspring`'s 1,594,595 / 788,454 ->
1,592,610 / 789,753. Both, against `3e04cf0ab`: of 95 modules (the Java examples at the
default level and at size, size-report's programs and Workers, the closed Workers and
components) 4 smaller, 91 the same bytes, none larger, raw 44,104,727 -> 44,093,083, gzip
16,170,270 -> 16,170,612 (gzip larger: rest-controller's Worker +689, the shiori at size
+37; spring-di at size 1,520,865 / 718,872 -> 1,517,092 / 718,680). **Trap of the measure**:
a compiler built at another time writes another `:build-timestamp` into a program that
reads its version (the ci-spec corpus), and the packed data then moves by some hundred
bytes either way; compare compilers of one `version.properties`.
Pinned by `WasmLispCompilerTest#aChainOverIntegerKeysIsATable` (at size the 1,000-apart keys
3-5 B a key above the dense ones, 884 B where 2,145 were) and
`WasmLispCompilerIntegrationTest#aSparseArityLadderDispatchesTheSame` (64 keys over 2.5 M at
size: each key, its neighbours, a key of two, the extreme fixnums, no fixnum).

### The spread dispatcher hands a short list to a per-arity one
`WasmRuntimeBuilder.buildDispatch`'s routes (`emitSpreadRoutes`): where the module reports a wrong
count (an `ArityReport` and `_arity_chk`), the spread dispatcher is also built ROUTED -- the list
walked a cell at a time, a proper list of a length some per-arity dispatcher takes (the arities
the program funcalls, up to `MAX_CALLABLE_ARITY`) handed to that one, the cases left to the
callables no route serves (a variadic one, or a required count with no dispatcher), every other
callable a miss whose arm calls `_arity_chk` on the list: the report its case would have made,
the improper list's simple-error included. Of the two, the fewer bytes, within the pages a
rebuild may take. Outside EH mode there is no route: a spread case binds nil where a miss
would trap. **Trap: the function handed over is cast to a closure** -- the type-test fold reads
the per-arity dispatcher's parameter as what its callers pass, and the spread one's local is an
eqref: uncast, `_dispatch_0`'s prologue kept its symbol and non-function arms (+367 B on the
test program).
**Routes are what the module reaches** (`narrowLadders`, over the module built with the spread
dispatcher routing nothing): routed to every arity a funcall site of the program has, a
per-arity dispatcher only dead code called came back with every function it calls (the Clack
Workers +120 KB). Measured 2026-12-08 (raw / gzip -9): hello-mvcfn-spring's Worker 5,820,588 /
1,610,033 -> 5,664,416 / 1,595,690 (the spread pages 172 KB -> one body of 7 KB; a lambda its
cases called besides a per-arity page's is called once now and moved into it); the lite hello
world's Worker 566,950 -> 557,823 (182,461 -> 180,946); hello-clack's 1,867,780 -> 1,830,026, the
ningle ones -107 KB, every other Worker equal or smaller raw (httpbin-component gzip +253 B);
spring-di and size-report byte-identical. Pins: `WasmDispatchPagingTest#aLadderIsFlatUpToItsCaseBound` (routed, flat,
the `return_call`), `WasmLispCompilerIntegrationTest#aSparseArityLadderDispatchesTheSame` (each
route's hit and miss, a count no route takes, an improper list).

**At the size levels the spread dispatcher answers for the per-arity ones** (`narrowLadders`'
`central`: the callees fit the table by funcId, "The callees of function values" below, the module
has `_arity_chk`, and a kept function reaches the spread dispatcher -- an `apply` -- and a
per-arity one). A per-arity dispatcher then holds the callees of exactly its count and, of one
argument or two, the variadic ones (`DISPATCH_VARIADIC_MAX_ARITY`). Any other call -- a symbol, a
funcallable instance, an interpreted closure, no function at all, another variadic callee, a
wrong count -- goes on with its arguments in a list, to `_apply` in a module that interprets and
to the spread dispatcher in any other (`countedDispatchBody`): the resolution, the reports and
the binding of a variadic callee are in the module once, not once a dispatcher. The spread
dispatcher checks the count in front of every callee and hands one of a fixed count to that
count's dispatcher, whose table holds it, so no call comes back.

- **The arms of one lambda-list shape are the same instructions but for the callee**
  (`SpreadShapes`): a shape the report names an operator for takes the funcId off the
  dispatcher's local, not a constant of its own, so they are one group of the table.
- **Where no `apply` runs nothing is central**: the hand-over would bring back every callee an
  `apply` could name. What several per-arity dispatchers repeat there is the arms that tell the shape of
  a callee of another count, 17 B each: where they pass the 40 B of a function that tells it once
  (`_arity_miss (fn, got)`, `WasmRuntimeBuilder.buildArityMissBody`, `repeatedMissShapes`), a dispatcher
  holds the callees of its own count and hands it any other. At break-even the httpbin Worker was 7 B
  larger (2027-01-01). Not at the other levels: dispatchers with no table keep the keys they can not
  serve in their own `br_table` either way, and the one candidate measured was 91 B smaller for
  ladders built twice.
- **Trap: an interpreted closure's funcId is -1**, no slot of the table: it leaves in front of
  every selector, the spread dispatcher's too, which hands it back to `_apply`. A funcallable
  instance holding one and applied to twelve arguments, more than any route takes, trapped at
  every level without that.
- **Which variadic arms a per-arity dispatcher keeps** (hello-clack's / hello-ningle's Worker,
  raw): none 694,567 / 1,407,139 B, those of one and two arguments 694,492 / 1,406,186, of up to
  three 694,966 / 1,406,914, all 697,385 / 1,415,425; no hand-over but the arms of one shape one,
  709,596 / 1,435,993. A call at size, ns, before | with the arm gone | kept: `#'<` of two 14 | 36
  | 15 on node 24 and 25 | 57 | 29 on wasmtime 51, an optional lambda 13 | 33 | 11 and 22 | 54 |
  21, `sort` by `#'<` an element 300 | 800 | 300 and 600 | 1,150 | 600.

Measured 2026-12-23 with the groups of the table and the report's one function
([error-handling.md](error-handling.md), "A wrong argument COUNT through a function value"), raw /
gzip -9: hello-clack's Worker 753,689 / 291,611 -> 694,422 / 280,548, hello-ningle's 1,627,084 /
568,296 -> 1,406,085 / 531,281, hello-tiny-routes' 786,993 / 304,452 -> 723,962 / 293,681, Boot's
3,897,466 / 2,020,170 -> 3,889,281 / 2,019,081, rest-controller's 1,764,683 / 890,130 ->
1,760,484 / 888,914; the ci-spec corpus as one program at size 5,284,718 / 1,440,823 ->
4,165,577 / 1,323,337, its component 5,551,381 / 1,461,676 -> 4,419,219 / 1,343,777 (with the
passes below), at the default level 12,505,364 -> 12,438,830 (the report's one function above
all).
Pins: `WasmDispatchPagingTest#aLadderIsFlatUpToItsCaseBound`,
`WasmLispCompilerIntegrationTest#aSparseArityLadderDispatchesTheSame`, ci-spec
`funcallable-instances-call-their-installed-function` (the twelve arguments).

### A ladder's arms: what they read first read once, the same arms one (every level)
`am.ik.wasm.WasmLadderArms.rewrite` (2026-12-22), behind `WasmLocalOrder` and in front of the
literal table, the pack and `WasmIndexOrder`. A ladder is what `emitDispatchCases` and
`WasmKeyDispatchCompiler` write: blocks opened one inside the other, a selector in the
innermost, an arm behind each `end`.

- **The reads the arms begin with are written once in front of the blocks**, and every block
  of the ladder and of its selector takes a block type of those values for its parameters and
  its results (`[t*] -> [t*]`, a type of the module's or one appended), so a branch of the
  selector carries them to its arm. An arm that began with them goes on without; any other
  goes on as it was, the values under what it pushes (`return_call`, `return` and a `br` to a
  block outside leave them). A read that may move: `local.get` of a local the selector does not
  write; `local.get L; ref.cast (ref T); struct.get T f` where the function cast `L` to `T` in
  a block the ladder stands in, in front of it, and never wrote `L` behind that cast (a
  dispatcher reads the function's id so, which lets its arms' read of the environment move).
- **An arm the same instructions as an earlier one is that one**: whoever names its block
  names the kept arm's, its instructions go, `WasmUntargetedBlocks` takes the block. A branch
  out of an arm is compared by the block it names. Such arms are what the shake's one body of
  several leaves (391 function ids of the Boot Worker's `_dispatch_8` called one body) and
  the Object dispatchers' arms that call one method.
- **Behind the shake, not in the builders**: arms are the same only once their callees are,
  and the move, the unused parameters and the merges read an argument as an instruction of
  its arm, which a value handed in by a block is not (`OPAQUE` to them).
- **A selector is followed, never guessed** (`follows`): reads, constants, arithmetic, tests,
  bare blocks opened on nothing, branches with nothing left under them, a transfer last;
  anything else leaves the ladder as it is. An arm that only selects again and writes no
  local -- a page's table behind the table of the pages (`pagedSelector`) -- is the
  selector's: its blocks take the block type and its branches carry the values. A report
  arm (`local.set`, `br` to the wrong-count block) is an arm.
- **Traps**, the first two found by a run the validator had passed: (1) **every** branch
  naming a dropped arm's block is retargeted, the arms' own too: a page's table is an arm
  naming the other arms, and with the innermost selector's labels alone retargeted every
  Spring Worker answered 500 (`illegal cast` far from the ladder) while each module
  validated. A block a `br_on_cast` or a catch names, or one named from outside the kept
  arm's block, keeps its arm. (2) An arm something runs into -- the arm in front of it ends
  in no transfer -- is neither dropped nor read in front: it reads what that arm left.
  (3) The arm behind the outermost block leaves a trap where it goes: its transfer ends the
  block the ladder stands in (`block (result eqref)` around an Object dispatcher's table:
  "expected eqref but nothing on stack").
- **The gain's rule**: a ladder is rewritten where the reads save more than a byte a block
  and the type's entry (`TYPE_ENTRY`): a block type's index is one byte below 64, two above,
  and the index order runs behind. The Boot Worker's three block types took 62, 63 and 7.

Measured 2026-12-22 against `9ddbba9b1` (raw / `gzip -9 -n`; Workers and components at
`closed`, each the CLI's build of its pom's execution):

| module | before | with the pass |
| --- | --- | --- |
| hello-servlet | 203,096 / 88,936 | 203,001 / 88,919 |
| hello-mvcfn lite | 237,790 / 105,878 | 234,965 / 105,496 |
| hello-mvcfn-spring | 777,202 / 420,846 | 756,287 / 418,480 |
| mvcfn-spring | 1,628,786 / 794,065 | 1,614,421 / 792,209 |
| rest-controller | 1,880,474 / 916,053 | 1,858,482 / 915,548 |
| rest-controller `-Pwebmvc` | 2,121,219 / 1,031,735 | 2,088,671 / 1,028,769 |
| spring-boot-webmvc | 4,370,159 / 2,109,841 | 4,266,019 / 2,105,019 |
| spring-boot-webmvc, its start-up left to the module | 4,781,679 / 2,130,760 | 4,676,099 / 2,125,265 |
| hello-mvcfn-spring's component | 804,443 / 432,126 | 783,250 / 429,268 |
| rest-controller's component | 1,948,911 / 937,963 | 1,926,400 / 937,175 |
| spring-boot-webmvc's component | 4,509,867 / 2,148,365 | 4,402,566 / 2,142,375 |

Boot's Worker -2.38% (at `b635db6f3`, its code by origin: the funcall dispatch 204,639 ->
154,747 B, the Object dispatchers 51,519 -> 28,340, the reflection tables 442,323 ->
420,690); at `size` hello-mvcfn-spring's 4,921,455 / 1,585,552 -> 4,862,535 / 1,584,582 and
mvcfn-spring's 5,093,860 / 1,633,215 -> 5,031,296 / 1,631,420; Boot's component with its
start-up left to it 4,839,604 / 2,168,251, at `size` 15,877,796 / 4,237,015, at the default
level 26,066,006 / 5,188,347 with the pass. Each Worker answers its
requests as before (three, three, three, twelve, fifteen, twelve). Of 92 modules (the Java
examples at the default level and at `size`, size-report's programs and Workers, the closed
Workers and components; at `b635db6f3`) 61 are smaller, 31 the same bytes, none larger: raw
41,835,785 -> 41,622,457, gzip 15,020,555 -> 15,006,388 (gzip grows on five rows, 1-5 B).
The ci-spec corpus as one program: the default level 12,621,517 / 2,026,912 -> 12,509,034 /
2,022,552, `size` 5,371,745 / 1,444,971 -> 5,288,231 / 1,440,914, the component at `size`
5,641,588 / 1,465,480 -> 5,556,729 / 1,461,046, each printing the same 3,939 lines.
**Time** (node 24.22.3, nine fresh processes each in turn at load 56, the thread's CPU,
median / least, ms): an instance's making and its first request -- hello-mvcfn-spring 10.0 /
8.6 and 110.0 / 74.1 -> 12.0 / 8.0 and 103.9 / 74.9; mvcfn-spring 20.9 / 14.6 and 216.5 /
176.0 -> 20.0 / 15.0 and 211.4 / 171.7; rest-controller 20.0 / 16.4 and 188.3 / 141.8 ->
21.0 / 16.0 and 166.1 / 141.0; Boot 28.9 / 24.4 and 247.7 / 200.4 -> 27.0 / 25.0 and 229.2 /
201.6 (thirty-one each, at load 26). Once the engine has optimized them, six requests a
round of Boot's (`tools/steady.mjs` of the o86 artefacts, 300 rounds, in turn): 8.000 / 6.997
ms either way on a quiet machine, 14-18 either way at load 50-68. Under `--liftoff-only` and
under `--no-liftoff` the Workers answer alike. The pass itself: 1-4 s of wall time over
Boot's module as the pack receives it (8.3 MB), on eight threads.
**What is left of the funcall dispatch** (154,238 B of Boot's on `9ddbba9b1`): the
selectors, 56,966 B of `br_table`s. Of 52,578 labels 33,132 name a wrong-count report (a
per-arity dispatcher tables every function value of the other arities by its shape:
"Sparse arity ladders"), 13,853 an arm that calls, 5,323 the default. With the reports the
default the tables would be 27,403 B, 29,563 less, 0.69% of the module
(`tools/selectors.py` of the o86 artefacts); not made. An id is baked where each closure is
made, so the ids are not regrouped by arity. At the size levels the labels and the arms
go with the table by funcId ("The callees of function values, a table by funcId").
Pins: `WasmLadderArmsTest` (the reads once and the same arms one, the outermost among them, a
selector in two digits
whose page names the kept arm, a read behind no cast and a local the selector writes left
where they are, a gain under its blocks not taken), `WasmTreeShakerCorpusTest` (the pass
over the corpus, validated), `WasmLispCompilerIntegrationTest#aSparseArityLadderDispatchesTheSame`.

### A char comparison pair is one code-point compare

`WasmCharCompiler.compileChain` compiles a two-operand `char=`/`char<`/`char<=` as
`pushCode a; pushCode b; i32.eq` -- a literal's code point the `i32.const` it is -- boxed once in
value position and not at all as a test; the n-ary chain (eqref temps, boxed code points) keeps its
shape for three or more operands. Pinned by
`WasmLispCompilerIntegrationTest#aCharComparisonPairIsOneCodePointCompare`. An EH-mode non-literal
operand is `i32.const id; call _chr_code` rather than the trapping cast
([error-handling.md](error-handling.md), "One argument is still checked").

### A conditional in statement position compiles for effect

`WasmExprCompiler.compileForEffect` hands an `if` (and through their expansions
`when`/`unless`/`cond`/`and`/`or`) to `WasmIfCompiler.compileForEffect`: a void wasm `if` whose arms
compile for effect, no `drop` after; an arm that is nil or a literal is no arm, and no `else` is
written. Value position is untouched, and state-machine mode does not reach it (its `if` routes
resumes through its arms). Pinned by
`WasmLispCompilerIntegrationTest#aConditionalInStatementPositionCompilesForEffect`.

### The multiple-value channel's dead stores
`am.ik.wasm.WasmDeadGlobalStores.drop`, behind the peepholes and in front of the move (GC
backend, the `%mv-spill` global's index from the compiler): an interprocedural liveness of one
global, every store no read can see deleted -- [multiple-values.md](multiple-values.md), "A
store no consumer reads", for the rules, the traps and the numbers. A struct field whose
every write is fed by the channel and every read feeds it back is a save slot in the heap
(2026-12-17); its liveness is module-wide, and the 2026-12-17 measurements are there.

### The single-call-site move
`am.ik.wasm.WasmInliner.inline` runs between `WasmPeephole.rewrite` and `WasmTreeShaker.shake` on
BOTH wasm backends, at every `eliminatesDeadCode()` level. A defined function `call`ed from exactly
one place has its body moved to that call site and is left UNREFERENCED for the shake. Nothing is
renumbered here, so an `OwnedDataSegment` claim or a `-Drontolisp.wasm.debug-func-sizes` name map
still reads in the module's own indices. Declined: a callee PINNED by the backend
(`WasmLispCompiler` pins the case-fold owners: their segment claim names them by index); a tail
call to it out of the caller's `try_table`, or one out of its own at a site that is no tail call (a
`return_call` leaves the handler, the moved code would run under it: a `--report-locations` frame
makes both); a callee reading a local of its own before writing it, at a site in a loop (the
default is the entry's, not the pass's); a module with a table or element section. A callee holding
a `try_table` moves since 2026-12-23 ([wasm-landing-pad-refresh.md](wasm-landing-pad-refresh.md)).

**The move alone is a LOSS** -- `wasm-opt --inlining` leaves `zlib` BIGGER, because handed-over
arguments become `local.set`/`local.get` pairs and every local index past 127 costs a second byte.
So the pass is the move plus its arithmetic, all load-bearing: stack hand-over (a callee reading each
parameter once, in order, first, needs no locals), argument substitution of re-materializable
pushes, and **a measured decision** -- the rewritten caller is encoded and abandoned unless strictly
smaller than caller plus callee, so the pass cannot grow the code or function section
(`WasmTreeShakerCorpusTest` asserts it over the corpus, both WASI modes).

- **The wrapper block a `return` needs must declare the handed-over values**:
  `block (type <the callee's own type index>)`, because values pushed before a block are unreachable
  inside one that declares no parameters. A bare `block (result t)` decodes and is invalid -- the bug
  wasm-tools caught that structure assertions could not.
- **Tail calls** (`.kb/wasm-tail-calls.md`): a `return_call X` inside a moved body is
  `call X; br <wrapper>`, except a TRAILING one over nothing but its operands, a bare `call X` --
  the wrapper block would cost exactly what the move saves. Over another value it takes the branch:
  the value left with the callee's frame, and an `end` finds both ("A null test as the branch" below
  leaves `ref.null eq; X; br_on_null 0; return_call F`). At a tail site a body ending in a tail call
  takes no `return` behind it, unless a branch to its own label leaves the wrapper there. A
  trailing `return` over nothing but the results falls off the end the same way (2026-12-30): behind
  the wrapper's `br` no pass in front of the shake saw what the body answered dropped.

**Two things the measured decision alone does not see, both measured on `zlib`.**

1. **A body the duplicate fold would reclaim anyway is worth nothing here, and costs the caller its
   whole size.** A candidate whose (canonical type, code bytes) pair another defined function
   repeats is declined. A CALLER never has a twin (a byte-identical body repeats the same `call`
   immediate, making the callee's call-site count two), so only the callee side needs the test.
2. **Relocating bytes costs REPETITION, which is what the artifact's compressor lives on.** A move
   reclaims only per-function overhead (size prefix, locals byte, `end`, the `call`, a
   function-section entry: 6 to 12 bytes), never a function of body size. So
   `WasmInliner.MAX_MOVED_BODY` caps the moved code entry at **64 bytes**, a measurement: swept over
   the `size-report` corpus, the Cloudflare Worker family and the `--no-gc` browser reactor, the raw
   win grows with the cap, but past 64 bytes the compressed total turns into a LOSS on the GC-heavy
   artifacts, and a Worker's platform limit counts COMPRESSED bytes
   (`size-report/notes/cloudflare-workers.md`). 64 is the smallest budget at which the host-facing
   `--no-gc` modules reach their FULL win. A body the compiler shares between sites that would each
   hold it (`shared`: `%class-designator-runtime`, `.kb/clos.md`, "MOP boundary"; `_vec_set`,
   `.kb/adjustable-arrays.md`, "What an element access costs") is exempt, here and from the last
   move's bound: with one site left it is that site's own code.

**A caller a move rewrote is read off its instruction boundaries**
(`WasmInliner.Caller.scanned`, `WasmSections.instructionStarts`), not decoded again for each callee
it takes: its instructions are the decoded original's and the decoded callees'. A caller no move has
rewritten is still decoded, so a body the decoder refuses keeps its pairs out as before. Measured
2026-12-12 on the `@EnableWebMvc` Worker's module as this pass receives it: 9,201 moves into 5,102
callers, and of the 60 MB of callers decoded 58 MB were callers already rewritten (dispatchers);
2.67 -> 0.68 GB allocated, 0.85 -> 0.35 s (the fastest of seven), the output byte-identical.

**At the size levels a body the merge of constants shares in fewer bytes stays a function**
(`WasmInliner.inlineForSize`). `WasmConstantParams.members` runs that merge's rounds ("Functions the
same but for constants" below) over a module it throws away, a function this pass would move
counted at the bytes its moved body has, and what is a member of a group that pays is left where it
is. Every call names the first of its callee's identical twins before that
(`WasmBodyFolder.redirectCalls`; the shake's fold made them one only behind both passes): two
functions calling two twins are the same.

- **Trap: every round is asked for.** One round's members alone (Boot's Worker 3,889,281 ->
  3,873,802 B) left the functions the second round merges to be moved into the arms of a dispatch
  whose arms were callees: 500 `X$Annotations.a<N>()` into `%own-annotation`'s four parts, no table
  of functions then, and the first `GET /` compiled 2,040,312 B of machine code for 1,985,996; with
  the twins one and one round 2,134,572. With every round they are calls of one body.
- Boot's Worker, the pass alone: 3,889,281 / 2,019,081 -> 3,850,094 / 2,012,948; rest-controller's
  1,760,484 / 888,914 -> 1,747,494 / 885,814; the Lisp Workers -0.2 to -0.6 KB.
- **Measured** (2026-12-23, raw / gzip -9, from `38aa7cce0` with the spread dispatcher's part above,
  the bound of "The arms of a dispatch" and the hash of
  [symbol-runtime-api.md](symbol-runtime-api.md)): of 95 modules (the Java examples at the default
  level and at size, size-report's programs and Workers, the closed Workers and components) 69
  smaller, 26 the same size, none larger, raw 43,683,883 -> 42,263,131, gzip 16,080,300 ->
  15,830,772 (gzip larger: yavi-booking at size +356, yavi-member at the default level +377).

  | module | before | after |
  | --- | --- | --- |
  | spring-boot-webmvc's Worker | 3,897,466 / 2,020,170 | 3,851,153 / 2,013,909 |
  | its component | 4,024,430 / 2,057,884 | 3,968,377 / 2,051,647 |
  | spring-boot-rest-client's Worker | 3,987,340 / 2,056,656 | 3,933,463 / 2,051,554 |
  | rest-controller's Worker | 1,764,683 / 890,130 | 1,747,695 / 886,372 |
  | its component | 1,839,333 / 920,915 | 1,819,498 / 916,980 |
  | mvcfn `-Pspring`'s Worker | 1,558,213 / 783,162 | 1,546,973 / 780,988 |
  | hello-mvcfn `-Pspring`'s Worker | 743,387 / 415,923 | 737,880 / 414,344 |
  | its component | 769,333 / 427,124 | 763,508 / 425,303 |
  | hello-servlet's Worker | 199,908 / 88,104 | 197,151 / 87,301 |
  | hello-clack's Worker | 753,689 / 291,611 | 694,122 / 280,663 |
  | hello-ningle's | 1,627,084 / 568,296 | 1,405,416 / 531,517 |
  | hello-tiny-routes' | 786,993 / 304,452 | 723,573 / 293,521 |

Pins: `WasmInlinerTest#aBodyTheMergeOfConstantsSharesInFewerBytesIsNotWorthMoving` (one round, two,
callees that are twins, a pinned one).

**Where it is the only move, a dead caller is none and the budget is for a body's own bytes** (the
default level and `--no-gc`; `inline`'s `only`). The module is not shaken yet, so a helper the
program calls once has calls in the runtime functions the program does not reach, too: the census
and the twins are the reachable bodies' (`WasmTreeShaker.reachableBodies`). And `MAX_MOVED_BODY`
is asked of what a body had before others moved into it: else one that took its callee went over it and
stayed a function, a loss of what its own move saves (the census alone left one of 71 small programs
3 B larger).

- **Not at the size levels.** The merges behind the first move live on the functions the dead callers
  leave there, and `inlineLast` below moves what is left of them: the census made zlib 63,962 -> 64,224,
  the budget httpbin's Worker 26 B larger and `Server.java`'s 53.
- **Measured** (2026-12-24, raw / `gzip -9`, the two alone, at the default level): the 71 programs
  616,682 -> 614,331, none larger; zlib 118,672 / 36,810 -> 118,594 / 36,804; httpbin 227,513 /
  67,352 -> 227,457 / 67,318; `Server.java` 321,737 / 97,685 -> 321,578 / 97,611;
  hello-clack 1,308,835 / 337,617 -> 1,308,767 / 337,637, the budget no part of it.

- **It wants the peepholes' last run** (`finish`): `WasmCallSites` hands a constant to a body that is
  now a function of its own, boxed in front of the unboxing, and nothing else folds it
  (`WasmRefTypeFolderTest#anOptionalNoCallPassesCostsNothingOnceTheMarkerTestIsDecided`).

Pins: `WasmInlinerTest#aCalleeWithTwoCallSitesAnExportOrARecursiveBodyIsLeftAlone` (its last row),
`#aBodyBiggerThanTheBudgetStaysWhereItIsUntilTheLastMove` (the chain).

**At the size levels the move is made once more, over the finished module**
(`WasmInliner.inlineLast`, behind the merges, the factoring and the unboxing; behind it the locals
sunk, copied, tested, coalesced and ordered again): no pass behind it makes one body of two, so a
body moves whatever its size.
What it leaves is a function nothing names, which `WasmOperandParams.merge` drops.

- **Caller and callee together at most 2,048 B** (`MAX_CALLER`): an engine compiles a function whole
  at its first call. Without a bound Boot's first `GET /` took 317 ms for 255. Seven modules' sum
  against the "before" below: -347,114 B at 512, -377,567 at 1,024 (-363,973 where a body moved inside
  a construct is at most 256 B), -396,000 at 2,048.
- **None into the runtime's functions** (`keptWhole`), which every path runs through: one hot start-up
  function of 376 -> 824 B was 5,160 -> 23,836 B of optimized code, `_initialize` 5 ms longer and the
  process 20-29. The rule costs 0.6-0.85 KB a module. An id test is the exception ("A test is compiled
  as a test" above). A run of instructions made a function takes a body as well (`WasmOutliner.Outlined.made`,
  2026-12-30), though no index of the emitted module is its: what it alone calls it calls wherever it
  stood. Else a `cdr` in front of a `car`, five times, was 8 B larger than with no run made.
- **An argument pushed right in front of the call is written again although one in front of it is
  computed**, in this move only: hello-clack 254 B smaller, `http/Server.java` 149; with the first move
  doing it as well they are 529 and 80 B larger than that (more bodies move than the merges get back).
- **None into or out of the functions `WasmKeyedCallees` reads** (the dispatchers of function values,
  the readers).
- In front of `WasmUntargetedBlocks.unwrap`: behind it a module is 1.2-1.4 KB larger.
- A `return_call_ref` in a body moved to a plain site is a `call_ref` and the branch out, as a
  `return_call` is a `call`. The merge's declarative segment does not decline the module as a table
  does; a function a global's initializer names stays.

Measured 2026-12-23 (raw / gzip -9), from `bd1092fa4` with the merge of operands below, the second run
of the forwarders and this move:

| module | before | after |
| --- | --- | --- |
| spring-boot-webmvc's Worker | 3,685,399 / 1,974,602 | 3,552,199 / 1,960,395 |
| its start-up left to the module | 4,066,457 / 1,994,909 | 3,913,534 / 1,978,884 |
| its component | 3,801,510 / 2,010,313 | 3,663,618 / 1,997,405 |
| spring-boot-rest-client's Worker | 3,768,269 / 2,011,216 | 3,630,615 / 1,998,371 |
| rest-controller's Worker | 1,673,991 / 867,899 | 1,633,558 / 868,846 |
| under `@EnableWebMvc` | 1,867,858 / 982,249 | 1,821,909 / 979,792 |
| mvcfn `-Pspring`'s Worker | 1,486,580 / 767,315 | 1,451,546 / 766,420 |
| hello-mvcfn `-Pspring`'s Worker | 719,091 / 409,388 | 704,717 / 409,861 |
| hello-servlet's Worker | 193,949 / 87,322 | 190,243 / 87,257 |
| hello-clack's Worker | 688,041 / 279,254 | 679,537 / 279,657 |
| hello-ningle's | 1,389,762 / 531,155 | 1,358,433 / 530,474 |
| hello-tiny-routes' | 718,782 / 293,063 | 710,162 / 292,951 |
| the ci-spec corpus at `size` | 4,011,741 / 1,315,854 | 3,918,250 / 1,317,236 |

Of Boot's 133,200 B the merge of operands is 58,578 (gzip +3,050), the second forwarding 16,431
(-13,574), this move and the environment parameters no slot keeps ("The callees of function values")
58,191 (-3,683). 94 modules at the size levels (the Java examples, size-report's, the corpus, the
Workers, the components' cores): none larger, 93,879,829 -> 91,111,664 / 40,706,374 -> 40,647,585,
gzip larger on 57 (at most +2,794, the corpus as a component). 28 at the default level, the
forwarding's alone: none larger, -23,931 / -14,024. The first fetch under node 24, two builds started
together, the median of the differences: Boot's +2.4 ms of 321 (41 pairs, load 50-190) and +3.1 of 199
(45, load 28), -0.6 of 195 with no full collection in the window ([startup-image.md](startup-image.md),
"Traps of the measure"; 41 pairs, process CPU -3.4 of 421); rest-controller's -1.9 of 216, hello-ningle's
-6.7 of 211, hello-clack's -1.9 of 86 (31 each). `shakeCore`'s CPU for Boot's Worker 268 -> 265 s
(medians of three pairs).
Pins: `WasmInlinerTest#aBodyBiggerThanTheBudgetStaysWhereItIsUntilTheLastMove`,
`WasmLispCompilerTest#aFunctionCalledOnceIsPartOfItsCallerAtTheSizeLevel`.

**The prize is the small host-facing module, not the library** (on the GC backend's library
programs the win is a rounding error by design; binaryen recovers more on `zlib` only by
re-encoding locals across the whole function afterwards).

### The single-use local
`am.ik.wasm.WasmLocalSink.sink` runs behind `WasmInliner.inline` and in front of the shake on BOTH
wasm backends, at every `eliminatesDeadCode()` level; on the GC backend again behind the last
single-call-site move and in front of the ends of the frames (below), over the locals those left. A
pure expression written to a local and read from there ONCE, at a point the write dominates, moves
to the read, and a local nothing names any more goes, those above it moving down an index. It also
deletes dead writes (below) and writes an adjacent `set N; get N` as `tee N`; the real programs'
frames shed a third or more of their locals BEFORE `WasmLocalOrder` sees them. It renumbers only a
function's own locals, so every index-addressed claim the shake reads holds.

- **The reads counted are the WRITE's, not its local's**: the merge of the locals gives one slot to
  several values. A read's own write is the last in front of it where that dominates it and no other
  comes round a loop to it; which writes another path reads, one solution of `WasmLocalFlow` with
  those reads left out tells. Over the values held (below) worth 8,520 B of spring-boot-webmvc's
  Worker, 17,996 of the ci-spec corpus, 11,941 of it at size (2026-12-24).
- **An allocation sinks only while it is still evaluated ONCE**: never as a copy, and never into a
  loop the write is outside of, where a closure built once would be rebuilt, cell and all, every
  iteration. The inputs' unchanged-range extends to the end of the outermost `loop` opened after the
  write and still open at the read; the write must dominate the read.
- A `tee` sinks a COPY, only when the copy is shorter than the `tee` plus the `get`.
- **A round is linear in the body, and a chain is one round**: a moved expression reading a local
  moved this round NESTS at the read, its legality facts carried up the nesting, its length held to
  `MAX_WALK` (32), which bounds the operand stack. One-link-per-round made a backquote template of N
  elements (the inliner's cons hand-over chain) quadratic.

**Only the bodies the shake will keep are sunk** (`sink(module, true)`): a body no export or start
function reaches through `call` edges (`WasmTreeShaker.reachableBodies`, a superset of the shake's
roots) is copied as is -- output-identical because the sink never adds a call, and it was nearly
all the pass's time. The peepholes and the move cannot skip dead bodies: the move counts call sites
and looks for byte-identical twins in EVERY body.

Pins: `WasmLocalSinkTest` (the unreachable body left alone, the sink, the gap, the renumbering, the
loop-carried input, the undominated read, the global across a call, direct or not, the tee copy, the
allocation that is never copied nor sunk into a loop, the dead writes, the chained round, the
adjacent pair, a 2,000-link hand-over chain collected in ONE round), `WasmFrameEndsTest#stores` (one
of a slot's several values), `WideListStackTest`'s backquote leg on `.wasm` (50,000 links),
`WasmTreeShakerCorpusTest` (the whole `ci-spec` corpus at every level validates and round-trips) and
`WasmLispCompilerIntegrationTest.mapcanMapconLongInput` / `sequenceBoundingKeywords` (a closure's
cell mutated across iterations -- the two that caught the allocation rule).

### A store no path reads (every level)
`WasmLocalSink` too: a store whose local is stored again first, or not read behind it, is not made
(`WasmLocalFlow`'s liveness of every local). Once the merge gives a slot to several locals, a slot
has loads of other values than the store's. Most are the `local.tee` of a value used off the stack
at once, which the order of the operands and the null tests' branches leave.

- **Where it asks**: in front of the first merge, where such a store keeps its slot from every local
  live there; behind the last single-call-site move; in front of the ends of the frames, and in each
  body those change until neither finds more, the rules leaving some again. hello-servlet's Worker:
  666 B at the places the sink stood in already, 93 in front of the merge, 228 in the ends' rounds
  (the same bytes as five turns over the whole module). A merge of the locals once more behind it: 4 B.
- **Not on the way to the shake**, `sink(module, true)`: no slot has two values there. 2 to 108 B a
  module, for 3 s of CPU of the 130 `shakeCore` takes on hello-mvcfn-spring's. The `--no-gc` backend
  sinks behind its shake for it.
- **A local that is never null keeps its stores while something reads it**: validation asks for one
  in front of a load in its frame or one around it, whichever store the load reads. No module
  measured has a dead one.
- A store's `drop` stays where a call made the value: no call goes.

Measured 2026-12-24 against `ab8465c9d`, raw / gzip -9; the last column is what a write's one read
taken from it (above, "The single-use local") and the values held on the operand stack (below, "The
order of the operands") take off after that, of a component its core module's:

| | before | after | values held |
| --- | ---: | ---: | ---: |
| hello-servlet's Worker | 179,334 / 86,511 | 178,349 / 86,131 | -1,751 / -560 |
| hello-mvcfn `-Pspring`'s | 662,853 / 402,040 | 657,804 / 399,848 | -5,134 / -1,726 |
| the same, `--optimize=size` | 4,291,903 / 1,502,272 | 4,098,407 / 1,490,840 | -28,242 / -4,940 |
| mvcfn `-Pspring`'s | 1,358,463 / 749,708 | 1,345,561 / 744,815 | -11,712 / -4,060 |
| the same, `--optimize=size` | 4,444,634 / 1,547,489 | 4,244,206 / 1,538,743 | -29,103 / -5,312 |
| rest-controller's | 1,528,658 / 849,088 | 1,515,007 / 843,931 | -12,797 / -3,545 |
| under `@EnableWebMvc` | 1,704,934 / 961,103 | 1,688,727 / 953,911 | -13,953 / -4,315 |
| spring-boot-webmvc's | 3,322,637 / 1,916,855 | 3,284,015 / 1,904,197 | -30,175 / -10,384 |
| its start-up left to the module | 3,652,795 / 1,933,313 | 3,612,010 / 1,920,451 | -36,368 / -14,864 |
| spring-boot-rest-client's | 3,393,614 / 1,954,082 | 3,354,442 / 1,940,933 | -35,011 / -10,568 |
| rest-controller's component | 1,594,794 / 881,866 | 1,581,842 / 876,182 | -20,389 / -5,506 |
| spring-boot-webmvc's | 3,433,187 / 1,956,371 | 3,394,953 / 1,942,786 | -45,962 / -12,977 |
| at `--optimize=size` | 13,402,946 / 3,970,026 | 12,860,009 / 3,953,624 | -75,466 / -12,982 |
| at the default level | 23,957,261 / 4,880,228 | 23,633,191 / 4,867,582 | -102,766 / -26,188 |
| spring-boot-rest-client's | 3,488,912 / 1,984,280 | 3,450,282 / 1,970,632 | -46,248 / -13,718 |
| ci-spec corpus in one program, Preview 1 | 11,375,471 / 1,978,133 | 11,341,932 / 1,971,288 | -126,076 / -29,877 |
| the same, `--optimize=size` | 3,719,260 / 1,301,396 | 3,697,835 / 1,295,067 | -100,170 / -23,773 |
| the same, a component | 11,435,602 / 2,001,001 | 11,398,336 / 1,993,563 | -125,987 / -31,718 |

At size without `closed` Spring's modules lose 4 % and not 1: half of mvcfn's 200,428 B are the
stores in front of the merge, half the runs made functions (below), a run ending at a store: 563 more
of them. Of 92 programs of the size report, the Java examples and the Workers 72 shrink, 20 are
identical and none grows; java-http-server's Worker gains 450 B and the size report's zlib at
`--optimize` 62 by `gzip -9` alone (zlib has both smaller). The first request under node 24, thread
CPU, medians: spring-boot-webmvc's 324.7 -> 323.4 ms over 30 processes each in turn, mvcfn's 215.9 ->
212.3 over 16, rest-controller's 211.1 -> 211.8 and hello-mvcfn's 107.3 -> 108.1 over 12. The liveness
is 2.5 % of the CPU `shakeCore` takes on spring-boot-webmvc's, half of what it was with the locals
asked for too whose one store dominates the last load.

The values held: of 116 modules (the size report, the Java examples, the Workers, the components)
113 shrink and 3 are identical; httpbin at size gains 19 B by `gzip -9` alone. The first request,
thread CPU, the median of the rounds' differences and its 95 % interval, a copy of the module before
beside it: spring-boot-webmvc's -6.2 ms [-14.2, +4.2] of 327 over 24 rounds, the copy -6.8 [-8.3,
-2.7]; rest-controller's -1.7 [-4.5, +1.5] of 215 over 40, the copy +1.5 [-2.8, +4.4]; mvcfn's +2.2
[-1.9, +7.8] of 217 over 40, the copy +0.5 [-3.2, +3.0].

Pins: `WasmFrameEndsTest#stores` (one path of two, a loop's next round, a handler alone, of a call,
one through the table and a throw, the branches on null, a table of labels, a tail call, a parameter,
the never-null local), `WasmTreeShakerCorpusTest`.

### A parameter no body reads
`am.ik.wasm.WasmUnusedParams.drop`, behind the sink and in front of the shake (GC backend; `--no-gc`
has no closure environment). Every compiled defun takes the closure environment as parameter 0 and
reads none: each direct call pushed a `ref.null eq` for it. A parameter goes, with its argument at
every call, when the function is reached by `call`/`return_call` alone (no export, start or table),
its body names no such local, and every call pushes the argument with one deletable instruction
(`ref.null`, a constant, `local.get`, `global.get`). The argument is found by following the operand
stack from the body's start; a value a branch may carry out of its block (`br_if`, `br_on_cast*`)
is nobody's to delete, and a body outside `WasmCodeModel`'s subset keeps every parameter of every
function it calls. The function takes a type of the module's, else one appended (the shake drops
the types nothing names any more); its locals move down. A dispatcher case of a defun passes
`ref.null eq`, not the closure's environment field (a defun's value is `{funcId, null}`), so the
ladders do not keep the parameter.

Measured 2026-12-07 (raw / gzip): spring-di Preview 1 5,951,220 -> 5,789,454 B (1,563,203 ->
1,541,715), `--optimize=size` 4,986,438 -> 4,812,338, the component 5,930,931 -> 5,769,113, the
component at size 4,972,292 -> 4,798,162; the ci-spec corpus -348 to -351 KB at each level and
target; size-report every row equal or smaller raw (Workers -2 to -111 KB, zlib -1.6 KB, the
`--optimize=off` rows -14 B with gzip +4 to +12 B). The parameters the passes behind it leave
unread, and those a constant or another stands for: below, "What every call of a function does".
Pins: `WasmUnusedParamsTest`, `WasmTreeShakerCorpusTest` (the corpus validates at every level).

An argument made where it is passed (`struct.new`, `struct.new_default`, `array.new_fixed`,
`ref.i31`) goes too: a `drop` stands behind it, which the peepholes and the sink take apart.

### The initial memory, packed
`am.ik.wasm.WasmDataPack.pack`, the last step of `shakeCore` (after `WasmLiteralTable`): the
active data segments -- string literals, tables, layouts, the registry, a third of a large Java
program's module -- become one passive segment of LZ4-style sequences, and a function the start
section now names reads it as a GC byte array (`array.new_data`, no room taken in linear memory),
writes each sequence's literals out of the segment where they lie (`memory.init`, a sequence of
none no call: against a byte a turn, 17 B less of decoder and 2 of the 12-14 ms of a stream of
1.36 MB under node 24, [startup-image.md](startup-image.md), "The first request") and its
match by `memory.copy` (the copied span doubling while a match overlaps itself), drops the
segment behind the last sequence and calls the start function the module had. **It writes only
the run of segments no gap of 64 KiB interrupts holding the most bytes**,
the gaps inside it as the zeros they were: a component's core imports its memory, and the pages
below its data (`0x60000` on) are the adapter's, where the low cells' two segments stay active.
The passive segments keep their order, compacted to the front, the kept active segments after
them and the packed one last; every `array.new_data`/`array.init_data`/`memory.init`/`data.drop`
data index is renumbered (`WasmSections.RefKind.DATA`, recorded by `scanFinishedBody`), so no
empty placeholder segment is left. Not for a served component (decoded per instance); a
`--no-wasi` module (a Worker) packs too (raw bytes are the target its size is asked in, gzip a
few percent either way), keeping PACKED layout records (and intern rows, while the intern table
had rows: [symbol-runtime-api.md](symbol-runtime-api.md)): WIDE grew modules under
`MIN_SAVING` (hello-java +183 B, Calc +181, httpbin +2,767, httpbin component core +2,612) and
was 4,997 B larger than PACKED on rest-controller `Application` even packed. Not where it saves
under `MIN_SAVING` (below).

Measured 2026-12-07: spring-di Preview 1 5,770,038 -> 4,685,025 B (gzip 1,540,235 -> 1,578,234),
`--optimize=size` 4,652,683 -> 3,567,557 (gzip 1,233,161 -> 1,270,928), the component 5,749,697 ->
4,691,606, at size 4,631,410 -> 3,573,319; the ci-spec corpus -2.0 MB at each level and target
(gzip -4 KB to +1.2 KB); size-report byte-identical (its rows are `--no-wasi` or under the
saving). Start-up the same within noise (median of 7, cached 0.237 -> 0.226 s, uncached 1.476 ->
1.486 s): decoding 1.86 MB of image is a few milliseconds. Gzip grows because sequences compress
worse than the text; raw bytes are what this minimizes ([size-measurement.md](size-measurement.md)).

**Dropping the empty placeholder segments (2026-12-17)** -- 2 B each, the active segments the
pack swallowed: spring-di (142 of them) Preview 1 3,664,263 -> 3,663,975 B (gzip -9 1,068,324 ->
1,068,819), size 1,810,329 -> 1,810,041 (838,325 -> 837,535), component 3,676,512 -> 3,676,216
(1,073,992 -> 1,074,492), at size 1,821,182 -> 1,820,886 (842,557 -> 842,711); yavi Member
541,871 -> 541,765 / 544,207 -> 544,105 (component), gzip 159,535 -> 159,405 / 160,636 ->
160,578; Booking 721,177 -> 721,077 / 723,742 -> 723,646 (205,932 -> 205,893 / 207,303 ->
207,131); mvcfn 620,890 -> 620,732 (182,899 -> 182,830; component byte-identical: a served
component packs nothing). The gzip move is alignment noise (-790 to +500 B). A Worker
(`--no-wasi`) is byte-identical before it packs its data by default. Pins: `WasmDataPackTest` (the passive segments compacted and
their data indices renumbered, the decoder's own index, the memory read back, a far segment
left active, the module left alone under the saving), `WasmTreeShakerCorpusTest`,
`JavaSpecE2eTest`.

**The saving floor: 256 B (2026-12-28; 16 KiB at first, 1 KiB from 2026-12-22).**
`DataPackSegments.MIN_SAVING` counts the decoder, so packing never grows raw. **Trap: under a
floor a module whose data SHRINKS stops packing and is larger by as much**: at 16 KiB, compact
character tables left httpbin 13.6 KiB to save, unpacked, 146,879 -> 160,261 B raw; at 1 KiB, some
40 dead bytes less left four of 669 ci-spec programs 1,010 to 1,015 to save, and 762 to 918 B
larger. What a floor is for is gzip: the decoder and a stream no compressor gains on are 170 to 270 B of it in a
small module, for 33 to 48 B raw where that is 4.7 KB and 480 to 730 where it is 10 to 13. So 256:
of those 669 at `--optimize` 144 are smaller, 104,336 B raw together for 39,211 of gzip -9, none
larger; the Workers and spring-di were over 1 KiB. A test that looks for a text in a module reads it
through `UnpackedData.of`, or passes for the packing.

**The Worker's data packed (2026-12-18)** -- raw / `gzip -9 -n` (B). Every non-served target
packs its initial memory with `WasmDataPack`, a `--no-wasi` module (a Worker) included, and a
`--no-wasi` module keeps PACKED layout records and intern rows: WIDE grew the modules that pack
skips under `MIN_SAVING` (hello-java +183 B (3,041 against 2,858), Calc +181, httpbin +2,767,
httpbin component core +2,612), and was 4,997 B larger on rest-controller `Application` even
packed (2,234,510 against 2,229,513). Zone tables stay text: `WasmDataPack`'s LZ4 over the whole
image reads all regions in 55,393 B against 61,445 B for pre-packed chars packed again, and needs
no decoder. Workers before -> after (raw / gzip): rest-controller `Application` 2,852,540 /
1,059,914 -> 2,229,513 / 1,089,083; `WebMvcApplication` 2,334,331 / 849,834 -> 1,867,840 /
873,396; hello-mvcfn-spring 2,346,614 / 886,583 -> 1,842,501 / 909,959 (`--optimize=size`
5,780,123 / 1,711,087 -> 5,231,091 / 1,734,827); hello-mvcfn lite 303,082 / 117,266 -> 266,022 /
116,933; mvcfn-spring 2,450,196 / 923,532 -> 1,929,708 / 946,648; spring-proxies 4,566,641 /
1,138,369 -> 2,164,734 / 1,101,337; spring-di's four kinds byte-identical; spring-boot-webmvc
Worker (`mvn package`, `target/worker/worker.wasm`) 7,048,481 / 2,457,756 -> 5,252,178 /
2,513,986; 31 Java examples at default and size: 1 smaller / 30 same / 0 larger (raw -40,479 each,
hello-jdbc); size-report 39 rows 16 smaller / 23 same / 0 larger (raw -9,657,540, gzip -280,846;
gzip grows only on hello-servlet-one-source, +396 B). Pins: `WasmExportCompilerTest`
(`noWasiModeOmitsWasiImports`, passive data), `WasmDataPackTest`, `JavaZoneRulesTest`,
`WasmTreeShakerCorpusTest`, `JavaSpecE2eTest`, `FetchSpecE2eTest#javaHttpServer` (profiles=spring).

**A served component's data packed at `closed` (2026-12-21)** -- `packsData()`, raw / gzip -9, the
first request in ms (wasmtime 51 serve, the same first heap): `spring-boot-webmvc` run where
compiled 7,038,371 / 2,423,670 -> 5,191,288 / 2,494,473, 387 -> 359; `rest-controller` 3,216,789 /
1,133,695 -> 2,482,571 / 1,163,347, 199 -> 127; `hello-mvcfn-spring` 1,296,238 / 485,525 -> 939,668
/ 502,483, 75 -> 66; `hello-servlet` 298,794 / 117,007 -> 271,719 / 117,639, 3.7 -> 4.0. Decoding
costs no more than the smaller module saves. The other levels' served components stay unpacked.

**The Worker's data packed: the package time (2026-12-18)** -- spring-boot-webmvc `mvn package`
took 654 s bare and 820 s packed (round 7, host load average 55-128); the logs place the delta in
the worker wasm compile (component 05:47:31 / 05:58:43, worker 05:52:14 / 06:05:59: 4m43s ->
7m16s), not in the component. `WasmDataPack.pack` alone on the 7,048,481 B bare module takes
0.16-0.48 s (3 runs). The same worker compile alone with `/usr/bin/time -v` (AOT sources of the
example): before user 956.34 + sys 41.00 = 997.34 s CPU, wall 5:15.78; after user 947.05 + sys
33.53 = 980.58 s CPU, wall 5:21.54 (load average 24.5). No duplicated packing: the pom sets
`startupImage=true`, so `WasmSourceCompiler.smaller` is not run (one compile); a Worker without
it compiles the started and left programs on two threads and each packs its own module, 0.2-0.5 s
each. The package wall difference was contention; CPU work did not grow.

**The data pack's match search** -- `WasmDataPack.compress` takes the parse that costs the fewest
stream bytes, from the last byte back over each place's longest match among 256 chain places
(2026-12-27). A tie goes to the match, which starts the literal count anew: against the smaller of a
greedy and a lazy search no input came out larger (180,000 random texts, up to 3 of 32 B smaller;
one byte was lost now and then with ties to the literal). It takes 0.2 s per MB. The images of
hiragana `infer` 9,389 -> 9,191 B, `clojure/macros` 41,427 -> 41,170, hello-clack 17,968 -> 17,888;
`gzip -9` of a module goes either way by up to 250 B (llm -119 raw, +243). It was needed because a
module's literals keep their first-use order: dropping dead definitions reorders them, which cost
`infer` 23 B with the same functions.

Before it, the smaller of the greedy search over 32 places and a lazy search over 256 (2026-12-18)
against the greedy one alone, raw / `gzip -9 -n`:
rest-controller `Application` 2,229,512 / 1,089,081 -> 2,211,181 / 1,078,115, its start-up
left 2,467,815 / 1,159,548 -> 2,449,153 / 1,147,526, `WebMvcApplication` 1,867,840 / 873,396 ->
1,853,338 / 864,947, hello-mvcfn-spring 1,842,514 / 909,958 -> 1,826,851 / 899,752 (size
5,154,882 / 1,731,328 -> 5,145,925 / 1,722,800), hello-mvcfn lite 266,022 / 116,933 ->
263,877 / 116,694, mvcfn-spring 1,929,708 / 946,648 -> 1,913,781 / 938,403, spring-proxies
2,164,734 / 1,101,337 -> 2,128,789 / 1,082,018, spring-di 3,624,015 / 1,064,266 -> 3,609,810
/ 1,055,480, its size 1,711,775 / 819,941 -> 1,704,743 / 813,554, component 3,636,346 /
1,070,306 -> 3,622,168 / 1,061,355, size component 1,722,968 / 826,207 -> 1,715,973 / 820,038;
spring-boot-webmvc Worker (`mvn package`) 5,252,178 / 2,513,986 -> 5,207,828 / 2,488,538.
Java examples 31 default: 9 smaller /
22 same / 0 larger (raw -30,041, gzip -11,130); at size: 8 smaller / 23 same / 0 larger (raw
-8,067, gzip -6,210). `size-report` 39 rows: 15 smaller / 24 same / 0 larger (raw -54,115,
gzip -26,276).
Pins: `WasmDataPackTest` (both encoders on a match a byte later, and the Huffman round
trip), `WasmTreeShakerCorpusTest`. Left out: a variable-length distance (LEB128 distances
would shrink the LZ4 image by 11,459 B on `Application`, 8,298 B on hello-mvcfn-spring)
changes the decoder and adds start-up instructions.

**The size levels' second pack** (`--optimize=size`, `closed`) is `WasmHuffmanDataPack`, below.
The segment reading, the span's choice, the renumbering and the module made again are
`am.ik.wasm.DataPackSegments`' (`image`, `Rebuild`), one copy for both packs
(`PackageCycleTest`).

### The initial memory, packed: Huffman codes by block
`am.ik.wasm.WasmHuffmanDataPack` (2026-12-22), the second pack `WasmDataPack.pack(module, true)`
weighs: LZ77 tokens over the whole image as the window, canonical Huffman codes that change by
block, decoded where the image stands. Three classes: `HuffmanPackFormat` (the stream),
`HuffmanPackEncoder` (2026-12-24, below), `WasmHuffmanDataPack` (the decoder's bodies). **The size levels take the smaller raw module of the
two** (`size` and `closed`, a component serving requests at `closed` included, though each
of its instances decodes its memory: the user's decision, 2026-12-22); the default level
keeps LZ4. At `size` a served component packs nothing (`WasmLispCompiler.packsData`). Pins:
`WasmExportCompilerTest#serveComponentExportsTheIncomingHandlerAndAtClosedTakesTheSmallerPack`;
the components run by `FetchSpecE2eTest`'s `component-closed` legs.

Served components at `closed` (2026-12-22, merged with `1f85c7162`, raw / `gzip -9 -n`; LZ4
is the same tree without the rule; every Worker beside them is the same bytes):

| component | LZ4 | the smaller of the two |
| --- | --- | --- |
| `hello-mvcfn` (lite) | 262,166 / 115,374 | 252,055 / 113,273 |
| `hello-mvcfn -Pspring` | 907,801 / 488,439 | 804,124 / 431,579 |
| `rest-controller` | 2,133,862 / 1,041,145 | 1,949,091 / 937,741 |
| `rest-controller -Pwebmvc` | 2,419,672 / 1,183,958 | 2,195,740 / 1,054,642 |
| `spring-boot-rest-client` | 5,060,214 / 2,438,899 | 4,598,979 / 2,177,491 |
| `spring-boot-webmvc` | 4,973,034 / 2,407,212 | 4,518,870 / 2,149,821 |
| its start-up left to it | 5,337,109 / 2,397,498 | 4,957,228 / 2,172,687 |

A first request under `wasmtime serve -C cache=n` 51.0.0 on those (load 10-45, launches in
turn, median of 5-6, LZ4 -> smaller, ms): `spring-boot-webmvc` 104 -> 112 (99-129, 109-128),
its start-up left to it 1,157 -> 1,197, `rest-controller` 64 -> 60, `hello-mvcfn -Pspring`
25 -> 30; the compile's CPU is the same.

- **Why codes by block, and no adaptive coder**: three coders were built and measured on the
  Boot Worker's image (3,208,784 B at `e59586aca`; a module holding the image alone, raw /
  `gzip -9 -n`): LZ4 1,357,235 / 1,152,377; one table of codes a module over a 64 KB window
  1,200,842 / 1,187,555; an adaptive binary range coder over the whole image (11-bit
  probabilities, 1,220 of them) 919,614 / 917,559; this 878,564 / 874,756. The range coder
  decoded in 5 times this one's time (the table below) and was first taken for its bytes;
  the user's decision of 2026-12-22 was a coder between it and LZ4 in its place, and the one
  built is the smaller as well, so the range coder and the one-table pack are gone, no switch
  keeps them. What pays, in the order found (`lab/Lab6.java` of the o86 artefacts, exact
  bits over one lazy parse): the whole image as the window and a match naming one of the
  distances used last (one table: 1,064 KB with one distance kept, 1,048 with three); the
  codes changing every few thousand tokens (blocks of 65,536 tokens 993 KB, 16,384 969, 4,096
  952, runs of 512 joined where that is smaller 939); the parse by prices (937,322 ->
  878,564 as modules).
- **The format** is `HuffmanPackFormat`'s documentation. Fixed by measurement, each on that image
  under a lazy parse: four distances kept (one 958.0 KB and three 944.3 over runs of 2,048
  tokens; two 943.8, three 941.4, four 938.6 over runs of 1,024; they move to the front as
  used, and a block starts with none); main codes of at most 11 bits (12 bits 941.5 KB, 11
  941.4, 10 941.7, 9 945.2; 15 the same as 12), distance codes of 9 (8 +0.4 KB, 10 -0.1);
  slots of four an octave for lengths and distances both (two an octave: lengths +0.1 to
  +0.5 KB, distances +0.7), by a rule, so the decoder holds no table of them. **Measured and
  left out, each 1 KB or less**: a literal's code chosen by its address's low two bits (four
  tables a block: 943.9 against 944.3 KB, the headers taking the gain), a code for a far
  distance's low two bits (-1.0 KB), a block's lengths as the differences from the block
  before (+1.9 KB: the blocks joined are the ones that differ). Without the run of the length
  before in the lengths' coding: +0.7 KB.
- **Decoded in place.** The stream is copied (`memory.init`) to the end of the span and the
  image written from the span's start: a pack knows of no memory free outside its span, and
  the stream as a GC array is read a byte and a bounds check at a time. The decoder holds 56
  to 63 bits behind one `i64.load`, so after a refill it has read `ceil(bits/8) + 7` bytes
  of its block; the encoder keeps two rules (`written`): a token's last byte lies under
  that place as the token starts, and a block's last byte under the next block's first (a
  block starts at a byte, behind the bits read). The stream ends behind the last token that
  keeps them -- in a block's middle its code of the end is written there -- and the rest of
  the image is the stream's tail as it is, at least 16 bytes: the last load reads up to 15
  past the blocks, and the span's end may be the memory's. An image whose end does not
  compress ends in a longer tail, at no cost. **Trap**: the rules are the decoder's reading;
  a decoder holding fewer bits, or reading again elsewhere, needs them worked out again.
  `WasmDataPackTest`'s decoder reads as the wasm does, where the image stands, and fails
  where they no longer hold.
- **The decoder** is three functions, 1,290 B (LZ4's 0.3 KB): the start function, a block, a
  code's table. One call a block and no block over 16,384 tokens: V8 takes a function's
  optimized code at a call, never inside a loop. The three tables and the lengths are one
  `i32` GC array (the image has no room for them, and a tail of their size kept as it is
  would cost every module some 4 KB); an entry holds a slot's plain bits and the bits in front
  of them, so a match costs two lookups and no table of bases. A match of eight bytes or more
  at a distance of eight or more is copied eight bytes at a time, its last eight once more
  to its end, never past it.
- **What it costs where a module starts** (node 24.22.3, load 45-80; a module holding the
  image alone, the median of 15 fresh compiles in one process, then of 11 processes; ms):

  | image | B | not packed | LZ4 | this | one table | range coder |
  | --- | ---: | ---: | ---: | ---: | ---: | ---: |
  | hello-servlet | 60,869 | 0.15 | 0.28 / 0.45 | 0.58 / 0.89 | 1.21 | 1.79 / 2.30 |
  | hello-mvcfn-spring | 715,749 | 0.73 | 2.88 / 3.09 | 5.28 / 5.41 | 10.09 | 20.86 / 20.14 |
  | rest-controller | 1,274,793 | 0.98 | 3.65 / 5.94 | 6.37 / 9.62 | 12.16 | 28.72 / 38.85 |
  | Boot | 3,206,889 | 3.02 | 12.83 / 11.86 | 20.17 / 18.17 | 40.94 | 92.40 / 67.73 |

  Boot's by tier: 20.6 as it runs, 28-29 with `--liftoff-only`, 20.7 with `--no-liftoff`
  (LZ4's 12.2, 15.4, 12.5). Some 690,000 tokens and 200 blocks: by the instructions counted,
  not by a run, a block's lengths read and its tables built are some 15% of it. `wasmtime run` of the precompiled module, the whole
  process (median of 9): LZ4 32 ms, this 32, the one-table pack 64, the range coder 115.
- **The encoder** (`HuffmanPackEncoder`, 2026-12-24; the image of Boot's component, 3,155,937
  B, was 858,528 under the one before it and is 824,896, rest-controller's 350,821 and is
  338,984): every place's matches once (`Matches`: the places of the same first two bytes in a
  tree ordered by what follows, a nearer place always above a farther one, so the walk to a
  place's own meets the nearest place of every longer match; 13 nodes and 2.0 matches a
  place), a greedy parse, then three rounds (more below) of cutting the tokens into blocks
  (`Cuts`: the cheapest path over the cuts every 64 tokens, a block weighed by its symbols'
  entropy and a linear fit of its header) and parsing each block's bytes by the prices of its own
  symbols (`Parser`), with no distance kept at its start, as it is decoded. The first round parses
  from four starts, from the third on the code lengths are chosen with their header (`Steps`). The
  format and the decoder are as they were, and as fast: 181 blocks and 668,423 tokens where there
  were 204 and 669,128. What a part is worth, the stream of the three rounds without it:

  | left out or changed | Boot | rest-controller |
  | --- | ---: | ---: |
  | no match of two bytes at a distance told in full | +14,329 | +3,588 |
  | one way kept to a place, not 1, 4 and 8 a round, told apart by their last three distances (1, 2 and 2: +4,763 and +1,165; 1, 4 and 16: -706 and -250, a quarter more CPU) | +11,473 | +3,812 |
  | two rounds, of 4 and 8 ways (a fourth of 8: -447 and -126, a quarter more CPU) | +284 | +425 |
  | whole bits as every price, not the shares' fractions | +2,696 | +674 |
  | code lengths of the fewest token bits, not with the header's | +1,560 | +895 |
  | cuts every 128 tokens (every 32: -149 and -381) | +1,351 | +415 |
  | a block weighed at the fit's 66 bits, not at 100 more for the tables its decoding builds: 58 and 27 blocks more | +200 | -494 |

- **Trap: a parse by prices goes on using what the tokens before it used**, so a size can hang
  on a few octets far from the bytes it is lost in. The encoder before this one made 858,528 B
  of that image and 862,793 of one differing in 53 octets, all 4 KB in 32 KB of it: rising
  numbers of three base-64 characters, where it pays to tell two bytes at the distance three
  once, as the distance is then kept. No match under three bytes was offered at a distance told
  in full, so whether three was kept was chance, and where it was not the literals grew cheaper
  with each parse. Hence the two-byte matches, a block's own prices, and the first round's
  starts: its greedy tokens, the blocks beside, every symbol alike (without the last a table of
  such numbers is 3,233 to 3,661 B by its first 400 octets, with it 3,229 to 3,249; pin:
  `WasmDataPackTest#theSearchFindsTheMatchesThatPay`). The two images are now 824,896 and
  825,272 B; the first with 50 octets near one place changed at random, six times, 82 to 633 B
  more (295 to 5,489 before). What is left is each block's own chance: a module 0.1% smaller or
  larger says nothing of a change to the code. The two names and their lengths that "Nor is a
  number" (above) cuts from hello-mvcfn's Worker, 20 of the image's 618,994 octets now zeros and
  the code its size, made it 110 B larger, and rest-controller's 39.
- **The later rounds** (2026-12-29): a fourth of 16 ways and, for an image under 2 MB
  (`LARGE_IMAGE`; only Boot's is larger), a fifth of 32. Both move each cut, in turn and by a unit
  at the most, to the token where the two blocks beside it weigh the least (`Cuts.move`: over 124
  images a fourth round is worth 0.29% without it and 0.48% with it; with the cuts of every round
  moved the same, two images larger). Both parse a block up to three times more, Boot's once, by
  the shares of its smallest tokens so far, each use of a symbol bearing its part of the header
  (`Prices.ofUses`).
- **Written are the smallest blocks of any round** that make up the image together (`smallest`): one
  round more makes no stream longer, and a block too many is not taken. So a small image is cut
  every 16 tokens (every 32 from 128 KB on, every 64 from 256 KB on), a block weighed at the fit's
  66 bits, at 40 and 20 in the last two rounds. Boot's keeps 64 tokens and 166 bits.
- **A match no longer than a nearer one** pays where its distance is used again behind it. So a
  place has its nearest 16 (Boot's 8) of three bytes or more, whatever their lengths, and behind
  them the farther ones that are longer than every nearer one (`Matches.nearest`). They are weighed
  from the cheapest way to the place alone: from a dearer one a distance told in full leads to the
  same three last distances for more (a quarter of the CPU, and no byte).

  The streams' bytes and the seconds of CPU on one thread, of 108 images (19 programs' at `size`
  and 89 of ci-spec's cases), of five of 250 KB to 1.2 MB (hello-mvcfn's Worker, rest-controller's,
  spring-di, the two Workers on ningle) and of Boot's:

  | the search | 108 images | the five | Boot |
  | --- | ---: | ---: | ---: |
  | four rounds, of 1, 4, 8 and 16 ways, for every image, the smallest round written | 1,764,001, 117 s | 815,890, 55 s | 800,325, 44 s |
  | this | 1,742,338, 262 s | 809,266, 90 s | 797,385, 37 s |
  | of the matches no longer than a nearer one the nearest alone | 1,746,506, 226 s | | |
  | no fifth round | 1,746,041, 178 s | | |
  | no parse of a block more | 1,744,939, 192 s | | |
  | cuts every 64 tokens | 1,745,088, 227 s | | |
  | a block at 166 bits in every round | 1,750,955, 206 s | | |
  | the last round's blocks alone | 1,743,400, 254 s | | |

  No image is packed larger than by the first line's search: 493 images under 256 KB, many of them
  one program's on several trees, are -1.18% in all, each smaller. A block at 20 bits in every round
  makes one of the 108 larger, at 0 bits 17. **Measured and left out**: a block parsed by what its
  stretches cost exactly (62,208 -> 62,178 B for 20 times the CPU); every place the walk down the
  tree meets as a match, not the nearest (-0.98% where those gave -1.06%); a match taken whole from
  64 bytes on, not 128 (the large images larger); the ways told apart by their last distance alone
  (+2,400 B on Boot's); two turns of `Lengths.withHeader`, not up to eight (-0.96%, not -1.13%).

  Workers, `size-report`'s programs and spring-di at `size`, raw / `gzip -9 -n`, by the first line's
  search and by this, each module's image the same bytes. Of 31, 25 are smaller and the 6 without a
  Huffman pack the same: 9,314,280 / 5,532,761 -> 9,301,472 / 5,519,399 in all.

  | module | before | this |
  | --- | ---: | ---: |
  | hello-mvcfn's Worker over the real Spring | 462,125 / 315,850 | 460,534 / 314,259 |
  | rest-controller's | 1,257,673 / 784,694 | 1,255,441 / 782,513 |
  | spring-boot-webmvc's | 2,772,424 / 1,783,655 | 2,769,484 / 1,780,501 |
  | hello-clack's | 148,253 / 81,889 | 148,096 / 81,707 |
  | hello-ningle's | 533,939 / 267,484 | 533,446 / 266,944 |
  | httpbin's, without Clack | 72,587 / 37,744 | 72,405 / 37,502 |
  | hello-servlet from its source | 137,123 / 75,757 | 136,890 / 75,494 |
  | `size-report`'s zlib | 48,408 / 25,505 | 48,298 / 25,390 |
  | spring-di | 1,032,400 / 624,330 | 1,030,600 / 622,517 |

  Pin: `WasmDataPackTest#theSearchFindsTheMatchesThatPay` (eight parts of 32 symbols each, from any
  token on; records whose ends are at the distance of a head no longer than a nearer one).
- **Its time**: a round's blocks are parsed side by side on up to 8 threads, the matches and the
  cuts too, an image under 16 KB on one, and the stream is the same whatever the threads
  (`WasmDataPackTest` asks 1, 3 and 7). In a fresh JVM at load 15, in turn with the first line's
  search, medians of three:

  | image | B | wall s | CPU s | blocks |
  | --- | ---: | ---: | ---: | ---: |
  | `size-report`'s zlib | 16,986 | 0.42 -> 0.81 | 2.0 -> 5.8 | |
  | httpbin | 31,538 | 0.63 -> 1.26 | 3.3 -> 10.9 | 4 -> 10 |
  | hello-clack | 78,800 | 1.11 -> 1.86 | 10 -> 17 | 12 -> 14 |
  | hello-ningle | 249,734 | 1.58 -> 2.61 | 15 -> 23 | 19 -> 32 |
  | hello-mvcfn | 618,994 | 3.20 -> 4.19 | 29 -> 36 | 46 -> 67 |
  | rest-controller | 1,224,804 | 5.03 -> 6.84 | 47 -> 61 | 87 -> 118 |
  | Boot | 3,088,666 | 9.01 -> 8.40 | 77 -> 72 | 176 -> 176 |

  Boot's Worker's whole build is some 240 s by the wall. An instance under node 24, whose start
  decodes the image: httpbin's 0.64 -> 0.72 ms, hello-clack's 1.4 and 1.4, hello-ningle's 3.7 -> 4.1.

Measured 2026-12-24 on one tree (`102682547`), at `closed`, the encoder before and this one,
raw / `gzip -9 -n`:

| module | before | this |
| --- | ---: | ---: |
| spring-boot-webmvc's component | 3,393,785 / 1,941,861 | 3,356,388 / 1,902,513 |
| its Worker | 3,283,691 / 1,903,983 | 3,247,312 / 1,865,615 |
| rest-controller's component | 1,580,398 / 874,970 | 1,569,366 / 863,402 |
| its Worker | 1,514,945 / 843,860 | 1,504,046 / 832,575 |
| hello-mvcfn's Worker on `webmvc-fn-lite` | 204,866 / 100,378 | 203,903 / 99,280 |
| hello-servlet's | 178,338 / 86,013 | 177,575 / 85,202 |

As the pack receives them at the size levels (`tools/PackAll.java` of the o86 artefacts), Spring's
18 modules, the other Java examples', the Cloudflare Workers' and `size-report`'s 64: 71 smaller, 11
that take no Huffman stream the same bytes, none larger (raw -339,410, gzip -356,120); the default
level's are the same bytes. The ci-spec corpus as one program at `size`: Preview 1 3,696,219 /
1,294,854 -> 3,687,817 / 1,286,088, a component 3,933,111 / 1,313,008 -> 3,921,758 / 1,301,288,
each printing what it did. The start: a module of Boot's image alone 20.9 ms of thread CPU
under node 24 before and 20.8 now, rest-controller's 8.7 and 8.5 (21 fresh compiles in turn); an
instance and its first request under `wasmtime serve` 176.5 and 176.3 ms of the server's CPU on
Boot's component (100 each in turn).

Measured 2026-12-22 against `6be824aa8` (raw / `gzip -9 -n`; Workers at `closed`, each the
CLI's build of its pom's execution, the same bytes as `mvn package`'s; LZ4's column the same
tree with the second pack off):

| Worker | LZ4 | range coder (the tree before) | this |
| --- | --- | --- | --- |
| hello-servlet | 213,354 / 92,250 | 205,344 / 90,257 | 204,648 / 90,548 |
| hello-mvcfn lite | 250,794 / 110,708 | 240,202 / 107,334 | 239,635 / 107,788 |
| hello-mvcfn-spring | 899,349 / 489,790 | 799,624 / 437,424 | 790,619 / 429,211 |
| mvcfn-spring | 1,830,901 / 914,393 | 1,672,878 / 826,168 | 1,659,039 / 813,181 |
| rest-controller | 2,116,215 / 1,053,643 | 1,933,852 / 955,127 | 1,920,414 / 942,676 |
| spring-boot-webmvc | 4,959,485 / 2,444,852 | 4,524,226 / 2,210,788 | 4,486,570 / 2,170,039 |

Boot's -9.5% / -11.2% of LZ4's (its packed module 6,531,120 -> 6,058,206 where the range
coder's 6,095,861 and the one-table pack's 6,375,489: 109% of what the range coder took);
with its start-up left to the module 4,923,336 / 2,212,667; rest-controller's `-Pwebmvc`
2,167,339 / 1,059,200; at `size` hello-mvcfn-spring's 4,953,231 / 1,607,321 and mvcfn-spring's
5,129,623 / 1,657,733. gzip grows on the two smallest (+291, +454 B): the range coder left
2.5 KB of the image as they were, which gzip took. A Worker's difference is its packed
module's to the byte: the passes behind the pack do not see the data. Each Worker answers its
requests as with either pack before (three, three, three, twelve, fifteen, twelve).
`size-report`'s 39 modules: 18 the same bytes, 21 smaller, none larger (raw -111,797,
gzip -93,524; gzip grows on five small Java Workers, +108 to +692 B); its run checks pass,
`zlib`'s component among them. The ci-spec corpus at `size`: Preview 1 5,433,466 /
1,508,040 -> 5,410,331 / 1,483,724, component 5,703,069 / 1,529,006 -> 5,678,884 /
1,502,718, the default level's module the same bytes; each prints the same 3,939 lines to
where the corpus needs the suite's files. LZ4's own pack, moved onto `DataPackSegments`'
`Rebuild`, is the same bytes on the twelve modules packed both ways.

**On the tree merged the same day** (`634961f28`: the character tables' footprint kept, a
class found by a name handed on), the pages' figures: Boot's 4,488,665 / 2,169,779 (the
range coder's there 4,526,000 / 2,208,541), its start-up left to the module 4,922,871 /
2,209,933; rest-controller's 1,919,316 / 941,307, `-Pwebmvc` 2,170,822 / 1,059,367;
mvcfn-spring's 1,658,813 / 812,922 (5,128,393 / 1,656,282 at `size`); hello-mvcfn-spring's
790,692 / 429,162 (4,953,463 / 1,607,383 at `size`); the lite hello-mvcfn's 239,660 /
107,744; hello-servlet's 204,632 / 90,562. **What keeps LZ4 is the same bytes there**
against the tree without the pack: the default level's hello-clack Worker, postgres-hello's
component, mlp, nn-vec and ironclad-demo. `doc/en/compiling/wasm.md`'s size
table measured again there (default -> `size`): ironclad-demo 1,357,816 -> 586,277, nn-vec
46,883 -> 23,076, mlp 32,074 -> 19,778, postgres-hello's component 3,002,282 -> 1,239,255,
hello-clack's Worker 1,520,995 -> 774,609; its run times are 2026-12-10's (at load 35-220
the three programs ran 19-25, 1.3 and 1.8-2.5 times as long at `size`, too far apart to
replace them).

**What the decoding is of a first request** (fresh node processes, the o29 artefacts'
`first-request.mjs`, nine runs of each in turn, load 47-81; the instance's making, the
thread's CPU, median / least, ms):

| Worker | LZ4 | range coder | this | first request's thread CPU, the three |
| --- | --- | --- | --- | --- |
| hello-servlet | 2.0 / 1.0 | 4.0 / 2.0 | 2.0 / 1.0 | 22.6, 18.7, 18.5 |
| hello-mvcfn lite | 2.0 / 1.0 | 6.0 / 5.0 | 2.9 / 2.0 | 34.8, 40.2, 36.5 |
| hello-mvcfn-spring | 8.7 / 6.0 | 28.5 / 22.5 | 12.9 / 10.4 | 106.0, 127.6, 106.2 |
| mvcfn-spring | 18.9 / 15.0 | 48.8 / 44.7 | 20.0 / 19.5 | 217.8, 249.4, 218.5 |
| rest-controller | 19.6 / 18.0 | 54.8 / 51.5 | 23.5 / 22.7 | 208.7, 245.6, 224.6 |
| spring-boot-webmvc | 31.8 / 20.9 | 109.0 / 104.9 | 37.8 / 35.6 | 331.8, 400.5, 358.0 |

Boot's instance by the wall: 33.0, 111.3 and 38.8 ms. Pin: `WasmDataPackTest` (a module
through wasmtime in each mode, the smaller of the two, the format's decoder in place over
its boundaries and an image whose end does not compress, the lengths under a limit),
`WasmTreeShakerCorpusTest`, `FetchSpecE2eTest`'s `closed` legs.

### A call under the operator register (`--optimize=size`)
`am.ik.wasm.WasmBracketedCalls.outline`, at the size level and in the functions written for their bytes, over the shaken module in front of
`WasmLocalOrder`: a call between two stores of constants to one global -- `i32.const K;
global.set G; call F; i32.const C; global.set G`, or the first store alone -- is a call of a
function of F's own type doing all of it, one per (F, G, K, C), made where its sites pay for it.
The global is the operator register around a helper that may reject an operand
([error-handling.md](error-handling.md), "A non-number reaching arithmetic signals a catchable
type-error"), as the JVM's per-(helper, operator) wrappers: spring-di's 11,363 sites at the size
level are 67 pairs over 31 helpers. **Not at the default level: the frame is paid on every
generic call** -- four generic float operations a step under a `handler-case`, 20M steps,
774 -> 829 ms (median of 11, +7 %), for 50 KB of spring-di's default module.

Measured 2026-12-07 (raw / gzip -9): spring-di `--optimize=size` 3,589,333 -> 3,483,224
(1,276,359 -> 1,269,182), the component at size 3,595,305 -> 3,489,182 (1,274,749 ->
1,268,927); hello-mvcfn-spring's Worker 14,527,293 -> 14,232,144 (2,943,586 -> 2,927,654); the
ci-spec corpus at size -207 KB, its output the same. Pins: `WasmBracketedCallsTest`,
`WasmTreeShakerCorpusTest`.

### A null test a call answers (`--optimize=size`)
`am.ik.wasm.WasmNullTests.outline`, at the size level and in the functions written for their bytes, behind the channel's dead stores and in
front of the move: `local.get L` (or `local.tee L`), then `ref.is_null; if (result T) call F else
local.get L end` -- a value tested for null where a call answers null -- is `call W` of a function
of type (L's type) -> T testing its parameter, one per (call, type), made where its sites pay for
it. The call may take the `ref.null` of an environment `WasmUnusedParams` drops after; the sink
takes the tees nothing reads any more. It is the Java subset's dereference, `(or x
(%java-npe))`: spring-di's 9,404 sites, one function. Not at the default level: a frame on every
dereference.

Measured 2026-12-07 (raw / gzip -9): spring-di `--optimize=size` 3,306,984 -> 3,230,354
(1,243,804 -> 1,223,292); hello-mvcfn-spring's Worker 13,799,169 -> 13,683,558 (2,915,447 ->
2,892,188); size-report's Java Worker rows -1.4 to -5.4 KB, the rest the same; the ci-spec corpus
the same output. Pins: `WasmNullTestsTest`, `WasmTreeShakerCorpusTest`.

### A trusted integer read, a slot read's miss
Two more shapes the emitter leaves, each recovered by a module pass: at the size level a
trusted 32-bit read and its two traps are one function a reader and width
(`am.ik.wasm.WasmCheckedReads`, in front of the sink: [wasm-int-fusion.md](wasm-int-fusion.md),
"The size level: the smaller emission of each site"); at the speed levels an inline slot read's
miss takes the value its cast failed on (`am.ik.wasm.WasmCastMisses`, behind `WasmLocalCopies`:
[defstruct.md](defstruct.md), "A call of a predicate or a reader is the primitive").

### The size level's calls, measured at the default level (2026-12-24, none taken)
Each call above, and the two the emitter makes at the size level, switched on alone at the default
level: spring-di's Preview 1 module (3,063,743 B, gzip -9 953,645, at `5405e370a`) and the CPU of
a Java loop through that path (`wasmtime` 51 `run --allow-precompiled`, user + sys, the least of
five to nine runs taken in turn with the baseline's, the machine at load 35-60 of 64).

| as a call at the default level | bytes / gzip | CPU |
| --- | --- | --- |
| every reader and predicate (`WasmStructAccess` off) | 2,751,203 / 927,738 (-312,540) | field reads +20 % (median +27 %) |
| a trusted integer read (`_fx_val`, `WasmCheckedReads`) | 2,911,117 / 937,428 (-152,626) | `int` fields +52 % |
| a root's box (`_int_new`) | 2,981,339 / 944,877 (-82,404) | the same loop +9 % |
| a dereference's null test (`WasmNullTests`) | 3,011,659 / 946,778 (-52,084) | a walk of a ring -2 %; a string's length and character a turn +2.4 % (median +8 %) |
| the operator register's call (`WasmBracketedCalls`) | 3,022,374 / 950,960 (-41,369) | `double` and `long` loops +2 % / -0.5 % (a Java program's sites are fused sites' fallbacks); a generic float loop +7 % (2026-12-07) |

All five on a program over `HashMap`, `ArrayList`, a sort, `TreeMap` and `StringBuilder`: +15 %
(each alone within its noise of 5 %); the size level +92 %. **The default level keeps each
inline**: none is free on its own path, and what the level is for is that path. What it takes
instead is the path made smaller where it stands: a reader of a declared instance
([defstruct.md](defstruct.md), "A call of a predicate or a reader is the primitive"; -109 KB of
this module and 17 % less CPU on field reads), the boxed arm alone of a trusted read as a call
([wasm-int-fusion.md](wasm-int-fusion.md), `WasmBoxedReads`; -81 KB), and a null test the fold
decides behind an earlier one ([wasm-ref-type-fold.md](wasm-ref-type-fold.md), "A call that
answers nothing ends its path"; -30 KB with the dead code behind such calls). The census of this
module's code (2,667,246 B):
inline slot reads 276,536 B over 10,197 sites (27 B), trusted 32-bit reads 145,080 over 4,030
(36), null tests 70,715 over 10,100 (7), boxes 43,272 over 1,803 (24), the register 41,723 over
5,129 (8), 64-bit reads 13,584 over 566 (24). The programs and the census:
`.todo/artefacts/o03-spring-di-the-wasm-as-small-as-it-goes/`.

The three together over the other programs, the tree of `746901511` with and without them (raw /
gzip -9): hello-mvcfn-spring's Worker at the default level 7,636,640 / 1,908,805 -> 7,419,374 /
1,891,273, at `--optimize=size` 3,963,711 / 1,449,054 -> 3,959,069 / 1,448,546; `java/shop`
186,558 / 63,796 -> 181,514 / 63,250, `java/http/Server.java` 264,847 / 84,007 -> 258,833 /
83,436, yavi's `Booking` 631,319 / 191,360 -> 599,676 / 187,999 and `Member` 476,088 / 149,083 ->
459,953 / 147,729, each 53 to 520 B smaller at the size level, hello-java the same; `size-report`'s
18 program rows the same bytes, of its 19 Worker rows 13 smaller (69 to 776 B), 5 the same and
hello-ningle 18 B larger ([wasm-ref-type-fold.md](wasm-ref-type-fold.md), "The analysis").

### The integer paths at the default level (2026-12-25)
What the paths above left of spring-di's default module (2,588,643 B / gzip -9 920,873 at
`912cbb391`) was counted by function (`tools/byfunc.py` of the todo's artefacts): of 1,140
dual-local reads and 1,473 reads that bail, 589 and 616 stood in Java methods, whose types the
front end knows. Each step against the tree without it (raw / gzip -9):

| step | spring-di default | where |
| --- | --- | --- |
| the enhanced `for`'s array, length and counter declared | -100,029 / -21,181 | [java-frontend.md](java-frontend.md), "Numbers" |
| a `length` an i31: no boxed arm, nothing to bail on | -26,511 / -2,722 | [wasm-int-fusion.md](wasm-int-fusion.md), "Declared leaves" |
| a read that bails calls for its boxed arm | -18,721 / -1,479 | [wasm-int-fusion.md](wasm-int-fusion.md), `WasmBoxedReads` |
| an unboxed local against a literal compares its slot | -6,886 / -377 | [eq-numbers.md](eq-numbers.md) |
| a table over an unboxed subject | -3,509 / -1,297 | "A chain over integer keys, a table" |
| a loop counted to a `length` has one body | -2,855 / -645 | [wasm-counted-loops.md](wasm-counted-loops.md) |
| `=` of a `length` and a literal compares the references | -2,432 / -218 | [eq-numbers.md](eq-numbers.md) |

Together 2,427,700 / 892,685 (-6.2 % / -3.1 %); `--optimize=size` 1,181,725 / 641,690 ->
1,181,096 / 641,434; the component 2,598,651 / 925,583 -> 2,437,464 / 896,322 and at size
1,190,713 / 647,796 -> 1,190,088 / 647,461; hello-mvcfn-spring's Worker at the default level
7,167,728 / 1,915,707 -> 7,129,247 / 1,907,437 before the last row's step. 14 modules of the
Java examples 2.3 to 4.8 % smaller, 2 the same bytes. **Not made**: the case number of a
`switch` whose cases run on (`JavaLowering.runOn`'s temporary) declared `(integer 0 n)` -- 11 B
of spring-di. **Left, by the census of the module behind these**: 3,697 trusted reads of two blocks (19 B, all but 116 in
Java methods), 979 reads that bail (22 B, 597 of them in the Java run time's Lisp), 1,681
boxes of a local as it stands (22 B) and 1,755 of a value just computed (24 B). No shorter
encoding of a read's or a box's inline arm is known -- the blocks, the branch on the cast, the
two instructions of an i31 and the call are what they are --; what removes them is fewer
crossings (an `int` handed to and answered by a function unboxed, a field kept unboxed) and the
Lisp run time's counters declared.

**What fewer crossings are worth, bounded on that module** (code 2,021,154 B, the
crossings 234,098 of them: boxes 80,124, trusted reads 69,825, i31 reads 43,825, reads that bail
20,559, `ref.i31` 13,492, `_int_new` calls 6,273): parameters and results unboxed by a minimum cut
over the direct calls, the boxed entries and soundness left out, 43,311 B at most (506 parameters,
99 results), 29,788 with only the parameters read as integers, 6,016 of them for results -- **built
2027-01-01, with the locals and frames between and a second body where calls differ: -29,435 B**
([wasm-unboxed-locals.md](wasm-unboxed-locals.md), "An integer handed on as a number"). Not built: an
interval for each integer, so that a box need not ask its range, 4 to 6 KB; a box a frame answers
and the code behind it reads again, 76 sites, 1,473 B; `i64.extend_i32_s; i64.const; i64.<cmp>` as
the 32-bit comparison, 1.1 KB. **Fewer boxes where a declared variable is handed on**: the box it
came in, and no dual local where a declaration bounds the variable, -12,168 / -2,187
([wasm-unboxed-locals.md](wasm-unboxed-locals.md), "The exact flavour"). On the tree of
`b813df08a` without and with it: spring-di 2,157,684 / 865,006 -> 2,145,499 / 862,447,
hello-mvcfn-spring's Worker 6,674,806 / 1,874,813 -> 6,665,671 / 1,873,025, 16 modules of the Java
examples -18,230 / -2,044 together (shiori -5,531, none larger), `size-report`'s zlib 90,788 /
33,504 -> 90,764 / 33,477 and its other optimized rows, like spring-di's size module, the same bytes.

### The class tests that stand alone (default level, 2026-12-25, none taken)
999 of spring-di's tests of a layout stand alone, 28 B each (`br_on_cast_fail; struct.get; i32.const;
i32.eq; br; end; drop; i32.const 0; end`). As an `if` they are 31 B. **No wasm type of its own for a
class**: `ref.test` of a final subtype is 6 B and runs 500 M tests in 0.98-1.09 s where the inline
test takes 1.34-1.51, but the layout every slot read casts to is then no final type, and under
wasmtime 51 500 M casts to such a one take 8.2-9.4 s against 1.0-1.4 to a final type. `ref.test` in
front of a `ref.cast` (24 B, 4 KB together) takes 2.13-2.28 s.

### A constant once (every level)
`am.ik.wasm.WasmSharedConstants`: a constant whose places pay for an immutable global is a `global.get` of
it at each of them, and one whose places do not is written out there, the global it had gone. A constant is a
number one instruction pushes, or a boxed fixnum, an adjacent `i32.const K; ref.i31`. A `ref.i31` has no
identity (`ref.eq` compares the value it holds), so one box per constant changes nothing a program sees;
`ref.i31` is a legal constant expression (wasm GC; `wasm-tools validate`, wasmtime 51 and node 24 accept
it, 2026-12-17). Twice in `WasmLispCompiler.shakeCore` at every optimizing level: `hoist` over the shaken
module, before the local passes, for the boxes; `settle` over the finished bodies, in front of the last
`WasmIndexOrder`: the passes between take places of a box away and leave arguments written out, and none
behind it reads a number.

- **What pays**: `n * (push - 1 - index) > type + push + 2` for `n` places, `push` the bytes that push the
  constant, `type` those of its type (2 for a box), with an index of two bytes, or with one of the 128
  one-byte indices where the constant saves more by it than the last global that has one. A constant that
  costs the same either way stays as it is: given a global, 2 modules of 2,644 were a byte larger through
  the lengths of their sections. The first global of a module costs its section's 3 bytes as well.
- **The integers at the size levels alone**: an engine has one in the instruction that takes it and loads a
  global's. The floats at every level: an engine loads those either way (2026-12-27, 200 M rounds of a loop
  that multiplies by one: node 24 0.97 ns a round both ways, wasmtime 51 1.00 both ways). The benchmarks
  of `bench-report` as one module at the default level with the integers' globals too, medians of 8 and
  of 10 runs: `string` 3 and 10 % slower, the others within the noise of 5 %. The closed Boot Worker's
  first request 186 ms with and without the numbers, a round of six requests 9.8 and 9.9 (node 24).
- **A float an `i32` is, `i32.const 3; f64.convert_i32_s`** (2026-12-30), where a body needs one: 3 bytes
  against `f64.const`'s 9 (an `f32.const`'s 5), at every level and for `--no-gc` too, which runs `settle`
  last. No initializer may hold one, so a place there weighs its nine bytes (counted as three, a table of
  floats in a global was 57 B larger); a negative zero is none. Nothing to measure in a loop of three
  (300 M rounds: node 24 3.6 ns a round both ways, wasmtime 51 3.1 to 3.5 and 3.1 to 3.2). Raw at
  `--optimize=size`: hello-clack 144,599 -> 144,535, httpbin 70,547 -> 70,500, hello-ningle 490,626 ->
  490,553, spring-di 1,025,678 -> 1,025,610, Java's `pi_approx` 1,419 -> 1,395, its `--no-gc` 1,163 ->
  1,132. Chosen where the literal is emitted instead, two corpus programs grew 1 and 5 B: a constant
  lost places that paid for its global.
- **A box directly before a `call` or `return_call` of a callee with parameters is no place to `hoist`**:
  `WasmI31Arguments` unboxes it for the same two bytes and lets the callee take the `i32` or a copy
  (hoisted too, rest-controller's `Application` was 105 B larger). That pass is the size levels' and
  leaves most: 117 of hello-clack's 163 boxes written out in the finished module stood before a call, 3,116
  of spring-di's 4,187 at the default level. `settle` counts them.
- **The initializers of other globals are places**, and the constants' globals stand in front of those,
  kind by kind, the one with the most places first (gzip over ten modules at size: 240 B less than by use
  alone, 2,709 less than by value).
- **`settle` alone is not enough**: the passes between weigh a body by its bytes, and without `hoist`
  httpbin was 30 B larger, java-http 199, zlib 78, hello-clack 148. A third run behind `WasmI31Arguments`
  made hello-ningle 12 B larger and spring-di at size 117; behind the default level's `outlineAside` in
  place of in front of it, zlib was 12 B larger, java-http 6 and spring-di 112 smaller.
- **Its globals come behind the passes that fill an instance's room** (`WasmInstanceRoom`): 16 B each, of
  which `REST_BYTES` leaves some 330 over. The Boot Worker has 13,039, 91 more than before.
- **A module with no global left gets its section behind the tags'** (`WasmSections.put`, the binary
  format's order: 13 stands between 5 and 6): in front of them no engine reads the module.
- **An `i32.const` can end in a box's bytes** (474501 is `41 85 FB 1C`): what a constant is comes from its
  instructions, not from its last bytes.

Measured 2026-12-27 (raw / gzip -9 -n; `SOURCE_DATE_EPOCH` set), none larger raw:

| | `hoist` alone | the boxes settled | the numbers too |
|---|---|---|---|
| httpbin Worker | 74,022 / 38,274 | 73,962 / 38,192 | 73,539 / 38,318 |
| `java/http/Server.java` Worker, size | 102,392 / 56,107 | 102,256 / 56,032 | 101,765 / 56,059 |
| the same, default | 171,659 / 68,870 | 171,183 / 68,380 | 170,954 / 68,370 |
| hello-clack Worker | 343,645 / 174,637 | 343,470 / 174,452 | 340,837 / 175,414 |
| hello-ningle Worker | 714,223 / 348,007 | 713,875 / 347,846 | 711,173 / 347,960 |
| hello-servlet Worker | 139,123 / 76,666 | 138,912 / 76,543 | 138,281 / 76,642 |
| yavi's `Booking.java`, size | 219,088 / 129,938 | 218,720 / 129,741 | 217,499 / 129,787 |
| `wasm/zlib`, size | 51,146 / 26,996 | 51,085 / 26,950 | 51,020 / 26,985 |
| the same, default | 88,179 / 34,117 | 88,073 / 34,095 | 88,073 / 34,094 |
| `llm.lisp`, default | 450,672 / 148,342 | 449,394 / 148,146 | 447,564 / 148,027 |
| spring-di, size | 1,040,077 / 626,713 | 1,039,033 / 626,145 | 1,037,408 / 626,496 |
| the same, default | 2,100,648 / 870,090 | 2,094,890 / 868,753 | 2,093,018 / 868,740 |
| spring-boot-webmvc Worker | 2,787,558 / 1,790,362 | 2,785,584 / 1,788,646 | 2,783,499 / 1,788,828 |
| the ci-spec corpus, size, its wasmtime output the same | | 2,392,517 / 1,104,486 | 2,387,486 / 1,105,983 |

Over 2,644 finished modules of other builds, none larger and each settled by one run: the boxes make 2,440
smaller, 772,256 B in all, with the numbers 2,545 are, 5,318,561 B. What a box's global with too few reads left costs is the small part (7 B on
httpbin, 144 on the Boot Worker); the arguments written out are the rest. Of the numbers the floats are
two thirds on the clack and ningle Workers (0.0, 1.0, 2.0 and 0.5) and take gzip down with them; the
integers cost gzip up to 0.7 %. The integers at the default level: spring-di 6,444 B less, java-http 591,
`llm.lisp` 2,677. Pins: `WasmSharedConstantsTest`, `WasmTreeShakerCorpusTest` (must not grow, validates,
round-trips; no constant of the finished module left where another place takes fewer bytes).

### An object an initializer makes (every level)
`am.ik.wasm.WasmConstantGlobals.initialize`, first in `shakeCore`: the global of a quoted datum or
of a function value (`QuoteGlobals`), which its first site fills -- `global.get G; ref.is_null; if;
E; global.set G; end; global.get G` --, is immutable and initialized with `E` where `E` is a
constant expression, and a site is the one `global.get`. The box of `#'f` in a module without
`_funcref` always is (15 to 19 B a site before, 2 or 3 after), and a list of numbers, characters,
`nil`; not one of strings or symbols, whose globals `_lit_init` assigns. The object is one an
instance as before.

- **Every use of `G` in the module has to be such a site's, and every `E` the same bytes**; an
  exported `G` stays. `array.new` / `array.new_default` in `E` keep it with its first reader: an
  instance would pay for its length.
- **In front of the fold**, which reads the object's type off such a global and no null
  ([wasm-ref-type-fold.md](wasm-ref-type-fold.md)): the 26 ci-spec programs of 173 with a box
  written out, 1,945,388 B, lose 11,863 there, 8,278 behind the fold and 7,805 behind the shake.
  `json-codec-edges` 2,270 against 47: no function value of it can be nil.
- **What an `E` costs an initializer and not a body**: whatever the runs make a call, at the default
  level too (`E` is cold code, `outlineAside`'s: without that pass eight numbers are 24 B less there). 200
  lists of one-digit numbers, a list in an initializer against one in a body: at the default level 4.4 B
  less for five numbers, 1.5 for six, 1.3 more for seven and 8.0 for ten; at `--optimize=size` 2.6 less for
  four, the same for five, 2.6 more for six. So `fits`: the integers may take 10 B beyond two each, and
  beside the runs `E` is 17 B at most. Longer ones are not worth it (2026-12-27): 24 B at size made 27 of
  95 ci-spec programs smaller and 4 larger, 257 B of 3,459,411 in all, and 12 at the default level 2 of 71
  smaller and 1 larger, 12 B more.
- **A late constant keeps its extra byte in an initializer until `WasmLateConstants.shorten`**, and
  the shake takes the numbers of a LIVE global's initializer alone for addresses.
- `_funcref` stays where the program boxes by name: five bytes a site against 13 a function in the
  global section (hello-clack 72 sites of 52 functions, hello-ningle 342 of 301).

Measured 2026-12-25 (raw / gzip -9), none larger: `size-report`'s hello-clack 490,745 / 220,630 ->
490,727 / 220,617, hello-ningle 1,013,333 / 425,371 -> 1,013,175 / 425,220, httpbin 112,991 / 53,091
-> 112,860 / 53,047, `java/http/Server.java`'s Worker 148,976 / 74,360 -> 148,856 / 74,298 (the
default level 289,165 / 94,341 -> 288,042 / 94,254), hello-servlet-one-source 192,616 / 95,532 ->
192,491 / 95,479, `wasm/zlib` at size 56,606 / 27,166 -> 56,507 / 27,103; `llm.lisp` 590,483 /
156,797 -> 590,176 / 156,677; spring-di at size 1,183,621 / 642,568 -> 1,183,513 / 642,519. ci-spec:
87 programs 3,521,689 -> 3,518,512 B, 24 smaller and the others the same bytes; 44 at
`--optimize=size` 1,290,977 -> 1,290,426, 10 smaller. Where names are held and a wrapper's `#'eql`
stands at a hundred sites, 2,014 of 444,326 B. Pins: `WasmConstantGlobalsTest`,
`WasmTreeShakerTest#aLiteralDesignatorSiteBuysNoLadderCase`.

### The boxed constants' and copies' 2026-12-17 sizes (raw / gzip -9)
The CLI builds at closed (the two rest-controller mains and spring-proxies with the start-up
image; spring-di Preview 1 and component, default and size; the Java examples at default and
size; the ci-spec corpus), both passes in: rest-controller `Application` 2,952,891 /
1,054,754 -> 2,941,070 / 1,054,218, `WebMvcApplication` 2,409,418 / 845,711 -> 2,397,488 /
843,329, hello-mvcfn-spring 2,458,084 / 887,263 -> 2,448,269 / 887,626, spring-proxies
4,641,228 / 1,133,437 -> 4,629,298 / 1,131,340, spring-di default 3,663,975 / 1,070,304 ->
3,635,393 / 1,070,942 and at size 1,810,041 / 840,305 -> 1,799,875 / 838,842, its component
3,676,216 / 1,077,857 -> 3,647,619 / 1,075,970 and at size 1,820,886 / 845,432 -> 1,810,590 /
844,711; the 31 Java examples at default and size none larger raw (3 unchanged; gzip from
-480 to +574 B at default, -1,391 to +353 B at size); the ci-spec corpus default wasi
12,973,424 / 2,104,183 -> 12,838,526 / 2,100,246, size wasi 5,659,944 / 1,597,689 ->
5,646,658 / 1,596,266, default nowasi 14,361,026 / 2,009,780 -> 14,233,928 / 2,006,572,
size nowasi 7,378,064 / 1,536,547 -> 7,366,161 / 1,533,753, its wasmtime output the same.
mvcfn-spring 2,537,889 / 914,362 -> 2,527,617 / 914,059. The `size-report` rows (39): none larger
raw (16 unchanged), gzip -347 to +263 B. The boxed-constant pass leaves 181 `ref.i31; call`
sites on `Application` of the 697 before it (167 of 618 on hello-mvcfn-spring).

### A copy the forward propagation takes (every level)
`am.ik.wasm.WasmLocalCopies.eliminate`, in `shakeCore` right after the boxed constants, at every
level, and behind the last single-call-site move: a `local.get A; local.set B` adjacent at any block
depth, nothing writing A anywhere in the function, nothing else writing B (a `tee` is a write), and
the copy dominates every read of B over the function's flow graph (Cooper-Harvey-Kennedy immediate
dominators; an `if` to its arms, a branch to its label's target -- a loop's opener, else after its
end --, terminators nowhere, a `try_table` body's calls and throws to its catch labels resolved
without the try_table's own label): each read of B takes A and the two instructions go. A read
before the copy, in another arm, before a loop's copy or reached by an exception thrown before it, a
second write or a write of A leaves it.

A copy by `local.tee B` goes on the same terms, its `local.get A` staying: the argument a moved body
reads first, a tee by the time this pass sees it (the sink behind the move makes it one), and a
parameter's slot is none the coalescing gives a local. Without it a defun that only hands its
parameters on costs 2-4 B more than its callee wherever the callee fits the move's budget
(`WasmLispCompilerTest#aFunctionThatOnlyHandsItsParametersOnIsNoneAtTheOptimizingLevels`). Measured
2026-12-24, raw / `gzip -9`, none of 71 small programs and 12 modules larger: hello-ningle's Worker
1,202,045 / 478,286 -> 1,199,499 / 477,654, hello-clack's 610,583 / 257,677 -> 609,522 / 256,744,
httpbin's 123,363 / 54,961 -> 123,222 / 54,882; hello-clack at the default level 1,303,969 / 336,331
-> 1,302,771 / 336,074.

Measured 2026-12-18 (before fc6df91bd, raw / gzip -9): rest-controller Worker 2,930,516 /
1,055,543 -> 2,927,042 / 1,052,799 (-3,474 / -2,744), hello-mvcfn-spring Worker 2,419,231 /
876,838 -> 2,415,996 / 875,364 (-3,235 / -1,474), spring-proxies Worker 3,845,071 / 1,362,697
-> 3,840,010 / 1,359,908 (-5,061 / -2,789), spring-boot-webmvc Worker the same bytes
(7,080,371 / 2,442,430); the 31 Java examples at default and size all the same or smaller
(spring-di default -4,299 / -2,949, size -3,305 / -1,570); size-report's 39 rows 23 smaller,
16 same, 0 grew. At depth 0 only (2026-12-17): 121 of 4,328 copies on `Application` (484 B),
sizes rest-controller `Application` 2,943,216 / 1,054,316 -> 2,941,070 / 1,054,218,
hello-mvcfn-spring 2,450,182 / 887,565 -> 2,448,269 / 887,626. Pin: `WasmLocalCopiesTest`,
`WasmTreeShakerCorpusTest`.

### The indices by use
`am.ik.wasm.WasmIndexOrder.reorder`, the last step of `shakeCore` (at the size levels also behind
`WasmDataPack`, for the passes that weigh an index, and behind each that adds functions): an index
is a LEB128 wherever it is named -- one byte below 128, two below 16,384 -- so the defined functions
and globals the code names most take the short ones; imports keep theirs, a global follows any its
initializer reads. A recursion group nothing names, or only such groups, goes: the passes behind the
shake take the last use of a block type (`WasmTreeShakerTest#shakesEhModeModules` shakes a finished
module again; 697 B over 100 modules, 2026-12-24). So does a global nothing names (2026-12-26): the raw-local
sentinel, 12 B, where the folds behind the shake take its last read. **The ones that take indices of one length keep
the order they had**: sorted whole by use, spring-di's default module was the same 4,615,432 B but
gzip 1,632,468 (+50 KB: bodies moved away from the ones they resemble); by length, 1,578,292 (-4
KB). `WasmSections.scanFinishedBody` reads the `array.new_data`, `memory.init` and `data.drop` the
literal table and the packed memory leave, their data indices kept; the shake still refuses them.
`-Drontolisp.wasm.debug-func-sizes` composes the order with the shake's renumbering.

**Types too**, a recursion group at a time (its members keep their order: a group's identity
is positional), each group after every group it names; uses counted apart as unsigned (a
function's type, `struct.new`, `call_ref`, a tag) and signed (a heap type in a local, a
field, `ref.null`/`ref.cast`, a block type), whose one-byte limit is 64, not 128. Order: a
topological sort by uses per member, a group raised to the priority of its most used namer;
then the groups of one tier (64 / 128 / 8,192 / 16,384) in the order they had; whichever of
the two, or the identity, codes the uses in fewer bytes. Measured 2026-12-21 against
951ad9fed (raw / gzip -9 -n; CLI, `SOURCE_DATE_EPOCH` set): Boot closed component 5,534,543
/ 2,527,137 -> 5,533,010 / 2,526,579, Boot Worker 5,015,126 / 2,458,367 -> 5,013,536 /
2,457,626, rest-controller closed 2,475,350 / 1,163,662 -> 2,474,309 / 1,163,700, its Worker
2,139,004 / 1,058,978 -> 2,138,158 / 1,058,761, mvcfn-spring Worker 1,847,555 / 918,240 ->
1,846,757 / 917,835, hello-mvcfn-spring Worker 926,399 / 503,128 -> 926,083 / 503,105,
hello-servlet Worker 220,175 / 94,768 -> 220,172 / 94,765. Java examples at size: 39
smaller, 7 the same, 0 larger (raw -6,300, gzip -1,382); at the default level 35 smaller, 11
the same, 0 larger (raw -99,656, gzip -4,040; spring-di -20,100, shiori -13,768: the default
level's modules hold more types past 127). `size-report` rows and the corpus: 18 smaller, 14
the same, 0 larger (raw -11,868, gzip -1,124; the corpus at size 5,548,595 -> 5,544,170,
`httpbin-ningle` -1,508). wasmtime output of every P1 example (both levels) and the corpus
the same. Pin: `WasmIndexOrderTest`.

Measured 2026-12-07 (raw / gzip -9), behind the call above at the size level: spring-di
Preview 1 4,706,858 -> 4,615,432 (1,582,254 -> 1,578,292), `--optimize=size` 3,483,224 ->
3,400,217 (1,269,182 -> 1,265,646), the component 4,713,724 -> 4,622,408 (1,581,925 ->
1,578,654), at size 3,489,182 -> 3,406,503 (1,268,927 -> 1,266,530); the Worker 14,232,144 ->
13,824,605 (30,469 functions: the 2/3-byte boundary; 2,927,654 -> 2,922,813); the ci-spec corpus
-300 KB at the default level, -280 KB at size, output the same; size-report every row equal or
smaller raw, gzip up to +872 B on the small modules (zlib, httpbin) and down to -8 KB on the
ningle Workers. Pins: `WasmIndexOrderTest`, `WasmTreeShakerCorpusTest` (never grows the module,
validates and round-trips).

### A run of instructions, once (`--optimize=size`; of the cold code and of the misses, every level)
`am.ik.wasm.WasmOutliner`: a run of instructions that stands in two or more places is one
function those places call. `outline` is the size level's, behind `WasmIndexOrder`, which it runs
again between its rounds, four at most; `outlineAside`, the speed levels' last step, takes the
runs of the cold code and of the misses, and every run of the functions written for their bytes. A run's parameters are the values it takes off the stack, then the
locals whose value it reads; it leaves one value at most, what a `try_table` of it catches lands
inside it, and it branches to no label outside itself and holds no `return` or tail call but where
it leaves its function (below); 8 parameters and 48 instructions at most, 4 body bytes a place at
least. A run is taken where its places pay for the calls, the body, a type and
the indices (`Selection.saving`, by use tier as `WasmIndexOrder` gives them), the most saving
first; a module with a table comes back as it is.

- **A run leaves its function where nothing of it runs behind** (`Fn.leaves`): it ends in a tail
  call, or leaves on the stack what the function returns with only `end`s, an `else`, a `br` or a
  `return` from there to the function's end (`Fn.exits`). Its place is a `return_call`, a `br` or
  `return` right behind it gone, and it may leave from inside its blocks by a return, a tail call or
  a branch to such an end that carries what the function returns (`Fn.leaving`), each the made
  function's own. No frame is added: any call in it may come
  back. **Never under a `try_table` of the function** (`Fn.guarded`): what is thrown behind a tail
  call passes the catch by. A last call that answers all a run leaves is the made function's tail
  call wherever the run stands, so a last `call X` and a last `return_call X` are one run; a host's
  function is called as it was, as in `WasmFrameEnds`.
- **A local a run writes** (`Names`): written first whichever way the run goes, it is the
  function's own (8 at most); written first on some way only, a parameter too. The one read
  behind the run is what the function answers (`call F; local.set x`), in place of a value on
  the stack. No run writes one a catch around it reads (`WasmLocalFlow.live`: a throw out of the
  function would leave what the local held before), nor any in a body past
  `WasmLocalFlow.MAX_BITS`.
- **Cold code** (`WasmColdCode`, the literals' too: [wasm-gc-strings.md](wasm-gc-strings.md), "A
  literal read in one place that runs once"): its runs are held to neither of the next two
  rules, the frame being paid once or with a throw. **What only a
  loop or a recursion separates from the exit is not cold**: a rule that called everything every
  path from which ends in a throw or in `System.exit` cold took a server's loop and all behind a
  `main` that ends in an exit.
- **Misses** (`WasmColdCode.misses`), the speed levels' alone: what only a failed
  `br_on_cast_fail` comes to, by itself or together with a `br_if` out of the same frame -- the
  general access behind an inline array read, the generic arithmetic behind a fused integer tree,
  the `_int_new` in front of either. 24 bytes a place at least, and the component rule holds. **A
  run that asks for a type (`ref.test`) is a dispatch, its arms as expected as the first, and
  stays**: the untyped `aref`'s over strings and packed vectors taken too saves 24,566 B more of
  spring-di and costs a loop over such vectors 12 to 17 % of its CPU time.

- **The types are the validator's, not the pushed value's**: what a `br_if` leaves has its
  label's types, what a cast branch leaves below its reference too. A parameter typed more
  precisely is an invalid module (`aValueAConditionalBranchLeavesHasTheTypeItsLabelGivesIt`).
- **No run calls a function of its own function's component** of the direct call graph
  (strongly connected), but where it leaves its function and by the made function's tail call: a
  frame more a level cuts the deepest recursion -- eight virtual
  methods calling round under wasmtime, 10,906 levels, were 5,452 with self-calls alone
  refused. Every call the readers know names its callee; a host function calling back into
  the module is not followed. **Nor is a call of cold code**: what reports a failure may call
  anything (a handler, a `print-object` method), so every function that may fail stood in one
  component with what those come to. A recursion that comes by such a call, a throw a turn, pays
  the frame: levels under wasmtime 51 at `--optimize=size` before and after, a handler that
  signals again in the signal's frame 1,336 -> 1,190, a call in a Java `catch` 2,520 -> 2,180
  (where the clause alone calls the function, its windows were cold before: 2,180). Any other goes
  as deep as before or deeper, the frame of a run that leaves its function replacing a larger one:
  through no condition 5,450 -> 7,270, a call in a `handler-case` clause 3,270.
- **Whole** (`WasmLispCompiler.keptWhole`): the kernel's functions, the ones a pass made, and a
  start-up image's (`LispNames.STARTUP_IMAGE_PREFIX`, 125 functions, 24 KB in
  rest-controller, 11.6 KB of the saving). Every instance runs the image's decoder before its
  first request: outlined too, that request under node 24 was 4 to 12 ms over the baseline's
  ~250 in each of four series; kept whole, -1 to +8.5 ms, the main thread's CPU -7 to +4 ms
  and the process's -15 to -35 ms (medians of 25 to 60 fresh processes a series).
- **The price is a call wherever a run stood** (a few ns in Liftoff): a warm request of
  rest-controller 1.21-1.23 -> 1.42-1.44 ms (+17 %, +15 % after 4,000 requests); wasmtime 51
  at size, best of five: ironclad-demo 5.22 -> 5.50 s, mlp 4.72 -> 5.83 s, nn-vec 0.68 ->
  0.82 s. The made calls gathered under the generic arithmetic: half of the first request's 2.9 M
  were `%POSITION-RUNTIME`'s under `String.indexOf(char)`, a quarter of a warm request's 47 K
  `%JAVA-STRING-HASH`'s (neither since 2026-12-15: [java-frontend.md](java-frontend.md), "The
  string model"). The pass itself takes 4 to 9 s on a 4 MB module.
- **Its CPU** (2026-12-30): most windows stand once, and looking at each was most of it. `Stretches`
  counts the stretches of 2, 4 and 8 instructions up to two in two bit tables, a run's instructions
  being the same in all its places but for the locals and the labels out of it, and no window reaches
  over a stretch that stands once. What is left is collected in one walk per range (rest-controller's
  Worker: 551 K runs at most, 1.05 M places, some 50 MB), a run's bytes and type are read once and its
  places compared with the first only where it is taken; what the runs save is weighed on threads. The
  ci-spec corpus at the default level, warm on a JVM, CPU / wall: 36.2 / 15.9 -> 25 / 5.9 s.
- **Rejected, each measured on rest-controller** (saving 651,253 B with the decoder outlined):
  no run calling a whole function 381,432; none calling a `WasmBracketedCalls` function 558,680
  (the first request's made calls 6.0 M -> 3.3 M); none calling a function an earlier round
  made 575,110, the two together 497,787. The window, the parameters, the rounds and the least saving of
  a run move the result by under 300 B.
- **The least body bytes a place are 4**, a call and an index being 3 (2026-12-30). On rest-controller 4 saved
  687,883 (decoder whole) for 4.65 M made calls in the first request and 95 K a warm one, 6 saved 639,596
  for 2.88 M and 47 K, 8 saved 565,147 for 2.05 M and 35 K. With what the passes in front leave now,
  6 -> 4 is spring-di 987,815 -> 977,901 B, hello-clack's Worker 139,560 -> 139,002, for a Macro
  bench of 3.75 -> 3.79 s of CPU. 3 make six modules of eight larger (+527 B in all), ten rounds in
  place of four spring-di 185 B smaller and others up to 56 larger.
- **A boxed constant alone is no run** (`isBox`): a place reads one from a global in the bytes of a call, and
  an argument may lose its box. Made runs, they left five ci-spec cases of 278 up to 21 B larger.
- **Counted on spring-di at the size level and not built (2026-12-30), at most**: a run that differs by a
  constant in its middle, the constant a parameter, 1,711 B in 79 functions; whole bodies that differ
  by constants alone 127 B, by constants and callees 1,075; a function answering a boolean as `i32`
  1,094 B (168 of 499 such functions pay).
- **The size levels' levers of 2026-12-30 together** -- the literals in one array
  ([wasm-gc-strings.md](wasm-gc-strings.md)), the runs of four bytes, the bare structures
  ([instance-syntax.md](instance-syntax.md)), a failed dispatch unnamed, the texts of lines and the zones'
  cities ([java-frontend.md](java-frontend.md)) --, raw / gzip -9: spring-di 1,016,337 / 613,962 -> 933,594 /
  564,588, the Workers hello-mvcfn-spring 450,911 / 308,789 -> 430,813 / 297,690, rest-controller 1,241,134 /
  775,187 -> 1,170,399 / 729,884, hello-servlet 129,925 / 71,519 -> 121,739 / 67,183, hello-clack 144,116 /
  80,065 -> 138,637 / 78,617, hello-ningle 490,063 / 246,407 -> 464,427 / 238,847, httpbin 70,342 / 36,037 ->
  68,964 / 35,722, spring-boot-webmvc 2,752,121 / 1,769,577 -> 2,616,906 / 1,671,191 (its start-up run where
  it is compiled; the 2,986,363 / 1,797,428 of the tree before was of one that refused to).
- **Those of 2026-12-31** -- a structure and its class by a number ([instance-syntax.md](instance-syntax.md),
  [java-frontend.md](java-frontend.md), "That object is found") and the literals that tell their own lengths
  ([wasm-gc-strings.md](wasm-gc-strings.md)) --, raw / gzip -9, over one tree: spring-di 933,551 / 564,616 -> 913,466
  / 546,382, the Workers hello-servlet 121,739 / 67,122 -> 120,782 / 66,285, hello-mvcfn (lite) 149,928 / 83,098 ->
  147,937 / 81,069, hello-clack 138,637 / 78,278 -> 138,026 / 77,794, hello-ningle 464,427 / 238,767 -> 462,771 /
  237,393, httpbin 68,964 / 35,376 -> 68,946 / 35,329; hello-mvcfn-spring 430,813 / 297,690 -> 423,319 / 290,343; the
  numbers alone rest-controller 1,170,399 / 729,884 -> 1,160,763 / 722,757, spring-boot-webmvc 2,616,906 / 1,671,191
  -> 2,555,313 / 1,622,007. None of the 50 programs measured is larger. At the default level the code of the benches
  differs in its constants, and by two instructions less where a layout's kind is asked.

Measured 2026-12-11 (raw / gzip -9), `--optimize=closed` Workers: rest-controller 4,222,981 /
1,387,351 -> 3,583,359 / 1,306,099 (15,299 -> 17,239 functions, the code section 2,542,572 ->
1,899,964 B), under `@EnableWebMvc` 5,092,059 / 1,610,027 -> 4,313,863 / 1,512,288;
hello-mvcfn-spring 3,874,027 / 1,272,421 -> 3,293,933 / 1,195,452; the lite one 419,178 /
145,911 -> 336,138 / 135,248. spring-di `--optimize=size` 2,402,203 / 1,022,262 -> 1,921,658
/ 956,231, its default module the same bytes. The 31 Java examples at size and at closed none
larger raw (13,055,016 -> 10,384,700 B together at closed; gzip +17 B and +3 B on two
modules of 14 KB and 3 KB), each byte for byte the same at the default level; size-report's 39 rows none larger raw (hello-clack
1,785,044 -> 1,376,180, hello-ningle 4,271,080 -> 3,309,090); the ci-spec corpus at size
11,407,080 -> 5,968,786 (2,822,546 -> 2,140,277), its output the same.

Measured 2026-12-25 at `a209d90e7`, the runs that write a local and the cold code's (raw / gzip
-9; none larger raw):

| module | before | with them |
| --- | --- | --- |
| spring-di, default | 2,326,213 / 880,650 | 2,253,367 / 880,610 |
| spring-di, `--optimize=size` | 1,130,351 / 637,884 | 1,098,706 / 634,734 |
| hello-ningle | 847,220 / 380,056 | 781,570 / 371,762 |
| hello-clack | 400,050 / 189,958 | 382,591 / 187,829 |
| hello-mvcfn (lite) | 213,995 / 113,249 | 209,404 / 112,569 |
| hello-session | 208,525 / 107,896 | 203,896 / 107,107 |
| hello-servlet | 183,452 / 94,392 | 179,364 / 93,752 |
| `java/http/Server.java` | 141,271 / 73,413 | 138,447 / 73,045 |
| httpbin | 101,294 / 50,903 | 99,693 / 51,169 |
| zlib, default | 95,436 / 33,328 | 93,284 / 33,675 |
| zlib, size | 53,092 / 26,641 | 52,125 / 26,699 |

(The Workers at `--optimize=size`.) `size-report`'s other Worker rows over clack, tiny-routes and
ningle 4.4 to 7.8 % smaller, gzip too (httpbin-ningle 855,909 / 384,437 -> 789,551 / 375,539);
httpbin-component 100,403 / 50,492 -> 98,794 / 50,812. `pi_approx` at size -10 B; `hello_world`,
`dom_reactor`, hello-java and every `off` and `--no-gc` row the same bytes. A compile of spring-di
at the default level takes 437 -> 444 s of CPU. At the default level 324,588 B of spring-di's code are cold, and what a part is worth
there: no local written -56,605 B in place of -71,913; none handed back -71,871, two (a function
of two results) -72,369; without the functions known to run once -61,035; one round -58,640, two
-70,546, three -71,832; the locals coalesced and ordered again behind it -26 more. At size,
hello-mvcfn: the cold rules alone -251, with the locals written -2,880, one handed back -4,111,
the cold code of the functions kept whole -4,537. CPU with the cold runs at the default level,
medians of 7 to 9 rounds of the artefacts' `bench/` (host load 57 to 90): `Macro` 1.000,
`FieldBench` 0.975, `TestBench` 1.000, `EachBench` 1.000, `NullBench` 0.993, `SwitchBench` 0.988,
`ArithBench` 1.005; a run of spring-di, precompiled, 0.13 s with and without. At size `Macro`
1.071, its least run 0.985 (5 rounds).

The misses' runs besides, measured 2026-12-25 at `24df523ab`, default level (the size level's
modules are the same bytes):

| module | before | with them |
| --- | --- | --- |
| spring-di | 2,253,670 / 880,740 | 2,201,458 / 876,936 |
| yavi's `Booking` | 517,448 / 184,228 | 501,997 / 183,672 |
| yavi's `Member` | 404,530 / 143,992 | 393,310 / 143,439 |
| `java/reflection` | 430,600 / 145,164 | 419,797 / 144,761 |
| `java/mustache` | 228,256 / 88,790 | 222,520 / 88,210 |
| `java/shop` | 159,268 / 62,171 | 157,655 / 62,058 |
| zlib | 93,570 / 33,738 | 92,739 / 33,817 |

`hello_world`, `pi_approx` and `dom_reactor` the same bytes. hello-mvcfn-spring's Worker at the
default level is 6,844,970 / 1,893,954 with both (7,129,247 / 1,907,437 behind the integer paths,
other items' changes between). CPU: `Macro` 0.988, the artefacts'
`bench/untyped.lisp` (a miss at every access or operation) 1.007 over arrays and 0.975 over
floats, spring-di's run 0.12 s. Tried over spring-di's module in front of the step (2,326,213 B;
the cold code alone 2,254,300 / 880,430, as taken 2,202,175 / 876,635):

| rule | raw / gzip -9 |
| --- | --- |
| the dispatches too, 6 / 12 / 24 / 32 bytes a place at least | 2,160,197 / 2,170,689 / 2,177,609 / 2,204,817 (872,699 at 6, 873,837 at 24) |
| a `br_if` by itself a test too, 6 bytes | 2,138,712 / 870,918 |
| any run whose own calls are 4 / 3 / 2 / 1 at least, on the expected way too | 2,250,878 / 2,214,975 / 2,189,463 / 2,064,117 (866,207 at 1) |

The last puts a call on the way the level is for, and was not timed.

The calls of cold code not followed, measured 2026-12-27 over `b29501474` (raw / gzip -9):

| module | before | with it |
| --- | --- | --- |
| spring-boot-webmvc's Worker, closed | 2,813,581 / 1,787,319 | 2,809,696 / 1,787,592 |
| hello-mvcfn `-Pspring`'s, closed | 1,305,557 / 777,450 | 1,299,872 / 777,386 |
| spring-di, size | 1,052,124 / 625,376 | 1,047,558 / 625,746 |
| hello-ningle | 725,849 / 348,283 | 724,073 / 348,336 |
| hello-clack | 346,544 / 174,765 | 346,318 / 174,798 |
| hello-mvcfn (lite) | 170,582 / 95,755 | 170,520 / 95,751 |
| the ci-spec corpus, size | 2,458,244 / 1,105,452 | 2,455,325 / 1,104,928 |

Of 57 modules at `size` and `closed` 36 are smaller, 17 the same bytes (httpbin, hello-java, zlib) and
4 larger, by 1 to 14 B (`java/shop`, `reflection`, `logging`, `jdbc`: a run taken first leaves one
it overlaps too few places). The default level's are the same bytes but for 10 B of spring-di. The
corpus prints the same lines, Boot's Worker answers as before. Less of it, bytes of spring-di and of
Boot's Worker larger: only the calls of a function that never returns (`WasmDeadEnds.never`; `(error ..)`
is written out as a call of the signal, which returns, and a throw) 1,658 and 1,600; only what is on
the way to a throw 948 and 461; what a catch comes to followed 970 and 549. With self-calls alone refused
the two are 3,721 and 10,375 B smaller again: what the rule costs.

The runs that leave their function, measured 2026-12-27 over `4f0828e12` (raw / gzip -9):

| module | before | with them |
| --- | --- | --- |
| spring-boot-webmvc's Worker, closed | 2,809,696 / 1,787,592 | 2,788,032 / 1,790,803 |
| hello-mvcfn `-Pspring`'s, closed | 1,299,916 / 777,390 | 1,292,119 / 779,031 |
| spring-di, size | 1,047,623 / 625,803 | 1,040,513 / 626,991 |
| spring-di, default | 2,105,163 / 870,300 | 2,102,911 / 870,432 |
| `java/shiori`, closed | 642,863 / 374,146 | 636,022 / 375,216 |
| hello-ningle | 724,467 / 348,596 | 715,342 / 348,200 |
| hello-clack | 346,477 / 174,900 | 344,007 / 174,819 |
| hello-mvcfn (lite) | 170,520 / 95,751 | 170,238 / 95,879 |
| the ci-spec corpus, size | 2,455,811 / 1,106,761 | 2,397,455 / 1,108,588 |
| the ci-spec corpus, default | 5,618,082 / 1,614,358 | 5,608,281 / 1,612,799 |

No module is larger raw: of 30 Java examples 25 are smaller at `size` (5,144,713 -> 5,120,772 B
together, gzip +240) and at `closed` and 5 the same size, 13 of 13 smaller at the default level. The
corpus prints the same lines at both levels, Boot's Worker answers as before: its first request
under node 24 in 191 -> 195 ms (CPU 184 both, medians of 45 fresh processes), six warm ones in 7.68 ->
7.86 (CPU 8.00 both, 9). CPU over the modules before, wasmtime 51, medians of 3 to 31 rounds: at size
`Macro` 0.99, `FieldBench` 1.00, `TestBench` 0.99, mlp 0.97, nn-vec 0.99, a cl-ppcre scan 0.99; at the
default level `untyped.lisp` 0.99, `Macro` 1.00, `TestBench` 0.99. The last steps of spring-di's
compile at size take 5.2 -> 5.4 s. What a part is worth, bytes of spring-di at size / hello-clack /
Boot's Worker (- not measured):

| part | bytes |
| --- | --- |
| a run that ends in a tail call or in front of the last `end` or a `return`; a last call the made function's tail call | 3,714 / 550 / 9,683 |
| the ends through an `else`, an `end` or a `br` | 44 / 517 / - (the corpus 4,879) |
| returns and tail calls inside | 2,535 / 332 / - |
| a `try_table` that catches into the run | 131 / 290 / - (the corpus 9,646) |
| branches to where the function returns, one whatever label they have (`leavingHash`) | 110 / 25 / 597 |
| 4 body bytes a place for 6 | 469 / 756 / 2,474 |

Not taken: a run that ends in a `throw`, its place a tail call (1 B of spring-di), or in an
`unreachable` (hello-clack 706 B larger: the greedy choice); windows of 127 instructions (hello-clack
780 B smaller, the corpus 1,114 larger and the pass 36 -> 52 s on it); the `br` or `return` a place
takes along counted in its saving (spring-di 0, hello-mvcfn 34 B larger).

Pins: `WasmOutlinerTest`, `WasmTreeShakerCorpusTest` (smaller, validates, round-trips),
`WasmLispCompilerTest.theRuntimesFunctionsAndTheOnesAPassMadeKeepTheirBodiesAtTheSizeLevel`.

### Functions the same but for constants, one body (`--optimize=size`)
`am.ik.wasm.WasmConstantParams.merge`, at the size level, in front of the shake
(`WasmLispCompiler.shakeCore`): two or more defined functions of one type whose code entries
differ only in `i32.const`/`i64.const` immediates are one appended function taking the
constants that differ as parameters behind their own. Each member is then a stub
(`local.get`s, its constants, `return_call`) or gone, every call of it pushing its constants
-- the fewer bytes; gone only where nothing but a call names it. Rounds repeat (4 at most):
the pushed calls can leave two callers the same but for constants.

- **Identical members are one**: the duplicate-body fold behind the pass leaves one of them,
  so each set is costed, stubbed or dropped as one. Costed member by member, the 3,184 slot
  readers of 64 slot indices on rest-controller paid for their 5,577 calls pushing the index
  -- code -24 KB raw but +2.3 KB gzip, the module +1.4 KB gzip (+4.3 KB under
  `@EnableWebMvc`); costed by set they are 64 stubs and the module shrinks either way.
- **A callee of a dispatcher whose callees a table holds is a stub or as it was** (`dispatchers`):
  gone, its slot would be a function appended to push its constants, a stub again.
- **A forwarder is never a member** (a body that passes its parameters and constants on to
  one call, `return` allowed): rounds 2-4 merged round 1's stubs into chains of hops, paid
  only by the call index estimate (`CALLEE_BYTES`). Such a function's calls are the
  callee's with the constants pushed: an inliner's.
- **Not members**: what the data claims name (`pinnedSet`, the reason `WasmInliner` is pinned:
  a reader merged away leaves its claim naming a dead function), the literal builders
  (`FUNC_STR_BUILD`, `FUNC_STR_LIT`) and the start function, which `WasmLiteralTable` reads by
  index. A float constant stays part of what must be the same.
- A constant moves into the stubs and calls of a function only reachable bodies call, so the
  constants the shake observes in what it keeps are the same (string ranges, host cell
  hooks). A made function is the runtime's for `keptWhole` where one it holds is.
- **The limits are measured**: at most 1,000 parameters (`MAX_PARAMS`: node 24 and wasmtime
  refuse a function type of 1,001; a cap of 8 left 3 KB on rest-controller); a group saves 8
  counted bytes or is left (`MIN_SAVING`: 1, 8, 32, 64, 128 gave 3,503,155, 3,503,086,
  3,503,320, 3,504,022, 3,506,319 B). Rounds after the first: 15 groups, -1 KB raw, +0.8 KB
  gzip, 0.7 s of the compile.

Measured 2026-12-12 (raw / gzip -9), behind the type fold's trap elision: rest-controller
`Application` with its image 3,542,378 / 1,291,816 -> 3,503,086 / 1,289,800 (114 groups in
the first round: the 3,184 slot readers, 929 class tests, 248 range tests, 333 constructors),
`WebMvcApplication` 4,300,349 / 1,511,361 -> 4,255,589 / 1,508,140, hello-mvcfn-spring
3,244,326 / 1,178,319 -> 3,211,019 / 1,177,989, the lite Worker 314,057 / 126,859 -> 311,409
/ 126,659, spring-di at size 1,915,263 / 954,548 -> 1,890,532 / 953,753; the ci-spec corpus
at size 5,963,396 / 2,139,811 -> 5,887,756 / 2,132,149, its output the same. No module is
larger raw; gzip is where deflate had folded the members' copies already and the calls now
carry their constants: `size-report`'s Lisp Workers -5 to -9 KB raw, +16 to +344 B gzip, and
`shop` (+65 B), `casing` (+38), `PageHits` (+24), `Counters` (+6). `Application`'s first
request under node 24 is the same (254 -> 252 ms, medians of 25; a warm one 1.45 -> 1.43 ms).
Pins: `WasmConstantParamsTest`, `WasmTreeShakerCorpusTest`.

### A boxed last argument, boxed by the callee (`--optimize=size`)
`am.ik.wasm.WasmI31Arguments.unbox`, behind the runs (`WasmLispCompiler.shakeCore`), then the
index order again: a call whose last argument is a `ref.i31` (the instruction before it) drops
the box, two bytes, and the callee boxes the `i32` where it reads it. 6,905 such calls on
rest-controller, 4,073 of them `%class-object`'s with a class id. The speed levels hand every
integer on raw where that is shorter ([wasm-unboxed-locals.md](wasm-unboxed-locals.md), "An integer
handed on as a number").

- **Which callee changes**: one every call of which boxes and nothing else names takes the `i32`
  itself; any other gets an appended copy that does; where a copy does not pay, a stub (the
  parameters passed on, the last boxed, a `return_call`) -- only in front of the program's own
  functions (`keptWhole`'s complement), as a run. A parameter the body writes stays as it is.
- **A stub in front of the runtime is a hop on every path**: stubs for every callee put 1.75 M
  calls more in `Application`'s first request (16.1 M) and took it 225 -> 231 ms; the copies
  leave 34.
- **In front of the runs it is half the bytes**: the runs had taken the boxed calls as they
  were (`i32.const K; ref.i31; call`), and unboxed first they found less: -4.3 KB against -10.9 KB.
- A `ref.i31` has no identity (`ref.eq` compares the value), so where the box is made changes
  nothing a program sees; a read in a loop boxes each time, a shift.

Measured 2026-12-12 (raw / gzip -9) on the constants merge: rest-controller `Application` with
its image 3,503,086 / 1,289,800 -> 3,492,248 / 1,289,824, `WebMvcApplication` 4,255,589 /
1,508,140 -> 4,235,698 / 1,508,517, hello-mvcfn-spring 3,211,019 / 1,177,989 -> 3,201,665 /
1,177,342, the lite Worker 311,409 / 126,659 -> 311,114 / 126,726, spring-di at size 1,890,532
/ 953,753 -> 1,885,728 / 953,960; the ci-spec corpus at size 5,887,756 / 2,132,149 -> 5,884,311 /
2,132,365, its output the same; the first request the same (240 -> 239 ms, medians of 30).
No module is larger raw; gzip is larger for most (the two bytes deflate had folded, the copies
new bytes): the Java examples +1 to +246 B, `size-report`'s rows +1 to +184 B.
Pins: `WasmI31ArgumentsTest`, `WasmTreeShakerCorpusTest`.

### Functions the same but for their operands, one body (`--optimize=size`)
`am.ik.wasm.WasmOperandParams`, at the size levels, twice in `WasmLispCompiler.shakeCore`:
`mergeAhead` over the ordered module in front of the runs, `merge` behind the tables, then
`WasmIndexOrder` once more. Functions of one type whose instructions are the same but for
what some of them push or name -- a number, the global a `global.get` reads, the function a
`ref.func` names or a call calls -- share an appended body reading each operand that differs
from a parameter (a callee through `call_ref`), the operands that differ alike one parameter.
A member is a stub (the parameters the body reads, its operands, a `return_call`) or gone,
every call of it pushing its operands; functions the same in every operand are one, and one
nothing names is none. A group is parted by the values of an operand where the parts save
more; four rounds at most.
`WasmConstantParams` stays in front of the shake: without it Boot's Worker is 17,009 B larger.

- **A global pushed at the entry is the one the body would read** where it is immutable;
  where only the start writes it (the start function, the function the host enters once, what
  only these call) and the reader is no part of the start and does not reach the function
  entered once; or in front of the body's first call and first write of a global. An exported
  global, and one a body the model does not read names, count as written anywhere.
- **In front of the runs a group is charged what they would save of its members**
  (`WasmOutliner.savingByFunction`, once; a factor for a pair saves less): uncharged, the
  ci-spec corpus grew 2,916 B. Behind the tables the bytes are counted as they stay, so no
  module grows. The second merge alone saves four fifths of what the two do.
- **And what the last move would** (`WasmInliner.savingByFunction`: each function called once,
  weighed alone over the bodies as they are), of each member and of each function they push,
  which stays once it is named; and for each they are the first to name a byte a call, six at
  most, as nothing is taken from around its calls any more (`WasmCallSites`,
  `WasmI31Arguments`). Uncharged, a group counted as saving 12 B pushed nine functions called
  once and made the shop 60 B larger. 2026-12-31, spring-di at the size level 909,643 / 542,696
  -> 906,478 / 539,862, the move's part 2,146 B; for the naming, 2 / 4 / 6 / 12 B whatever the
  calls save 497 / 1,020 / 836 / 287, a byte a call up to six 1,019 and none of it on the
  ci-spec cases that evaluate. The least saving a byte lower gives ten of 278 cases 4 B back and
  takes 26 of spring-di.
- **A group at the margin flips with any change of the program**: its charge moves with the
  bodies elsewhere, so a small change can show a few hundred bytes that are not its own.
- **No operand where a table takes the call, or the first request pays**: an arm that pushes
  is a function of its own, and two of Boot's dispatches whose arms pushed were no longer
  tabled: 203 KB of machine code more at the first `GET /`, the first fetch 311.8 -> 330.7
  ms (21 pairs). In front of the tables, then, the callees of the type most of a dispatch's
  arms call, and a value dispatcher's, are stubs or as they were; and no member pushes a
  dispatcher's callee of another type, which `WasmKeyedCallees` retypes only while nothing
  but calls name it (else 94-110 forwarders more compiled by `_initialize`).
- **A stub is a hop**: only where at most 32 calls name the function and the stub is 4 B
  under its body. Boot's first request enters 2,873,695 functions, 3,141,529 with every stub
  that saves a byte (two helpers of 168,137 and 41,007 entries) and 2,904,383 with these, for
  0.7 KB of the 62.
- **What `ref.func` names is declared**: a declarative segment (`flags 3`) of the functions
  no export, slot or global's initializer names. A pass behind the first merge reads
  `ref.func`, `call_ref` and the segment; a stack walk that does not declines every body
  rewritten.
- node 24 and wasmtime refuse a function type of more than 1,000 parameters.
- **Trap: an instance of 1 MiB** (`WasmInstanceRoom`). The pooling allocator `wasmtime serve`
  runs on refuses a module whose instance needs more, valid as it is: 32 B a function imported
  or named by anything but a call, 16 a global (wasmtime 51's own breakdown). Each callee pushed
  is such a function: Boot's component at `size` named 24,627 beside 20,988 globals, 1,128,656 B,
  and did not start (972,688 before this pass). So the merge pushes the callees that save the
  most a function while there is room, some left for the slots of the function values'
  dispatchers, and `WasmTabledArms` takes no dispatch past it: that component 17,850 B larger
  than without the bound, no other module changed (the next, the ci-spec corpus as a component,
  688,032 B). A change that names functions is checked by serving that component, not by
  `wasm-tools validate`.
- **Measured and not made**: the callees of a dispatch's arms kept functions in
  `WasmConstantParams` too, where they are now arms pushing constants: machine code at Boot's
  first `GET /` 2,031,416 -> 1,921,504 B, the module 4.5 KB larger, its time the same.

Measured 2026-12-23 on `be56aca7a` (raw / gzip -9), the index order behind the tables in it
(alone Boot's Worker -3,364 B, hello-ningle's -1,421) and the merge of callees alone it
replaced in the figures before: Boot's Worker 3,832,106 / 2,005,108 -> 3,769,992 /
2,007,929, spring-boot-rest-client's 3,915,544 / 2,043,433 -> 3,853,302 / 2,045,301,
rest-controller's 1,741,269 / 882,988 -> 1,729,440 / 884,496, mvcfn `-Pspring`'s 1,544,899 /
779,878 -> 1,534,195 / 781,610, hello-mvcfn `-Pspring`'s 736,273 / 413,718 -> 733,720 /
413,886, hello-servlet's 197,151 / 87,301 -> 196,500 / 87,506, hello-clack's 694,120 /
280,661 -> 687,145 / 281,161, hello-ningle's 1,405,415 / 531,517 -> 1,376,944 / 532,617, the
ci-spec corpus 4,168,305 / 1,323,806 -> 4,080,169 / 1,329,810. Of 88 modules (the Java
examples, size-report's, the corpus, the Workers and the served components' cores) 78
smaller, 10 the same, none larger: -769,787 / +41,835. The first fetch under node 24, two
builds started together, the median of the differences: Boot's +0.5 ms of 316 (81 pairs),
rest-controller's +1.3 of 206 (41), hello-ningle's -3.4 of 199 (41). `shakeCore` of Boot's
Worker 271 -> 291 s of CPU (medians of three pairs).
Pins: `WasmOperandParamsTest`, `WasmIndexOrderTest` (a table's segments follow),
`WasmTreeShakerCorpusTest`.

### Code no path reaches, and blocks no branch names (every level)
`am.ik.wasm.WasmUntargetedBlocks.unwrap`, in `WasmLispCompiler.shakeCore` at every
optimizing level, ahead of the ends of the frames (at the size levels the arms' table stands
between them, below): the instructions behind an unconditional transfer (`unreachable`,
`br`, `br_table`, `return`, `throw`, `throw_ref`, `return_call`) up to the frame's `else` or
`end`, and a `block` or `loop` no live branch or catch names, its instructions kept and each
label across it one less. Again, at most four rounds, while a body changes: a block whose
only branch was behind a transfer, a transfer that ended a block now gone. A label costs
nothing at run time and the code behind a transfer never runs, so it is a pure size win at
the speed levels too.

- A `try_table`'s catch labels resolve against the frames around it, not its own.
- A body the code model does not decode stays as it is.

Since 2026-12-23 it takes the other leftovers too (the class lists the rules): a store next to its
load, which the merge of the locals and the blocks gone from between them make long after
`WasmPeephole` ran; a negation in front of an `if` with two arms; an `else` behind an arm that
leaves; a `br` to the function's end; a `catch` whose landing only throws on. What the source does
not say:

- An arm leaves too where a frame that goes stands last in it and leaves. Decided at the `end`s,
  inner before outer: from the outside in, a chain of `if`s lost one level a round (59 rounds on
  mvcfn-spring's Worker), and four rounds are enough now.
- A `return`, or a `br` whose label ends right behind it, stays in front of its `end` here: both
  may leave values under their results, and an `end` may not. The next section's pass knows the
  operand stack's height.
- Run a second time in front of the index order it also changes what the outliner finds:
  hello-servlet's Worker -77 B, hello-mvcfn-spring's +509. Not made.

Measured 2026-12-12 (raw / gzip -9) on the boxed arguments: rest-controller `Application`
with its image 3,492,248 / 1,289,824 -> 3,487,416 / 1,288,278 (the module had 1,441 such
blocks and 157 runs behind a transfer), `WebMvcApplication` 4,235,698 / 1,508,517 ->
4,229,485 / 1,506,560, hello-mvcfn-spring 3,201,665 / 1,177,342 -> 3,197,515 / 1,176,478,
the lite Worker 311,114 / 126,726 -> 310,707 / 126,577, spring-di 3,761,864 / 1,340,849 ->
3,738,410 / 1,339,788 and at size 1,885,728 / 953,960 -> 1,881,889 / 952,864; the ci-spec
corpus 13,308,624 / 3,282,728 -> 13,225,961 / 3,276,299 at the default level and 5,884,311 /
2,132,365 -> 5,871,154 / 2,128,370 at size, its output the same; the Java examples -109,353
B at the default level, -14,363 at size; `size-report`'s rows -25,497 (one row +1 B gzip).
113 ms on `Application`'s module, 520 ms on the corpus's at the default level; the first
request the same (233.5 -> 237 ms, the process's CPU 656.5 -> 651 ms, medians of 20 at load
19-34).

The rules of 2026-12-23, the same tree with and without them: `spring-boot-webmvc`'s Worker
3,816,302 / 1,999,275 -> 3,743,195 / 1,987,412 (17,606 elses, 16,205 negations, 12,036 stores
with their load, 3,682 returns, 1,646 values stored twice), `spring-boot-rest-client`'s 3,904,593 /
2,035,711 -> 3,830,199 / 2,024,435, rest-controller's 1,728,162 / 879,864 -> 1,696,596 / 874,889,
mvcfn-spring's 1,527,566 / 775,365 -> 1,500,792 / 770,944, hello-mvcfn-spring's 735,573 / 413,559 ->
726,743 / 412,082, hello-servlet's 198,711 / 87,874 -> 196,696 / 87,478; of 92 programs of the size
report, the Java examples and the Workers 73 shrink and none grows raw (40,644,317 / 14,793,044 ->
40,276,262 / 14,760,733 in all; seven gain gzipped, at most 811 B). The pass takes some 300 ms of
the Boot Worker's compile.

**A condition that is a constant is decided**, negated or not: an `if` is a block of the arm taken, a
`br_if` a `br` or nothing. No emitter writes one: `WasmCallSites` puts into a body the constant every
call passes, `WasmFieldsOnce` answers a class test again, so what pays is the run behind those (209
conditions in spring-di's module, some 80 in hello-ningle's). A runtime function with a mode parameter
costs a module only the modes it calls (`_tilde`). No function of these modules is left without a
caller by it, so no shake runs behind. The rule alone, raw / gzip -9 (2026-12-28): hello-clack's Worker
165,352 / 92,925 -> 164,839 / 92,617, hello-ningle's 616,724 / 299,076 -> 615,348 / 298,459, spring-di at
`size` 1,034,656 / 625,655 -> 1,033,379 / 625,300, httpbin's the same bytes.

Pins: `WasmUntargetedBlocksTest` (a body a rule), `WasmTreeShakerCorpusTest` (every body validated
and round-tripped).

### A call that does not come back (every level)
`am.ik.wasm.WasmDeadEnds`: a function no path of which comes to its end or to a `return` never
returns -- all are taken for such until a path back is found, so one that only calls itself is one --,
and nothing behind a call of it runs. `mark`, in `shakeCore` in front of `WasmUntargetedBlocks`, puts
an `unreachable` in its place, which the passes behind take for a transfer; `WasmCallSites` (below)
takes the `unreachable` out where what the call leaves is what its frame is to leave.

- spring-boot-webmvc's Worker (2026-12-24): 398 such functions, 4,163 calls, 3,823 B behind 568 of
  them; -3,527 B, hello-servlet's -39.
- Both, not one: rest-controller's Worker is 482 B larger with the second alone, 443 with the first
  alone leaving no `unreachable` the frame does not need.
- In front of the shake it would leave four to six functions unnamed, some 500 B.
- Not made: another result type for such a function, so that fewer calls need the `unreachable`: 162 B
  at most, 412 more where it is tail-called; what stands under such a call on the operand stack.

Pins: `WasmCallSitesTest`, `WasmTreeShakerCorpusTest`.

### The end of a frame (every level)
`am.ik.wasm.WasmFrameEnds.shorten` in `shakeCore`, at every optimizing level, behind the tables
(what every call of a function does, below, the operands' merge, at the size levels, and the indices
by use follow it): a `return` or `br` control takes anyway, a tail call, what both arms (or an arm that leaves and the
code behind it) end in written once, a condition two tests make, an `if` instead of a block a
`br_if` leaves, drops, stores nothing reads. The class lists the rules. It works on `WasmBodyTree`
(frames in frames, branches naming frames) with the operand stack's heights, and goes round until a
round saves nothing: the rules, the order of the operands (below), where those find no more the
values a transfer takes along, and then the body's locals (above, "A store no path reads"). What the
source does not say:

- **Behind `WasmKeyedCallees` and `WasmTabledArms`, which read an arm by the `return` it ends in.**
  In front of the inliner or of the shake as well it costs: rest-controller's Worker +14,813 and
  +14,019 B.
- **A height is what an instruction reaches down to, and a conditional branch with values and a
  transfer reach further than their operand**: they take the label's values along. Miss it and a
  constant slides under them.
- A branch a rule writes counts among its frame's before the next rule asks whether the frame has any.
- `if A then B else 200` is not `A and B`: only 0 and 1 are truth values.
- **An `if` a frame ends in is a `br_if` to that end where the condition's negation runs its one arm**
  (`i32.eqz` or an integer comparison in front of it, which answers the other way, or nothing in the first
  arm), `end` and `else` gone; and an `if` that only leaves, the values it would hand on its label's, is a
  `br_if`: what an `if` that takes a value ("A value a frame takes") leaves of an arm that only loaded it.
  hello-clack 2,586 B at `size` and 3,561 at the default level, spring-di 3,231. In front of the rules or
  where they find no more: 14 B apart.
- Drops in front of a transfer go, the values left under its results, but at most eight of them
  (`KEPT`), those an earlier round left counted, or every round leaves eight more: 4, 16 and 64
  give +670, -306 and -436 B on rest-controller's Worker.
- The order of the rules is worth 0.04 % at most (twelve tried).
- **What arms end in is taken from the last `if` of a frame to the first** (`tails`, 2026-12-30). Of `if`s
  in a row that leave, the last arms often share a longer end than all of them do. From the first on, the
  short end all share moved behind the first `if`; the code that lost it no longer ended as the later arms
  do, and their longer end stayed written out: 3 instructions shared by all of a failed read's arms, 46 by
  the later ones. At the default level 351 of the 467 ci-spec programs that spell a condition's operator
  are smaller, -24,841 B raw. Two of these and 344 others are larger,
  `open-if-exists-if-does-not-exist-and-probe` 10 B and `mask-field-and-scale-float` 11: smaller up to
  the outliner, which finds less to share. hello-clack's Worker 146,876 -> 146,732 B, hello-ningle's
  495,701 -> 495,188, httpbin's 72,405 -> 72,322.
- **CPU**, spring-boot-webmvc's Worker by the native binary, pairs started together (2026-12-24),
  user s. From `5c6862fb9`, in front of the ends, the null tests, the operands' order, the tables by
  the key and the dead stores, to `102682547`: 447, 420, 435 -> 472, 447, 448, the module 272 KB
  smaller; a JVM's profile has all of `am.ik.wasm` at 17.4 -> 19.3 %, the ends 0.9 of it,
  `WasmLocalFlow` 0.5. From there to a tree with the values held and that day's other changes: 314,
  312, 411, 333, 332 -> 313, 337, 397, 357, 372, wall 171, 181, 226, 194, 193 -> 164, 178, 223, 190,
  195. What grew is the Huffman pack's encoder (above, "Its time": 28 s); `shakeCore` on one dump, two
  JVMs started together, has 9,202 -> 8,580 samples. A round measures a body again only behind a rule
  that changed it: the last step alone, warm on a JVM, 3.0 -> 2.1 s.

What each rule is worth, bytes the module grows by without it (2026-12-24, the rules alone going
round):

| | rest-controller | spring-boot-webmvc | ci-spec corpus |
| --- | ---: | ---: | ---: |
| all | 32,095 | 66,097 | 317,436 |
| the arms' common end | 6,822 | 14,382 | 93,923 |
| values left under a transfer | 6,276 | 14,308 | 11,205 |
| a condition two tests make | 4,383 | 7,966 | 18,477 |
| transfers and tail calls | 3,771 | 8,425 | 132,718 |
| a value nothing takes | 3,003 | 5,733 | 6,076 |
| an `if` for a block a `br_if` leaves | 2,899 | 4,446 | 31,406 |
| `if`s in a row that leave with one constant | 2,029 | 3,353 | 7,743 |
| a value dropped behind a frame | 1,535 | 4,184 | 10,325 |
| exits that push the same value | 689 | 1,197 | 408 |

Not made: an arms' common end that takes two values, 311 sites, 807 B, needs a block type of two
results each. `i32.eqz; if A end B` where A and B both leave, turned round: 1 B at some 700 sites.
`call_indirect; return` and `call_ref; return` as tail calls: two sites each in rest-controller's
Worker, 4 B.

Going round over all of it, and what runs again in front (spring-boot-webmvc's Worker, 3,345,548 ->
3,333,983 B, each over the ones before): the order in every round 129 B, the values left inside the
loop 2,352, no order of its own behind the tables 231, 64 rounds for six 32; heights over indirect
calls 526; the single-use local behind the last single-call-site move and in front of the ends 5,267,
the copies 911 and the null tests 53 behind that move; stores nothing reads, and a store next to its
load whatever computes the value, 2,064.

It runs once more behind the misses' landings and what is computed once, which leave ends its rules
shorten (below, "A field tested again, read once": spring-di -8,373 B).

Pins: `WasmFrameEndsTest`, `WasmTreeShakerCorpusTest`.

### A null test as the branch (every level)
`am.ik.wasm.WasmNullBranches.rewrite`, behind `WasmLocalCopies` and in front of the merge of the
locals, which gives the local other values, both times (the second behind the last single-call-site
move): `X; local.tee L; ref.is_null; if ...`, where the other arm only reads L again, is `X;
br_on_non_null` over what a null does, or `br_on_null` out of a block that ends in what the
reference does. L goes where nothing else reads it.

- **An arm that stores another reference into L and may branch out keeps the `tee`**: a read of L
  behind the label sees the null.
- Behind the shake it is worth 6,875 B of rest-controller's Worker and 11,843 of
  spring-boot-webmvc's; in front of the inliner as well, 251 B more, at a third decode: not made.
- Every pass that follows branches knows both opcodes (`Instr.isBranch`, `isNullBranch`,
  `isConditionalBranch`, the labels in `named()`): a flow asks those, not the opcode.
- Not made: `ref.is_null; br_if T` as `br_on_null T` where what is behind ends in a transfer, which
  takes the reference away with it: some 400 B of rest-controller's Worker.

Pins: `WasmFrameEndsTest`, and a branch on null in the tests of the passes that follow one.

### The misses of a body, one landing (the speed levels)
`am.ik.wasm.WasmMissLandings.rewrite`, in `shakeCore` at the speed levels, behind every pass but
what is computed once (below), the frames' ends and the locals run once more behind that, and the
indices' order: a null test whose null a call that does not come back answers (`block (result
T) X; br_on_non_null 0; call F; end`, the Java subset's dereference) and a cast whose
failure such a call takes (`block X; br_on_cast_fail 0; Y end call F`, Y leaving the block: an
inline slot read or a checked store, most often with one more block around the two) leave for one
block around the body, the call once behind it. A test is `X; br_on_null L`, 2 B where 7 stood; a
read `X; br_on_cast_fail L; Y`, 17 B where 28; a store 14 B less. The functions that do not come
back are `WasmDeadEnds.never`'s.

- **A `try_table`'s body has a landing of its own**: behind the `try_table` the call would throw
  past its catches. The branch runs nothing between the site and the call, so the call sees the
  locals and the globals the site had, and the catches around it are the site's.
- **A landing a miss**: the sites of a frame that run the same instructions (the miss's bytes, the
  type a failed cast leaves) share it. A miss that reads again the local the cast's operand was
  read from takes the operand, so a body's stores and reads share one.
- **Where it pays, in bytes**: a landing is its block (3 B), the miss, a trap where the call's
  results are not what the frame is to leave, and once a frame the branch out of the body in front
  of the landings (`return`; `br`, 2 B, in a `try_table`; none where the body ends in a transfer).
  Two null tests of a body pay, one does not (5 B against 6); one read or store does. A body that
  comes out no smaller stays as it was.
- **A reader's miss calls the failure's function** (`WasmStructAccess.failureOver`): where an
  accessor's failure is a call of one function over the object alone -- `(%struct-miss object)`,
  a structure whose header ends `(:%unnamed-miss)` -- the inline read's miss calls that function,
  which does not come back, where it called the accessor, which does. A structure whose misses
  name the accessor keeps the accessor's call and its blocks.
- **gzip pays** (the number this is for is raw, [size-measurement.md](size-measurement.md)): a
  test's 7 B were one string a module repeats thousands of times, and a label counted from the
  site is none. spring-di's `br_on_null` labels: 0 2,047 times, 1 1,372, 2 1,028, 3 668, up to 11.
- **Not at the size levels**: their test and their read are calls (`local.get; call`, the 4 B of a
  site here with no landing to pay for).

Measured 2026-12-24, the tree of `746901511` with and without it (raw / gzip -9): spring-di at
the default level 2,783,391 / 920,352 -> 2,728,939 / 924,774, its component 2,793,298 / 925,552
-> 2,738,790 / 930,267, both size modules the same bytes (1,190,081 and 1,198,551);
hello-mvcfn-spring's Worker at the default level 7,419,374 / 1,891,273 -> 7,321,927 / 1,901,395;
`java/shop` 181,514 / 63,250 -> 180,147 / 63,393, `java/http/Server.java` 258,833 / 83,436 ->
257,775 / 83,543, yavi's `Member` 459,953 / 147,729 -> 456,743 / 147,647 and `Booking` 599,676 /
187,999 -> 593,774 / 188,249, hello-java the same, the six at the size level the same bytes;
`size-report`'s 18 program rows the same bytes at every level. Of spring-di's code (2,387,119 ->
2,332,712 B): 5,885 of 7,531 null tests leave for a landing, and 1,596 of the 1,646 left stand
alone in their frame; 20 of 2,379 inline reads and 41 of 982 checked stores keep their blocks,
those of structures whose misses name the accessor. **The null tests are what gzip pays for**: alone -20,967 B raw and
+4,172 gzip, the stores alone -10,704 and +775 (the module before the readers' misses were the
failure's call). The pass takes 1.2 s of spring-di's compile and 2.5 s of the Worker's.
**CPU: no difference measured** (`wasmtime` 51 `run --allow-precompiled`, user + sys, the runs taken in
turn, 7 rounds then 13, load 75-95 of 64; the least / the median against the tree without): a
ring's method a turn 1.017 / 0.993 and 0.925 / 1.028, a string's length and character 0.812 /
1.030 and 0.994 / 0.978, field reads 0.925 / 1.033 and 1.012 / 1.011, a program over `HashMap`,
`TreeMap`, a sort and `StringBuilder` 0.845 / 1.055 and 1.064 / 1.003; two programs whose bytes
are the same measured 1.025 / 1.000 and 1.064 / 1.025 apart in those runs. spring-di's Cranelift
compile 25.9 -> 25.5 s of CPU (`wasmtime compile`, three in turn), its precompiled module
20,963,656 -> 20,649,136 B, the start from it 0.1 s either way.

With the slots of an instance read once where a first read of the local stands straight in front
(below, "A value computed again, computed once"), the tree of `499e6a1e8` with and without the two
(2026-12-25, raw / gzip -9): hello-mvcfn-spring's Worker at
the default level 7,361,263 / 1,881,126 -> 7,241,033 / 1,895,491; `size-report`'s 19 Worker rows
the same bytes; the 27 modules `ExamplesE2eTest` compiles of the Java examples at the default
level -353,230 B together and +31,369 gzip, none larger (spring-di -107,803, shiori -43,897,
`java/shop` -3,143), hello-java and `no-wasi/Calc.java` the same bytes.

Pins: `WasmMissLandingsTest` (the shapes, a `try_table`'s landing inside it, and what every
function answers and throws under wasmtime), `WasmTreeShakerCorpusTest`; the artefacts'
`bench/Misses.java` prints a JDK 25's lines on the four backends.

### A field tested again, read once (every level)
`am.ik.wasm.WasmFieldsOnce.rewrite`, in `shakeCore` behind the misses' landings and in front of the
values computed once (below): `block (result R) local.get L; br_on_cast_fail 0 .. (ref T);
struct.get T f; i32.const K; i32.eq; br 1 end; drop; i32.const 0`, the last of the arm of a frame
that leaves an i32 -- a structure predicate's, an `instanceof`'s or a dispatcher's arm's test of an
instance's layout address, 28 B -- is `local.get; i32.const K; i32.eq`, 7 B, behind a test of the
same local and field that ran on every path, L not assigned since, where no `struct.set` of the
module stores the field. The first answers the field out of its block and keeps it (`local.tee`:
+2 B, +5 where the frame around it is not the test's alone, an `if`'s arm).

- **Where its cast fails it keeps a constant no test of the body compares the field with** (the
  least of 0..63), so every comparison behind it is false, as that test's own failure answered:
  nothing is assumed of what a layout's address can be.
- **Has run on every path** (`Body.walk`, what has been tested by local, type and field): an `if` is
  left with what both arms tested, one arm alone with what stood in front; a branch leaves for its
  frame with what had been tested where it stands, and behind the frame stands what every such
  branch and the frame's own end agree on; a `loop`'s turn starts with what stood in front of the
  loop, of the locals no instruction in the loop assigns; an exception leaves a `try_table` for its
  catches' frames with what stood in front of the `try_table`, of the locals its body does not
  assign. A test behind several, one in either arm, has each keep the field.
- **A field no `struct.set` stores** (`WasmStoredFields`, which the values ask too): an instance's
  slots field is declared `mut` and stored nowhere (`WasmEmitHelper.emitNewInstance` makes it with
  the instance), nor is its layout's address. Every body's `struct.set`s are read off the
  instructions' bounds (`WasmSections.instructionStarts`, a finished module's: the literals' table
  and the unpacker name data segments, which the code model does not read), and a store of another
  struct type counts for the field where the two types can hold the same objects: the fields of the
  shorter are the first of the longer, a stored field of the same type in both.
- **One local a (local, type, field)** of a body. A test weighs what it saves against the
  `local.tee`s only it needs and stays as it is where it saves no more; an index past 127 counts
  3 B. A body that comes out no smaller stays as it was.
- **In front of the values**: behind them spring-di's default module is 58 B larger, hello-clack's 54.
- **The blocks, the frames' ends and the locals once more behind the two** (`WasmUntargetedBlocks`,
  `WasmFrameEnds.shorten`, then `WasmLocalCoalesce` and `WasmLocalOrder`): they and the landings
  leave blocks no branch names and ends the rules shorten (spring-di's default module -8,373 B and
  -2,170 gzip, the Worker's -11,879 and -2,880), and the values kept share the slots of the locals
  never live with them, which gives gzip back what a local of a site's own costs it (spring-di
  -542 B and -2,237 gzip, the Worker -1,026 and -4,064).

Measured 2026-12-25, the tests alone (raw / gzip -9): spring-di at the default level -39,328 / -104,
hello-mvcfn-spring's Worker there -51,283 / -287. Of spring-di's 3,551 class tests 1,976 are a
comparison, 553 keep the address and 1,022 stand (most the only one of their local: a `br_table`'s
arms each test alone). **CPU: less** (`wasmtime` 51 `run --allow-precompiled`, user + sys, the least /
the median): a chain of `instanceof` and an interface's method over five classes 0.822 / 0.755. The
size levels' tests are calls of predicates, values as any other.

Pins: `WasmFieldsOnceTest` (a test behind a test with the constant for what is no object, in either
arm of an `if`, in a loop, behind an assignment, a landing and a branch, of a field the module
stores; what every function answers under wasmtime), `WasmTreeShakerCorpusTest`; the artefacts'
`bench/TestBench.java` prints a JDK 25's line on the four backends.

### A value computed again, computed once (every level)
`am.ik.wasm.WasmValuesOnce.rewrite`, in `shakeCore` behind the tests: numbers for the values of a
finished body, a value's told by its instruction, its immediates and its operands' numbers, of what
something stores by the last store too. Where the same ran on every path, a cast, a field, an
element, a length, an i31's integer, arithmetic, a constant, a trusted read, a box, a call of a
function that stores nothing and a frame that only computes are `local.get` of a local that holds the
value already, or of one the first keeps it in (`local.tee`): 2 B where 3 to 28 stood and more,
whatever locals the operands are in.

- **Two boxes of one number are one object** ([eq-numbers.md](eq-numbers.md): no program tells them
  apart), so an i64 and the box made of it or it was read of are each other's: a parameter unboxed at
  a body's start is its own box. **The boxer is known by its whole body** (`Module.box`, `_int_new`'s:
  the i31 where the number fits one, else the object of one immutable i64); with another body these
  rules are off and the module only grows, spring-di's default one by 3,409 B, which
  `WasmLispCompilerTest` pins by the bytes of a number handed on once more.
- **What may trap or leave goes only where the same did not** (`Operand.sure`, `safe`). A trusted
  read checks its signed field on the boxed arm alone: one of any number says nothing of one of 32
  bits (`CHECKED`, by width), and one that leaves where there is no number is no proof behind the
  block it leaves.
- **What a store changes** (`State`, `Place`): a field by its index and what is stored there, an
  element by its constant index or any, a global; a call of a function that may store, everything --
  told through all it calls (`Module.effect`; an import, `call_ref` and `call_indirect` may). A read
  behind a store answers what was stored, not where a packed field or element cuts it.
- **A function is asked what it did where it came back** (`Doing`): what stands in front of a throw
  or a trap in one frame, no branch between the two, it did not do. So a checked access whose miss
  signals stores nothing, `_car` and `_cdr` among them, nor one whose miss calls what never comes back
  (`WasmDeadEnds.never`, 2026-12-31): `_chr_code(v, op)`, asked again of one value at 55 of hello-clack's 78
  sites, -231 B at size. A `try_table` around the call sees what one
  that threw had done (`Module.thrown`), in the function too: all in front of the exception's edge
  counts.
- **A frame that only computes is one value** (`whole`), of its instructions, the values of the locals
  they read and, where they read what is stored, the last store: the inline `car` of a list, whose two
  ways both answer. None that turns, assigns a local, branches out of itself or makes an object, and
  none told by more than 256 B.
- **On every path** as the tests above, each local's value and each place's last store too: a
  `loop`'s turn starts without what the loop assigns and stores, a `try_table`'s catch without what
  its body does.
- **A local is read for a value only where its type fits what takes the value**, and a declared one
  that is never null not at all: behind the end of the block that assigns it, it is not set. A new
  local is nullable for it.
- **A value keeps what it saves** against the `local.tee`s only it needs, the longest first (what
  computes a part of it goes with it), as the tests.
- **The walk recurses four calls a frame of nesting**: a body of the corpus overflowed a thread of
  1 MiB now and then, so every body is walked on the compile's stack (`WasmParallel`,
  `WasmParallelTest`).
- **Not kept**, measured on spring-di's and hello-clack's default modules: `global.get` (+969 B,
  +2,572), `ref.eq` and `ref.is_null` (-1,113, +3,935): the runs of the cold code behind find more in
  them. At the size level the three are -133 B of hello-clack. Constants and arithmetic are kept:
  -2,730 B of spring-di's for +1,164 gzip.
- **Behind the size levels' runs** (`WasmOutliner`), which find fewer alike among bodies that keep
  values: hello-clack at size 350,335 B without the pass, 346,638 with it at the end, 358,476 in
  front of the runs, 357,546 in front of the locals' merge.
- **gzip pays**: what goes is one string the module repeats, a local's index is none. Raw is the
  target ([size-measurement.md](size-measurement.md)). The frames and the calls that come back are
  smaller in both: -1,998 / -83 of spring-di's default module, -2,293 / -80 of hello-clack's (alone the
  frames -599 and -645 B, the calls -369 and -141).

Measured 2026-12-26 against the tree of `283532961`, whose speed levels read an instance's slots once
already (raw / gzip -9):

| module | that tree | with it |
| --- | ---: | ---: |
| spring-di, default | 2,145,137 / 862,535 | 2,111,828 / 871,611 |
| `--optimize=size` | 1,059,082 / 625,708 | 1,056,807 / 627,101 |
| `--component` | 2,154,380 / 867,758 | 2,121,032 / 876,566 |
| `--component --optimize=size` | 1,067,496 / 631,532 | 1,065,161 / 632,308 |
| hello-mvcfn-spring's Worker, default | 6,667,340 / 1,872,844 | 6,587,241 / 1,899,423 |
| `--optimize=size` | 3,621,079 / 1,456,171 | 3,615,788 / 1,462,175 |
| `--optimize=closed` | 479,488 / 322,506 | 477,824 / 322,238 |
| shiori, default | 1,349,428 / 497,596 | 1,321,453 / 503,259 |
| hello-clack, default | 674,795 / 222,331 | 660,770 / 226,511 |
| `--optimize=size` | 350,335 / 173,495 | 346,520 / 174,747 |
| hello-ningle, `--optimize=size` | 729,974 / 346,150 | 725,833 / 348,209 |
| `java/http/Server.java`, `--optimize=size` | 106,560 / 56,935 | 105,574 / 57,204 |
| zlib, default | 91,102 / 33,648 | 88,099 / 34,082 |
| `--optimize=size` | 52,178 / 26,761 | 51,528 / 27,032 |

No other row of `size-report` is larger (hello world 337 -> 336 B; `--optimize=off` and `--no-gc` the
same bytes).

**CPU: no more** (`wasmtime` 51 `run --allow-precompiled`, user + sys, the modules in turn, load 9-24
of 64, the least / the median against the module without; the programs are the todo's artefacts'):
`Base64Bench` 0.901 / 0.895 and `Macro` 0.977 / 1.006 of 11 rounds; of 7 `NullBench2` 0.979 / 0.931,
`EachBench` 1.000 / 0.939, `TestBench` 0.941 / 0.957, `LengthBench` 0.948 / 0.979, `FieldBench` 0.929 /
1.007, `IntBench` 1.019 / 1.012, `ArithBench` 1.000 / 1.018. `SwitchBench` is the same machine code and
measures 1.045 / 1.020 of 41. spring-di's Cranelift compile 17.6 -> 17.2 s of CPU (`wasmtime
compile`, three in turn), its precompiled module 15,406,240 -> 15,037,864 B, the start from it 0.1 s
either way. The pass takes 1.3 to 1.6 s of spring-di's compile and 2.9 of the Worker's.

Left, on spring-di's default module: a second round 96 B (327 of the Worker's); a `ref.cast T` of a
value whose type is `(ref T)`, 241 sites, 723 B (some 200 stand in `global.get G; ref.cast (ref i31);
i31.get_s` of a constant, which as `i32.const` is 4 to 5 B less each, some 900 B); a `ref.test` whose
answer is known, 151 sites, 755 B; a `br_on_null` of what is never null, 46, 92 B.

Pins: `WasmValuesOnceTest` (a value behind each frame, a store between two, a call that stores, does
not or does where it throws, a frame's, the boxes and their reads by width, a local of another type;
what every function answers under wasmtime), `WasmLispCompilerTest`, `WasmTreeShakerCorpusTest`.

### The order of the operands (every level)
`am.ik.wasm.WasmOperandOrder.order`: `P; local.set A; X; local.get A`, where X only pushes what P
does not change (locals, constants, globals no call is in P for, a comparison, an allocation), is
`X; P`, with a `local.tee A` where something else reads A. P may call and throw; X does neither, so
nothing sees which came first. `WasmLocalSink` moves the other kind, a P that does nothing else.

In the rounds of the ends (above) a value is held on the operand stack too, while something else
runs: `U; P; local.set A; Q; X; local.get A` is `X; P; local.tee A; U; Q`, where Q is any code of
the frame that stores no A, takes what U pushes and leaves nothing, and U and X are pushes nothing
they move over changes.

- **No liveness is asked.** The load stands behind the store in the store's own frame, so control
  comes to it past the store alone: a branch, a return or a throw out of Q discards the value, and a
  loop's next round begins in front of the store. The `tee` is for every other load, in a frame of
  Q's or on another path; the sink of the stores drops it where there is none.
- **X is pushes alone, from the height Q leaves on.** A frame that starts at that height and leaves
  a value (a `block i32` with a call in it) is Q's: moved with X, its call would run in front of
  P's.
- **A load asked again may stand in front of the last store the walk came past.** Behind a move the
  loads now ahead are asked once more, and with them the pushes they stand over, which the walk left
  before Q stored their local: that store is not theirs, and they stay for the next round.
- In the ends' rounds alone: held at the two places in front of them as well (below),
  hello-mvcfn-spring's Worker is 2.6 to 3.4 KB larger.
- Left on spring-boot-webmvc's Worker, which had 1,282 such pairs and has 2: 2,520 stores of one
  load whose Q takes more from under the value than pushes put there (10 KB), 2,656 with a call or
  the like in X (10.6: where most calls of a function want its parameters in another order, below,
  "What every call of a function does"), 2,131 loaded in another frame (8.5; below, "A value a frame
  takes"). Under 50 sites end in an operator whose operands may change places.

It runs in front of the single-call-site move, whose budgets a shorter body meets, and over what the
move leaves: in every round of the ends (above), and at the default level behind `WasmLocalCopies`
too, where a local has no other's reads yet (2,086 B of the ci-spec corpus, 239 of spring-di). At
the size levels not there: the outliner finds more in the order the front end wrote: with the second
time in front of it the ci-spec corpus at size is 6,477 B larger than without the pass, behind it
4,712 B smaller. rest-controller's Worker (2026-12-24): 1,632,647 B without the pass, 1,602,539 in
front of the move alone, 1,601,441 with `WasmLocalCopies`' place, 1,598,226 once behind the tables.

- **P is computed over at most 16 values of the operand stack** (`MAX_HELD`), and a value is held
  over Q under the same bound. The local between two runs of a quoted list is there to keep the
  stack shallow ([quoted-data.md](quoted-data.md), "A long list is built in runs"); without the
  bound the pass undid it, 1,000 symbols under one another's calls. 24 and no bound give -283 and
  -319 B on rest-controller's Worker, 32 over a held value 59 B less on hello-mvcfn-spring's.
- At the size levels the merge of the locals has given A's slot to other values, and a `tee` is left
  that no path reads (above, "A store no path reads").

Measured 2026-12-24 against integration's `98c6e6251`, a region's cleanups once
([wasm-landing-pad-refresh.md](wasm-landing-pad-refresh.md), "The rethrow"), the ends, the null tests
and this order together, raw / gzip -9:

| | before | after |
| --- | ---: | ---: |
| hello-servlet's Worker | 187,383 / 87,136 | 179,455 / 86,568 |
| hello-mvcfn `-Pspring`'s | 694,769 / 409,664 | 665,658 / 403,383 |
| mvcfn `-Pspring`'s | 1,432,624 / 765,413 | 1,361,766 / 750,960 |
| rest-controller's | 1,611,501 / 867,183 | 1,531,598 / 850,981 |
| under `@EnableWebMvc` | 1,796,835 / 978,099 | 1,709,333 / 961,995 |
| spring-boot-webmvc's | 3,520,401 / 1,959,835 | 3,333,983 / 1,920,794 |
| its start-up left to the module | 3,874,540 / 1,973,443 | 3,662,117 / 1,934,293 |
| spring-boot-rest-client's | 3,592,263 / 1,995,279 | 3,405,865 / 1,958,570 |
| rest-controller's component | 1,685,162 / 899,707 | 1,606,402 / 883,999 |
| spring-boot-webmvc's | 3,640,598 / 2,001,781 | 3,454,330 / 1,961,662 |
| at `--optimize=size` | 13,851,928 / 4,037,125 | 13,474,112 / 3,991,477 |
| at the default level | 24,703,919 / 4,950,101 | 23,989,124 / 4,892,719 |
| spring-boot-rest-client's | 3,698,655 / 2,027,687 | 3,511,051 / 1,991,501 |
| ci-spec corpus in one program, Preview 1 | 12,230,880 / 2,013,670 | 11,379,880 / 1,981,054 |
| the same, `--optimize=size` | 3,916,148 / 1,315,362 | 3,721,193 / 1,302,390 |
| the same, a component | 12,300,910 / 2,038,828 | 11,444,415 / 2,004,127 |

Of 96 programs of the size report, the Java examples and the Workers 89 shrink, 7 are identical and
none grows; two gain gzipped (shop at size 147 B, a hello world's component 3). The first request
under node 24 takes the same (thread CPU, the order the processes start in rotated, the median of the
rounds' differences and its 95 % interval): spring-boot-webmvc's -3.6 ms [-10.0, +5.6] of 255 over 99
rounds, a copy of the module before beside it -3.1 [-11.8, +2.9]; rest-controller's -1.8 [-4.9, +2.4]
of 211 over 24, the copy -1.0 [-3.1, +1.8]. The medians of 24 rounds, unpaired, had put Boot's 13 ms
behind. The sizes since then: above, "A store no path reads".

Pins: `WasmFrameEndsTest`, `WasmTreeShakerCorpusTest`,
`WasmLispCompilerTest#aLongQuotedListKeepsNoMoreThanOneRunOfCellsOnTheOperandStack`.

### What every call of a function does (every level)
`am.ik.wasm.WasmCallSites.absorb`, in `shakeCore` behind the ends of the frames and in front of the
operands' merge. Of a function nothing but calls name: an argument the body never reads, the same
constant in every call or another argument in every call is not passed; the instructions in front of
every call, or of its last arguments where those are pushes, are what the body begins with; the ones
behind every call what it ends with, in front of its returns or behind a block they leave; and its
parameters come in the order that keeps the most arguments out of locals (`WasmParameterOrder`). A
change is made where the bodies it changes, their ends shortened again, are smaller by more than a
type the module does not have; rounds until none is. What the source does not say:

- **A run that calls `g` moves into `f` only where `g` cannot come to call the caller again** (the
  call graph's components, one node more for whatever a reference names): f's frame stands under
  `g`'s then, a frame more a round of a recursion through both. The last call of a run behind is a
  tail call where the rule refuses it, but for one that gives nothing over f's own result, which a
  tail call would leave behind. Without the rule spring-boot-webmvc's Worker is 4.5 KB smaller; the
  calls of cold code left out, as the outliner leaves them, 311 B (hello-mvcfn's 30, hello-clack's
  2, spring-di 29 at size and 36 at the default level; 2026-12-26): not made.
- **Two locals hold one value only where every path stored it.** One stored in an arm, a handler or
  a loop holds a value of its own behind it, one stored in a loop at the loop's head too, and a
  value nothing is known of is the same as no other.
- **A constant is the bytes that push it with its operands**: `local.get X; ref.i31` is none.
- **The most is passed twice by functions the outliner made**: they take what stood on the stack,
  then the locals they read. One of spring-boot-webmvc's Worker, `(a, i, a, i, v)`, had 207 calls.
- **The model picks the order, the bodies' bytes decide**: a call costs an order the stores and
  loads of the arguments that are not there yet when what is passed behind them is, or are there too
  early; one parameter moves at a time. Weighing each order by the bodies instead: hello-servlet's
  Worker -296 B for -261, hello-mvcfn `-Pspring`'s -946 for -686, at ten times the CPU.
- In front of the merge, which finds the same operands in fewer calls: behind it spring-boot-webmvc's
  Worker is 714 B larger, hello-servlet's 22 smaller. In both places 214 and 0 smaller: not made.
- **Its CPU** on spring-boot-webmvc's Worker, warm on a JVM: 9 s of the build's 990 (the ends 0.7).
  A round looks only at the functions a body or a call of which changed, and the last at all: 16 s
  looking at all in each. The orders of a round are weighed one by one and made together, one the
  bodies refused not again at the same cost: 30 s of CPU for 77 on the ci-spec corpus at `size`, whose
  bodies are long, 121 B larger there; nothing on the Worker's. A function may be called from
  everywhere, so a round's orders are weighed a body at a time on threads, and the body one order alone
  changes is kept as it was weighed (2026-12-30, the corpus at the default level, warm on a JVM, CPU /
  wall 22 / 10.2 -> 16 / 3.7 s). Remembering the weighed bodies from round to round saves nothing: 43 KB
  of 14.3 MB come again.

What each is worth, bytes the Worker grows by without it (2026-12-24):

| | hello-servlet | rest-controller | spring-boot-webmvc |
| --- | ---: | ---: | ---: |
| all | 3,670 | 25,066 | 41,738 |
| what is not passed | 1,671 | 13,465 | 20,092 |
| in front | 750 | 6,398 | 12,279 |
| behind | 1,122 | 3,208 | 6,047 |
| the order | 261 | 2,086 | 3,954 |

Both, with "A call that does not come back", over `fe9a8d8da` (2026-12-24, raw / gzip -9; the corpus
and the Workers answer as before):

| | before | after |
| --- | --- | --- |
| hello-servlet's Worker | 173,596 / 84,153 | 169,816 / 83,180 |
| hello-mvcfn `-Pspring`'s | 635,716 / 390,622 | 621,390 / 387,145 |
| rest-controller's | 1,461,053 / 822,831 | 1,433,169 / 815,532 |
| spring-boot-webmvc's | 3,170,520 / 1,844,475 | 3,123,842 / 1,834,390 |
| rest-controller's component | 1,518,593 / 850,900 | 1,492,281 / 845,984 |
| spring-boot-webmvc's | 3,264,496 / 1,879,281 | 3,216,739 / 1,868,674 |
| the ci-spec corpus, Preview 1 | 10,845,302 / 1,822,566 | 10,708,381 / 1,821,115 |
| at `size` | 3,484,184 / 1,214,477 | 3,248,432 / 1,185,460 |
| its component | 10,899,792 / 1,846,374 | 10,773,795 / 1,838,935 |

Pins: `WasmCallSitesTest`, `WasmTreeShakerCorpusTest`.

### A value a frame takes (every level)
`am.ik.wasm.WasmFrameParams.enter`, in `shakeCore` the last over the bodies, in front of the indices by
use: what stands in front of a frame becomes its parameter where that makes the body shorter, and the
module takes on a type for such frames where they save more than its 4 to 8 bytes. In this order:

- **What every way into a loop stores** (`WasmLoopParams`): `X local.set L loop A Y local.set L br 0 end` is
  `X loop (param T) local.set L A Y br 0 end`, one store where each way had one, a `local.tee` where `A`
  loads L first, and nothing where nothing else does. One local a loop, the one that saves the most; a way
  that does not store it loads it. Not where another branch than a `br` names the loop, whose value would
  stay behind it, and not a local that is never null and loaded behind the loop: validation asks for a store
  there.
- **What both ways out of a condition push first** (`WasmIfParams`): `X if local.get L A else local.get L
  B end` is `local.get L X if (param T) A else B end`, the condition on top of the value. The ways are the
  arms of an `if`, or an arm that leaves and the code behind it, the `if` handing the value on then. The
  value is what the condition does not change: a local it does not assign, a constant, an immutable global;
  up to eight, each the last push of both ways where their stack holds nothing of theirs, over what runs in
  front of it (64 instructions and frames of a way). A local the condition's first operand stores
  (`local.tee`) is loaded behind that. **An `if` handed a value reaches down under it**: its node's `least`
  stays where it was while the condition's go up, or an outer `if` takes a later push of its arm for one
  that may stand beside the value the inner one takes, a wrong value where the types agree.
- **What is stored in front of it**: a `local.set` in front of a `block`, `if` or `try_table`, nothing
  between naming the local, going on elsewhere or throwing to a handler, stands in the frame's arms
  instead. `WasmLocalSink` and `WasmFrameEnds` leave the value on the operand stack then where an arm loads
  it first, and drop it where one never does. An `if` with no `else` takes one that drops the value: 2 of
  the 4 bytes.

What the source does not say:

- **The block type's index costs a site nothing**: most of the types wanted are those of functions of the
  module, below 64 after the indices by use, one byte as the value type they stand for. New ones: 14 in
  hello-clack at `size`, 25 at the default level, 19 in spring-di, 2 in zlib. The first round has any, the
  ones that save less than their bytes go and only the bodies that had one are done again. An `if` whose
  type is refused hands its last value back and asks with one less (115 to 125 B a module against asking
  for the first type alone).
- **Behind the operands' merge and what is computed once**, which read an instruction next to the load it
  takes, and behind a second coalescing of the locals at the size levels, as at the speed ones: 82 B of
  hello-clack, 124 to 156 of spring-di. The loops behind the `if`s instead: 3 to 29 B more.
- What each is worth, bytes the module grows by without it (2026-12-25, raw / gzip -9; "ends" the two rules
  of "The end of a frame" for an `if` that leaves):

  | | loops | `if`s | ends |
  | --- | --- | --- | --- |
  | hello-clack, `size` | 4,856 / 325 | 8,033 / -93 | 2,586 / 43 |
  | hello-clack, default level | 4,721 / 281 | 16,293 / 1,655 | 3,561 / -61 |
  | zlib, `size` | 466 / 44 | 600 / -70 | 149 / 28 |
  | spring-di, `size` | 5,287 / 851 | 15,521 / -1,387 | 3,231 / 45 |

- All of it, on `c4e076808` (2026-12-25, raw / gzip -9):

  | | before | after |
  | --- | --- | --- |
  | hello-clack, `size` | 400,777 / 186,581 | 392,047 / 186,536 |
  | hello-clack, default level | 878,483 / 243,715 | 861,939 / 241,670 |
  | spring-di, `size` | 1,176,974 / 641,577 | 1,153,617 / 642,695 |
  | hello-clack's Worker | 417,476 / 191,124 | 408,167 / 190,822 |
  | hello-ningle's | 886,318 / 381,783 | 865,505 / 381,679 |
  | httpbin's | 105,893 / 51,366 | 103,237 / 51,758 |
  | hello-servlet's | 189,678 / 94,596 | 185,495 / 94,543 |
  | hello-mvcfn's | 221,698 / 112,914 | 216,945 / 113,141 |
  | the ci-spec corpus, `size` | 3,209,682 / 1,221,938 | 3,145,869 / 1,214,143 |

  `size-report`'s 27 rows: none larger, the Workers 0.8 to 2.5 % smaller, the hello world of the default
  level the same bytes. The corpus answers as before, on Preview 1 and the component. The stores alone,
  2026-12-24: 0.05 to 0.10 % of a Worker, 65 to 70 % of the frames `eqref -> eqref`.
- **Its CPU**, one thread, the least of 12: hello-clack 210 -> 391 ms at `size`, 476 -> 898 at the default
  level, most of it the sink and the ends over more bodies (the loops themselves 40 and 70).
- **In a long body the stores that pay move at once** (2026-12-30; `LONG`, 10,000 bytes). Each store is
  tried, the body written and shortened for it, which is as many times the body as it has such stores: CPU
  a byte 0.6 us in bodies of 3 to 10 KB, 4.8 in those of 10 to 30. In a long one `WasmLocalFlow.live` says
  which pay: of what an arm loads first nothing else reads the value (`readBeside`: behind the load, or
  where what stands in front of it leaves for or throws to). A round that makes the body no shorter is
  the last, so **no two of one round may be in each other's way** (`Entry.beside`): two values the frames
  take in the order of the stores, and one an arm loads between another store of the arm and that one's
  frame. The corpus at the default level, warm on a JVM, CPU / wall 22.6 / 18.7 -> 8.3 / 1.1 s, the bytes
  the same at both levels. Of every body at once instead, whole modules: spring-di 1 B larger at `size` and
  2 smaller at the default level, rest-controller's Worker 4 larger, the corpus at `size` 37 smaller; the
  CPU the same. Not made: what the shortenings come to depends on the order they run in, and a short body
  can have each tried. Nor the stores the loads alone do not show to pay: 39 B of the corpus.
- Not made, measured on hello-clack at `size` / the default level: the instructions behind the values both
  ways have in common, over a condition that only computes 185 / 1,637 B, over any 484 / 895; a local the
  condition assigns otherwise, 51 sites; `local.get X; ref.test T; if local.get X; ref.cast T` as a
  `br_on_cast_fail`, 1 to 2 B where the arm leaves or ends the body, some 1,300 at the default level; both
  arms one push as a `select`, 250 / 490; a second round, 3 to 44; a local every way out of a block stores,
  stored behind it, 4 / 404 (spring-di 48). A store under values the code between pushes: 135 B of
  spring-boot-webmvc's Worker.

Pins: `WasmFrameEndsTest#params` (each in a short and in a long body), `WasmTreeShakerCorpusTest`.

### The arms of a dispatch, a table of functions (`--optimize=size`)
`am.ik.wasm.WasmTabledArms.table`, in `shakeCore` at the size levels, behind
`WasmUntargetedBlocks` and `WasmKeyedCallees`: a `br_table` whose every arm leaves the function (a
`return`, a tail call, a trap) is `INDEX; return_call_indirect` through the module's one
table (`funcref`, an active element segment of function indices), slot `BASE + i` the
function of label `i`'s arm and the slot behind the labels the default's. An arm was a
block, its instructions and a label where a slot is a function index, and V8's baseline
tier compiled every arm of a dispatcher at its first call ([startup-image.md](startup-image.md),
"The first request").

- **The call's arguments**: where the ladder's blocks are bare, the function's own
  parameters, pushed in front of the index (behind it where the index writes one); where
  `WasmLadderArms` read the arms' first values once ("A ladder's arms"), the values its
  blocks hand in, as they stand, and the call's type the module's function type of those
  values and the dispatcher's results (none: left). The index past the labels is the
  default's slot (`select` over a scratch `i32` local), as `br_table` has it.
- **An arm is its callee** where it is the arguments handed on to a `return_call` of a
  function of the call's type; any other arm is a function appended to the module, the same
  code entry of two labels or two dispatchers one function. An appended arm pushes the
  handed values again unless it never reaches under what it pushes itself (but the last ones
  it begins by dropping); a local of the dispatcher is the argument a bare `local.get` in
  front of the blocks read it into (while the index does not write it), any other local the
  arm's own, which it must write, outside every block of its own, before it reads; a
  `return` goes where what is left is exactly the results.
- **The call the arms make themselves** (bare blocks; `ownCall`): where two arms or more
  but the default's push the same reads of locals and constants, nothing else, in front of
  a tail call of functions of one type, the call is that type over those pushes, whatever
  the dispatcher's own: such an arm is its callee's slot, any other a function of that
  type, the pushed values its parameters. The pushes go in front of the index unless it
  writes a local they read (or, where they read a global, calls or writes one). Of the
  dispatcher's own call and this one, the fewer bytes. The tables over class objects
  are these: `%own-annotation`'s holder calls, the constructor makers' and `%jdk-methods`'
  arms, `() -> eqref` callees of a dispatcher of the key.
- **The default's arm that no function of the call's type can be** (it reads the key: a
  segment of a table handing it on to the next) stays in the function behind the call,
  where no other label names it: `block TEST br_if 0 INDEX local.tee $i i32.const n
  i32.ge_u br_if 0 PUSHES local.get $i return_call_indirect end DEFAULT`. With holes it is
  declined, and so is one that is not the last arm and branches out of itself: it stood in more
  blocks (`WasmCodeModel.standAlone`).
- **A test in front of the index that goes to the default's arm** (`KeyDispatch`'s key that
  is no fixnum) answers the default's slot: `TEST; if (result i32) N else INDEX end`.
- **Declined**: an arm that goes on in its function (a `br` out, a fall into the next arm;
  the last may fall off the function's end where nothing is handed in), reads a local of
  the dispatcher it has no argument for, branches or catches to a label outside itself; a
  dispatch in a `try_table` (a tail call leaves its handlers); fewer than 8 labels; a
  dispatch whose slots would pass 20,000 in the module's table. So a dispatcher over
  function values is not this pass's: its wrong-count reports `br` to the assembly behind
  the cases ("The callees of function values, a table by funcId" is what takes it).
- **The gain's rule**: a dispatch is taken where it is fewer bytes through the table
  (counted as written: the site, a slot a label, each appended function's entry and type
  index); then the ones that grow by at most a sixth of their own bytes (`PAID_PART`), the
  least growth beside the bytes first, while what the first saved pays for them. The module
  is smaller, or as it was. With the same arms one (`WasmLadderArms`) a slot is its label
  and one or two bytes more, so a dispatch of callees grows by a hundredth; one whose arms
  are their own instructions by what a function is more than an arm. Boot's `%hash`, 330 of
  its 563 arms small bodies moved into it, grows by 1,130 B of 7,510 and is 92,936 B of
  machine code at the first `GET /` as a ladder, so the bound is what takes it: a 32nd to an
  eighth 3,850,094 B and 2,048,724 of machine code, a sixth 3,851,226 and 1,956,808, a fifth
  to a third 3,851,946-3,853,432 and no less machine code. The arms of a table over class
  objects that are the same but for the global they read (`%class-annotations%placed`'s,
  651 B of 3,751) stay. **None in a function that declares speed 0** (2027-01-02, `sized`), whose
  first call nothing hurries: `%jdk-methods`, 1,024 arms a function, was let grow by 1,992 of
  20,551 B and spring-di at size was 852,782 B for 843,975, the passes behind shortening a
  ladder by more than the functions its arms became. The first request of a fresh instance
  under node 24 is as it was: rest-controller's Worker 28.5 -> 28.6 ms, spring-boot-webmvc's
  59.5 -> 61.5, the least 21.9 -> 21.9 and 43.6 -> 43.0 (eight runs of 25 instances in turn).
- **Few passes read a module with a table**: `WasmKeyedFunctions` and `WasmTableParts`
  (below), `WasmLocalSink`, `WasmFrameEnds`, `WasmOperandParams`, `WasmLocalCoalesce`,
  `WasmLocalOrder`, `WasmFrameParams` and `WasmIndexOrder`, so these alone run behind this
  one. It writes what `wasm-tools` writes back (the round-trip oracle): table `70 01 n n`,
  segment `00 41 00 0b vec(funcidx)` behind the declarative one, `13 type 00`. A table
  `WasmKeyedCallees` made in front of it is the one the arms go on in, behind its slots
  (below: one table a module, 20,000 slots).
- **Engines**: 1.4-4.2 ns a dispatch dearer under Cranelift, nothing under V8's optimizing
  tier, half the time of a `br_table` of many arms under its baseline tier
  ([wasm-tail-calls.md](wasm-tail-calls.md), "Engines"), which is why it is the size
  levels' and why a dispatcher over function values would not take it at any other.

Measured 2026-12-22 on `b69d500d2` (raw / gzip -9): Boot's Worker 4,266,019 / 2,105,019
-> 4,263,301 / 2,103,322 (15 dispatchers, 1,036 functions appended, 3,959 slots: `%string`
11,103 -> 133 B, `%equals` 9,833 -> 141, `%hash` 7,404 -> 137, `%class-members%placed%rest`
2,352 -> 55, a serializer's dispatch 3,560 -> 1,306), its first `GET /` under node 24 3,201
functions, 357,321 B of body and 3,024,360 B of machine code -> 3,204, 326,452 and
2,653,792, its twelve answers the same; rest-controller's 1,858,482 / 915,548 -> 1,856,844
/ 914,661; hello-mvcfn `-Pspring`'s and hello-servlet's the same bytes (no dispatch pays).
On `fe67590ec`: Boot's Worker 4,266,174 / 2,105,042 -> 4,263,456 / 2,103,493 (its first
`GET /` 3,023,420 B of machine code -> 2,652,852), spring-boot-rest-client's 4,358,978 /
2,141,639 -> 4,356,065 / 2,140,120, rest-controller's 1,858,533 / 915,563 -> 1,856,895 /
915,766. **The packed bytes do not follow the raw ones**: they move either way by some
hundred bytes with the coder and the bytes around. rest-controller's four dispatchers and
1,638 B were 800 B of `gzip -9` less on `cba0e3744` (915,671 -> 914,871) and are 203 more
here, where zlib's level 9 says -423 and -420; spring-boot-rest-client's is -1,519 by
`gzip -9` and +362 by zlib, Boot's -1,549 and -158. In pieces (zlib 9, rest-controller's):
the four bodies 3,915 -> 794, the 164 arms appended 1,169, the element segment 1,707 ->
3,140 -- a slot's function index is what deflate packs least.
On `cba0e3744`, with the LZ4 decoder's literals ("The initial memory, packed": 17 B of every
LZ4-packed module): of 95 modules (the Java examples at the default
level and at size, size-report's programs and Workers, the closed Workers and components) 26
smaller, 69 the same bytes, none larger, raw 44,363,128 -> 44,356,838, gzip 16,234,017 ->
16,233,163 (nine rows' gzip 1-445 B larger: shiori at size 819,885 / 374,798 -> 818,787 /
374,809, spring-di at size -1,413 B, the ningle Workers -167 B); the ci-spec corpus as one
program at size 5,290,444 / 1,441,775 -> 5,288,534 / 1,442,306 (12 dispatchers), the
component at size 5,557,765 / 1,460,527 -> 5,555,179 / 1,461,324, the default level its 17 B.
The arms' own call, measured 2026-12-23 on `3e04cf0ab` (raw / gzip -9): Boot's Worker
3,991,630 / 2,044,102 -> 3,984,134 / 2,044,083 (`%own-annotation`'s four parts 7,084 B ->
193, the makers' dense segments 2,210 -> 49 each), its component 4,119,345 / 2,081,385 ->
4,111,849 / 2,081,677, spring-boot-rest-client's Worker 4,079,866 / 2,078,520 -> 4,070,769
/ 2,079,886, rest-controller's 1,813,072 / 905,203 -> 1,811,844 / 905,441, its component
1,877,552 / 926,981 -> 1,876,325 / 927,481, mvcfn `-Pspring`'s 1,594,629 / 788,406 ->
1,594,595 / 788,454; hello-mvcfn `-Pspring`'s Worker and component, hello-servlet's and
the three Lisp Workers the same bytes. **gzip grows where raw shrinks**: a dispatch's
labels and arms (`end`, `return_call`, the label's depth in order) are what deflate packs
best, a slot's function index what it packs least.
Pins: `WasmTabledArmsTest` (the parameters pushed and the values handed in, an arm's own
local, the values pushed again or dropped, the test in front of the index, a dispatch paid
for and one not, the least growth paid first, the arms' own call with no pushes and with a
parameter pushed, the
default's arm behind the call and a function of the callees' type, the declines),
`WasmTreeShakerCorpusTest` (the corpus at size validated and round-tripped).

### The constants of a dispatch's arms, a table by the key (`--optimize=size`)
`am.ik.wasm.WasmKeyedConstants.table`, in `shakeCore` at the size levels, in front of
`WasmLadderArms`: the arms of a `br_table` that are the same instructions but for one
`i32.const` are one arm reading it from the static data by the key (`local.get $i; call R`, a
reader a dispatch). `%own-annotation`, the constructor makers and `%class-uses` are these:
`i32.const K; return_call F`, K a layout's or a closure's number. Which arms are one:
`am.ik.wasm.WasmDispatchArms`, the next section's too.

- **In front of the pack**, which takes the tables with the rest, and of `WasmLadderArms`,
  which reads what the arms left begin with.
- **The room** is the static data's last block, behind the character tables
  ([wasm-linear-memory-layout.md](wasm-linear-memory-layout.md)): the compiler reserves two
  bytes a label of every table over keys it writes, 16 KiB at the most, before it knows which
  dispatches live. Unused room is zeros nobody writes, no byte of a packed module.
- **An entry is two bytes**: the constant, or its distance from the least one over the power
  of two they share (a layout's address: past 65,535, eight apart); four where two hold none.
  Boot's Worker (3,552,199 B before): 3,539,045; as distances from the entry in front, 3,538,833
  and a loop of 43 B that sums them at the start; four bytes always, 3,540,096.
- **A dispatch few of whose arms push a constant stays `WasmTabledArms`' whole**, which one with
  an arm reading the key is not: a tenth of its arms at the least (0 %: 3,539,347 B, 10 %:
  3,539,087, 20 %: 3,539,104, 35 %: 3,540,421, 50 %: 3,542,284).

### The functions of a dispatch's arms, a table by the key (`--optimize=size`)
`am.ik.wasm.WasmKeyedFunctions.table`, behind `WasmTabledArms`: of the dispatches still
branches, the arms that are the same instructions but for the function a `call`, a
`return_call` or a `ref.func` names are one arm naming it by the key through the module's
table: `local.get $i; i32.const B; i32.add; return_call_indirect T`, or `table.get 0;
ref.cast (ref T)` in the reference's place. `WasmTabledArms` declines a dispatch where the
default's arm reads the key and holes name it: `%jdk-methods`' parts, some 230 arms of 250
each, are these, and `%class-annotations%placed` (`ref.func X; return_call F`).

- **Its slots stand between another dispatch's**: a slot of a key of no such arm is read by
  nothing here, so each dispatch takes the distance that leaves the fewest free slots. Boot's
  Worker has 4,847 slots left of the 20,000 and 29 dispatches of 4,385 keys, a dispatch's up to
  1,700 apart: one behind the other 3,525,105 B, between each other 3,515,479 with 22 of them.
  A distance a kind of arms instead of a dispatch packs worse (18). The seven left are some
  2.2 KB. More slots are the callees' to free ("The callees of function values" below: 3,798
  functions in 10,225): their one key far from every other left to its ladder frees 3,696,
  spring-boot-rest-client's Worker -3,678 B, Boot's -463, each dispatcher's read of a slot some
  26 B longer for it. Not made: function values numbered without the dead ones free 6,400.
- The functions stay within `WasmInstanceRoom` ("Trap: an instance of 1 MiB"), checked by
  serving Boot's component at `size`.

### A table of labels in parts (`--optimize=size`)
`am.ik.wasm.WasmTableParts.cut`, behind both: a `br_table` over keys far apart is mostly the
default's label, a byte a key. It becomes a table a stretch of keys, tried one behind the other
(`block; local.get $i; i32.const A; i32.sub; br_table .. 0; end`), a stretch of one label a
comparison, the one that saves the most last and in no block; or, where most keys come to one
arm -- what the two passes above leave --, the parts beside that arm's label and `$i < n` for it.
A part must save eight bytes beyond its own.

The three, measured 2026-12-24 on `a6444a924`, each module a build of its example's
(raw / gzip -9):

| module | before | with the three |
| --- | --- | --- |
| spring-boot-webmvc's Worker | 3,556,046 / 1,962,529 | 3,521,841 / 1,959,720 |
| its start-up left to the module | 3,912,552 / 1,979,335 | 3,878,294 / 1,976,018 |
| its component | 3,670,125 / 1,998,718 | 3,636,012 / 1,996,629 |
| its component at `size` | 13,964,467 / 4,033,237 | 13,849,598 / 4,037,808 |
| spring-boot-rest-client's Worker | 3,631,028 / 1,997,680 | 3,593,993 / 1,995,691 |
| rest-controller's Worker | 1,632,123 / 868,866 | 1,612,978 / 867,474 |
| its component | 1,704,978 / 901,298 | 1,685,691 / 899,661 |
| rest-controller `-Pwebmvc`'s | 1,820,587 / 979,847 | 1,798,355 / 978,649 |
| mvcfn `-Pspring`'s Worker | 1,450,022 / 766,449 | 1,434,122 / 765,688 |
| hello-mvcfn `-Pspring`'s Worker | 702,992 / 409,831 | 696,231 / 409,965 |
| its component | 729,420 / 421,109 | 723,106 / 421,186 |
| hello-servlet's Worker | 188,518 / 87,211 | 187,998 / 87,277 |
| hello-clack's Worker | 677,812 / 279,631 | 674,351 / 278,509 |
| hello-ningle's | 1,356,708 / 530,443 | 1,353,053 / 528,966 |
| hello-tiny-routes' | 708,437 / 292,924 | 704,995 / 291,827 |

The three with the ladders' outermost arm, over 123 modules (the Workers and components with
their images left out too, the Java examples and size-report's programs at each level, the
ci-spec corpus): 77 smaller, 46 the same bytes, none larger, 158,335,122 -> 157,622,918 B; the
ci-spec corpus at `size` 3,918,250 -> 3,912,922, spring-di at `size` 1,374,044 -> 1,360,177.
On Boot's Worker in turn: the constants -13,154 B, the parts alone behind them -8,224, the
functions and the parts -23,566; hello-mvcfn `-Pspring`'s is the parts alone (-6,813), whose
tables over class objects are nine tenths default.
**The first request** (node 24, the thread's CPU of the first fetch, two processes started
together, the median of the differences): Boot's -10.9 ms of 277 (31 pairs), rest-controller's
-7.5 of 162 (61), spring-boot-rest-client's -1.1 of 289 (61), mvcfn `-Pspring`'s -1.4 of 212 (61),
hello-mvcfn `-Pspring`'s -2.6 of 85, hello-clack's -1.0 of 80, hello-servlet's -1.0 of 24 (21
each). hello-ningle's, whose start-up runs in the module: +2.0 and +1.5 of 200 (150 rounds twice,
the order the processes start in rotated), a copy of the module before beside it -0.2 and +0.9.
In a fixed order it had come out +5.4, +6.6 and +1.0 (21 to 81 pairs): a difference under some
5 ms needs the rotation and the copy. The machine code of a first request: Boot's 2,195,324 ->
2,077,904 B, rest-controller's 2,316,120 -> 2,077,108, hello-mvcfn `-Pspring`'s 1,409,800 ->
1,292,492. A key in the last of a table's parts passes 12 comparisons at the most.
Pins: `WasmKeyedConstantsTest`, `WasmKeyedFunctionsTest`, `WasmTablePartsTest`,
`WasmLispCompilerIntegrationTest#aSparseArityLadderDispatchesTheSame` (the numbers a dispatcher's
arms push in the data), `WasmTreeShakerCorpusTest`.

### The numbers of the function values (every level that drops dead code)
A function value's number -- field 0 of its closure, what a dispatcher selects by -- is its
funcId while the bodies are emitted (one counter over every defun, then every lambda the
compiler saw: 80,243 for Boot's Worker, some 3,800 of them left) and is given last, in
`WasmLispCompiler.narrowLadders`, which knows the values a kept function makes:
`WasmValueNumbers.of`, a permutation of the funcIds. Those values are 0, 1, .. (the functions with a
name, in the order "The names of the functions" below asks for, then the others by funcId), the
functions a report names a callee by
follow, then the rest, which nothing the module runs carries. The JVM and the interpreter number on
their own, and no program sees a number (`#<function NAME>`).

- **In front of the host imports' injection, the shake and `WasmKeyedCallees`**: the ladders are
  built again there as it is, and every pass behind reads final numbers.
- **Every place that holds a number**; a new one has to join, or a call reaches another function:
  - a constant of a body, written by `WasmValueNumbers.write` / `writePacked`: a closure
    (`WasmLambdaCompiler.emitClosureValue`), a shared `#'f` box
    (`WasmQuoteCompiler.compileSharedFunctionBox`), an async body's resume function
    (`WasmAsyncEmit`, packed with its state in one of two places), the shape in front of
    `_arity_chk` (`WasmApplyCompiler`, `WasmArityBundler`, `eval`'s `CountChecks`), what a reference to a
    function with a numbered cell pushes and the entry of one (`WasmFunctionCells.numbered`);
  - a body `numberValues` builds again: the ladders and their pages, `_arity_miss`, `_arity_message`,
    `_uc_frame_p`, `_funcref` (its array's length), `_lookup`, `_fun_name`;
  - data `numberValues` writes again: the names those two read (`_lookup`'s answer is all a value
    made by name at run time reads: `eval`, `symbol-function`);
  - the set `shakeCore`'s `valueDispatchers` hands `WasmKeyedCallees`, and the callees by number of
    each call by a number alone (`ByKey`).

  The start-up image holds its functions as forms, by their place among the makers.
- **A late constant** (`am.ik.wasm.WasmLateConstants`): an `i32.const` in a LEB a byte longer than
  it needs, which every pass reads as the value it says and no emitter writes otherwise.
  **Trap: a number counted from 0 is the address of a cell or of a string**, which the shake keeps
  for any body that could address it: numbers resolved to their short form in front of it kept the
  Workers' `__ronto_seed_random`. So `resolve` leaves them long, the shake's scan takes a long one
  for no address (`WasmSections.scanInstr`), and `shorten` follows the shake. A number known from
  the start is told so too (`writeNumber`), in two bytes more: by them `resolve` maps it to nothing.
- **A report's shape has sixteen bits for the number** (`ARITY_MAX_NAMED_FUNC_ID`): where the
  values and the functions a report names are more, the latter come first, and a name's place is no
  longer its function's number.
- **A vector of function values counts** (`am.ik.wasm.WasmCountedArrays`, the size levels, right
  behind `shorten`): an `array.new_fixed` over elements the same but for an integer one more each
  time is `i32.const FIRST; i32.const N; call F`, a function an element's shape, where that pays.
  The start-up image's makers are such vectors (`StartupImage.MAKER_CHUNK`; 1,022 closures in
  Boot's start function): of the Workers' gain below 5.4 KB on Boot, 1.6-1.8 KB on the smaller
  Spring ones. For it a vector of lambdas is built in runs of 256 at the size levels
  (`WasmArrayCompiler.FUNCTION_RUN`), of 16 elsewhere as any other: 1,000 lambdas in one
  `array.new_fixed` are 738 B less at the default level and 0.47 -> 0.74 s of `wasmtime compile`
  (at `size`, counted, 24,450 -> 15,906 B and 0.27 -> 0.04 s).
- **Measured and left out**: numbering first the values `WasmKeyedCallees` tables (their slots are
  one segment without a hole on Boot and rest-controller as they are), and the 64 most used values
  first, for constants of one byte (some 170 B on Boot).

Measured 2026-12-24 on `50d9f224a` (raw / `gzip -9 -n`; each the CLI's build of its pom's execution
or of its `build.sh`):

| module | before | numbered |
| --- | --- | --- |
| spring-boot-webmvc's Worker | 3,520,401 / 1,959,835 | 3,508,052 / 1,954,458 |
| its component | 3,640,598 / 2,001,781 | 3,627,514 / 1,997,449 |
| its component at `size` | 13,851,928 / 4,037,125 | 13,784,660 / 4,019,247 |
| its component at the default level | 24,703,919 / 4,950,101 | 24,683,549 / 4,939,686 |
| spring-boot-rest-client's Worker | 3,592,523 / 1,995,420 | 3,578,964 / 1,990,596 |
| rest-controller's Worker | 1,611,501 / 867,183 | 1,607,834 / 864,733 |
| its component | 1,685,162 / 899,707 | 1,681,395 / 898,644 |
| mvcfn `-Pspring`'s Worker | 1,432,624 / 765,413 | 1,429,262 / 764,178 |
| hello-mvcfn `-Pspring`'s Worker | 694,769 / 409,664 | 692,288 / 408,673 |
| its component | 721,835 / 421,277 | 719,546 / 420,228 |
| hello-servlet's Worker | 187,383 / 87,136 | 187,117 / 86,955 |
| hello-clack's Worker | 672,711 / 278,184 | 672,540 / 277,920 |
| hello-ningle's | 1,351,412 / 528,697 | 1,350,382 / 527,931 |
| hello-tiny-routes' | 703,285 / 291,280 | 703,116 / 291,183 |

Boot's Worker: code -15.4 KB (a number's constant three bytes less two or one), element section +3.0:
the keys' slots without holes leave room for more arms (12,645 functions in 19,756 slots -> 14,548 in
17,339). Its first `GET /` under node 24 compiles 3,183 functions, 405,737 B of body and 3,686,840 B
of machine code -> 3,185, 398,630 and 3,632,860, in the same CPU time (40 rounds in turn: -1.1 ms,
where a copy of the module before is +0.1). Each Worker and component answers its requests as
before. Of 95 modules (the Java examples at the default level and at `size`, size-report's
programs and Workers, the closed Workers and components) 71 are smaller, 24 the same bytes, none
larger: raw 40,752,722 -> 40,685,411, gzip 15,665,079 -> 15,642,607 (larger on four, whose raw module is
smaller: hello-mvcfn's closed Worker on `webmvc-fn-lite` +605 B, guestbook at `size` +217, yavi-member +195, mvcfn at
`size` +136). The ci-spec corpus as one program: 12,230,874 -> 12,223,222, at `size` 3,918,897 ->
3,914,125, its components 12,300,821 -> 12,290,385 and 4,175,007 -> 4,171,455, the same 10,496 lines.
With the ends, the null tests and the operands' order above in the same tree (`4e03fc0a3`; since then
above, "A store no path reads"): Boot's Worker 3,322,637 / 1,916,855, its component 3,441,288 / 1,958,016,
rest-controller's Worker 1,528,658 / 849,088, mvcfn `-Pspring`'s 1,358,463 / 749,708, hello-mvcfn
`-Pspring`'s 662,853 / 402,040; the 95 modules 39,136,673 / 15,459,501.
Pins: `WasmTreeShakerTest#aClosureWhoseEveryCreatorIsShakenTakesItsLadderArmAlong` (a program with
and without functions nothing reaches: the same bytes),
`#aFunctionValueWhoseNameNothingSpellsHasNoRegistryRow` (the names),
`#whatAnUnrelatedConstantEqualToABlobsBaseKeeps`, `WasmWriterEncodingTest#aLateConstantIsAByteLongerUntilItIsShortened`,
`WasmAritySpanTest#theUnbackedEvalIdIsNotIssuedPastTheNamedCeiling` (the order),
`WasmCountedArraysTest`, `WasmLispCompilerIntegrationTest#aSparseArityLadderDispatchesTheSame`.

### The names of the functions, one list (every level that drops dead code)
`_lookup` answers the number of the function a symbol's name reaches, `_fun_name` prints a number's
name. A module is emitted with rows of 12 bytes for each. Once its values are numbered
(`narrowLadders`), `WasmFunctionNames.least` tells the names left again, in the greater of the two
rooms and in the shape that makes the module least; the numbers go by it, and both bodies are built
for it.

- **`Runs`, from 48 names on, the two's counted apart**: one list, a byte a name. The names lie one
  behind the other, so the byte is the length and a name starts where the one before ends; a 0 byte
  and three more skip. A name's place is its function's number, but for the further names of a
  function (the built-in's a dispatcher answers): those are last, two bytes each in front of the list
  the step from the number before. The names no symbol reaches their functions by (a redefined
  function's, a built-in's a dispatcher shadows) are first, and `_lookup` starts behind them.
- **What a report names comes first of the rest**: numbered by address alone, hello-clack's 300 lay
  scattered over 1,388 numbers and `_arity_message`'s table took 609 B more; first, 49 less than by
  funcId.
- **`Words`, for fewer names where the data is packed by bytes or not at all**: a word a name for each
  of the two.
- **`Rows`, as emitted**: fewer names under the size levels' pack, the off level, a name of more than
  255 bytes, and the numbers of a module whose reports name more than their shape holds.
  **Trap: the Huffman stream is no measure of so few bytes** (the size moves with a few octets,
  "Huffman codes by block"): two random bytes of the image of `examples/java/http/Server.java`'s Worker
  move it by -30 to +38 B, where a row costs some 5. Words in the place of the rows moved a module by
  -86 to +43 B, a list by -143 to +47. So their data stays as it is, and the gain is the bodies', some
  15 B a module: `_lookup` answers the number, not its row's address, and `_fun_name` has no binary
  search.
- **Trap: what the table leaves of its room is cut in parts of 16 KiB** (`LONGEST_HOLE`) where the data
  is packed: the rooms are 24 B a function, and a hole of `DataPackSegments.CLUSTER_GAP` (64 KiB)
  parts the packed run (hello-ningle's Worker +17 KB).
- **Tried on hello-clack's Worker** (the image's Huffman stream / LZ4 / the table's own bytes): rows
  87,266 / 143,994 / 38,244, columns of 4 bytes a name 81,994 / 146,237, a list by address alone
  78,771 / 121,196 / 2,965 (what a report names first, 0.1 KB more), no table at all 78,104 /
  120,449.
- **Time**: a look-up walks the list. Among 680 names one takes 0.3 -> 0.6 us (wasmtime 51), a name
  no function has 2.1 -> 2.8; a `fib` through `eval` the same.

Measured 2026-12-24 on `102682547` (raw / `gzip -9 -n`), the rows of the two against this:

| module | rows | one list |
| --- | --- | --- |
| hello-ningle's Worker | 1,289,572 / 522,894 | 1,269,539 / 503,009 |
| hello-tiny-routes' over the full library | 841,698 / 351,537 | 830,677 / 340,401 |
| hello-tiny-routes' | 677,918 / 288,902 | 669,556 / 280,506 |
| hello-clack's | 649,240 / 275,879 | 641,254 / 267,844 |
| `examples/net/hello-clack.lisp`'s component, not packed (default level) | 2,012,285 / 407,066 | 1,972,318 / 388,014 |
| `examples/net/httpbin-ningle.lisp`'s | 4,808,629 / 788,006 | 4,714,956 / 747,477 |
| spring-boot-webmvc's Worker | 3,283,691 / 1,903,983 | 3,283,677 / 1,903,930 |
| its component | 3,393,785 / 1,941,861 | 3,393,771 / 1,941,851 |
| the ci-spec corpus of `b68c7398f` as one program | 11,334,332 / 1,971,090 | 11,214,297 / 1,893,455 |
| at `size` | 3,696,533 / 1,295,245 | 3,657,895 / 1,257,032 |
| the corpus of 95 | 38,894,967 / 15,365,135 | 38,755,430 / 15,227,153 |

Of the 95 modules 75 are smaller, 20 the same bytes, none larger (gzip larger on 16, by 1-6 B): the 13
Lisp Workers by 8.0-20.0 KB, the others by 15-133 B. The ci-spec corpus prints its 10,496 lines at both
levels and as components, and the Workers answer their requests, as before. Merged with `9753e3ba7`,
which builds a string once (`.kb/map-family.md`, "Size"), hello-clack's Worker is 641,254 -> 641,435,
`examples/java/http/Server.java`'s 165,993 -> 166,177, hello-servlet's 213,603 -> 213,789; with the pack's
encoder of `3d0f7b59a` hello-clack's is 639,070 / 265,467 (1,378,753 at the default level: the user page's
row).

**An internal function's name with one colon is in no row** (`.kb/symbol-runtime-api.md`, "A symbol has
one name"): hello-ningle's Worker held 1,607 such names (247 of a `(setf place)`
function), hello-clack's 411. `_intern_sym` is 62 bytes shorter for it in every module that has one (the
empty name and a name that starts with a quote are one arm, over a second copy of the string), and 72
longer where it answered the two-colon name. Measured 2026-12-24 on `255a0323f` (raw / `gzip -9 -n`):

| module | two names | one |
| --- | --- | --- |
| hello-ningle's Worker | 1,265,932 / 499,031 | 1,244,387 / 489,614 |
| hello-tiny-routes' | 667,833 / 278,593 | 664,443 / 276,616 |
| hello-clack's | 639,059 / 265,487 | 635,928 / 263,416 |
| httpbin's, without Clack | 126,690 / 55,987 | 126,628 / 55,963 |
| hello-servlet's | 212,965 / 100,574 | 212,903 / 100,546 |
| `examples/java/http/Server.java`'s | 165,532 / 78,537 | 165,470 / 78,514 |
| its component | 359,573 / 101,871 | 359,510 / 101,852 |
| hello-mvcfn's over the real Spring | 1,511,958 / 796,042 | 1,511,896 / 795,983 |
| a hello world at the off level | 288,913 / 74,742 | 288,909 / 74,749 |
| `examples/net/hello-clack.lisp`'s jar | 684,106 | 678,091 |
| a Clojure host's (`.kb/jvm-run-time-lowering.md`), `(eval '(defn ...))` | 18,304,815 | 16,583,229 |

A program with one internal function called by a built name is 1 byte less at the default level, 4 at
`size`; six cases of the ci-spec corpus, each a module of its own, are 1 to 488 less. Over `122845687`,
whose own changes are most of the difference to the table, hello-ningle's Worker is 1,229,591 / 490,639 ->
1,207,955 / 481,024 and hello-clack's 618,122 / 261,441 -> 614,988 / 259,480. Pins: `WasmFunctionNamesTest` and the program with a name
`HIDDEN` in `WasmLispCompilerIntegrationTest#optimizedModulesPrintExactlyWhatTheUnoptimizedOnesDo`.

**No table of class designators holds the other spelling of a name either** (`.kb/clos.md`, "A RUNTIME
class designator"; the test is `(eq x 'NAME)`, where a list of two asked `member`). Measured 2026-12-24
on `f9bb138b0` (raw / `gzip -9 -n`):

| module | functions alone | every symbol |
| --- | --- | --- |
| hello-ningle's Worker | 1,208,017 / 481,076 | 1,188,280 / 475,857 |
| hello-tiny-routes' | 642,993 / 272,091 | 634,096 / 270,054 |
| hello-clack's | 614,984 / 259,478 | 607,831 / 257,771 |
| hello-servlet's | 207,823 / 99,041 | 207,473 / 98,874 |
| `examples/java/http/Server.java`'s | 162,311 / 77,405 | 161,982 / 77,347 |
| spring-di's module at `size` | 1,226,906 / 654,016 | the same bytes |
| `examples/net/hello-clack.lisp`'s component | 1,893,867 / 375,862 | 1,877,648 / 374,546 |
| its jar | 678,026 | 668,850 |
| the 33 ci-spec cases about packages and names, each a module of its own | 11,129,957 | 11,115,345 |

Five of the 33 are larger: 89-90 bytes where the body is new, since the program takes a name as given
(`(intern s)`, `#'intern`, `#'find-symbol`) and holds a variable or a datum the name can mean, and 18
where it was there for a function. The JVM's classes of the 33 are 3,085 bytes less. On `15ad6052a`,
whose passes came in between, hello-ningle's Worker is 1,157,231 / 471,473 -> 1,137,411 / 467,025 and
hello-clack's 588,368 / 252,968 -> 581,329 / 251,079.

### The callees of function values, a table by funcId (`--optimize=size`)
`am.ik.wasm.WasmKeyedCallees.table`, in `shakeCore` at the size levels, in front of
`WasmTabledArms`. A per-arity dispatcher reads the closure's funcId, and
where the module's table holds a function of the dispatcher's own type under it, calls it
in front of what is left of its ladder: `block (result funcref) ENV ARGS SLOT table.get 0
br_on_cast_fail 0 func (ref T) return_call_ref T end drop`. A ladder held a label for
every function value in every dispatcher and an arm a callee (Boot's Worker: 31,220 labels
and 2,990 arms, 29 functions of 94,627 B), all compiled at the dispatcher's first call.

- **A slot** is the arm's callee where the arm hands the environment and the parameters
  on to a function of the dispatcher's type (`TYPE_CALLABLE_BASE + n` is both's), or a
  null in the environment's place to a callee that names its first parameter nowhere; any
  other arm that leaves the function is a function appended, the arm's instructions with
  the environment for local 0 (a body the single-call move put in the arm, a callee
  without its environment parameter, a callee of merged bodies with its constants). Not
  an arm that reads local 0 otherwise, the funcId's local, or a local the prologue wrote
  before the arm writes it: such an arm stays, selected by funcId. Where the blocks hand
  the environment and arguments in (`WasmLadderArms` read them once), an arm that leaves
  them under what it pushes itself is read as where the blocks are bare: a function made
  of each such arm was hello-tiny-routes' 346 functions and 3,956 B once its dispatchers'
  reports stopped writing local 0 ([error-handling.md](error-handling.md), "Applying a value
  that names no function").
- **One dispatcher a key, or a group.** A callee of a rest list or of optional parameters
  is an arm of several dispatchers, each binding the arguments its own way, so it is no
  slot of one's type. The arms of a dispatcher that are the same instructions up to the
  function they tail-call are a `Group`: that function is each key's slot, under a type of
  the group's own, and each dispatcher keeps one such arm for them all, chosen by
  `ref.test` of the type, whose call is a `return_call_indirect` of it. The groups' types
  are one recursion group -- a function type alone is every type of its structure, another
  dispatcher's among them, and so is a recursion group of one: a second member stands
  beside it. A function something but a call names, or that stands in a slot already,
  keeps its type. An arm that is none of a group's (its callee moved into it) is a function
  of the group's type appended, where that is fewer bytes.
- **Trap: a call of a group hands on what its arm pushed, not what lies under it.** An arm
  taking a value the blocks hand in, which the group's arm leaves under its own, cannot be
  such a function (`takesNoMore`): made one, it takes a value off an empty stack, an
  invalid module -- four of the Java examples at size, and no Worker, component or
  ci-spec program, so a change here is checked by `wasm-tools validate` over them all.
- **A call by a number alone** (`ByKey`: a call by name of a function with a numbered cell,
  [symbol-runtime-api.md](symbol-runtime-api.md), "A write through a computed name") is made through
  the slot too, in front of the value it makes for a dispatcher: by the type most of its numbers'
  functions are of. A group's is one whose functions take what the call passes and no environment,
  which a callee that is its number's own and reads its first parameter says for all of them (their
  arms push the same).
- **The keys a dispatcher is handed are the numbers of the values a kept function makes**
  (`NarrowedLadders.values`, from 0: "The numbers of the function values"): a key is its
  slot, and any other key would read an arm's.
- **What is left of a ladder** is selected again over the keys left -- a test a key, a
  table, or the two in two digits, the fewest bytes -- and an arm six keys or more of
  another dispatcher's type come to, a wrong count's report, is chosen by `ref.test` of
  the function the table holds. The spread dispatcher calls nothing through the table
  (its type is the arity-1 dispatcher's) and chooses its `_arity_chk` arms so.
- **Trap: one table, 20,000 slots** (`WasmTabledArms.MAX_SLOTS`). The pooling allocator
  `wasmtime serve` runs on refuses an instance with a second table (`defined tables count
  of 2 exceeds the per-instance limit of 1`) and a table of 20,001 elements (`-O
  pooling-allocator=y` on a module of one table: 20,000 passes; wasmtime 51, probed
  2026-12-22). So the arms of `WasmTabledArms` go on in this table behind the keys' slots
  (`i32.const BASE; i32.add` a dispatch), and a dispatch past the limit is declined there.
- **The slots**: the values' numbers, 12,000 at the most (`KEYED_SLOTS`), and the arms'
  behind them. A gap of a few slots holds a function no dispatcher calls.
- **The compiler plans the table** (`WasmKeyedCallees.fits` over the values a kept
  function makes): where it fits, a ladder
  past `DISPATCH_FLAT_MAX_CASES` is built as one body while at most 64 callees are left
  for it to select (`DISPATCH_TABLED_MAX_SELECTED`) -- the pass leaves a ladder in pages
  as it is. Where it does not fit, nothing differs from a module without the pass: Boot's
  component at `size` (some 29,000 function values, 422,933 B of dispatch in 222
  functions) and the ci-spec corpus as one program (ladders in pages) are the same bytes.
  A table for part of that component's keys has no room: the merge of operands names all but
  33 of the 22,018 functions its instance can hold by reference ("Trap: an instance of 1 MiB").
- **The module is smaller or as it was**: the pass returns its input where its output is
  not fewer bytes (a module of few function values; lambdas whose merged bodies are a
  constant and a call, a function each: 8,621 -> 9,083 B on a probe of 160).
- **Engines**: a call through a function value is dearer -- 33 M calls of closures of
  zero, one and two parameters, medians at load 45-70: wasmtime 51 3.36 -> 3.71 s, node
  24 2.41 -> 2.75, `--liftoff-only` 6.60 -> 7.68 --, some 10 ns a call under Cranelift
  and V8's optimizing tier and 30 under its baseline tier: the size levels' trade
  ([wasm-tail-calls.md](wasm-tail-calls.md), "Engines"). Six requests a round of Boot's
  Worker once optimized: 7.79-8.0 ms least either way.

Measured 2026-12-23 on `872e2e57b` (raw / gzip -9; each module the CLI's build of its
pom's execution or of its `build.sh`):

| module | before | with the table |
| --- | --- | --- |
| spring-boot-webmvc's Worker | 4,035,870 / 2,048,890 | 3,991,630 / 2,044,102 |
| its component | 4,163,293 / 2,085,497 | 4,119,345 / 2,081,385 |
| spring-boot-rest-client's Worker | 4,124,310 / 2,084,062 | 4,079,866 / 2,078,520 |
| rest-controller's Worker | 1,833,015 / 907,966 | 1,813,072 / 905,203 |
| its component | 1,897,597 / 930,010 | 1,877,552 / 926,981 |
| mvcfn `-Pspring`'s Worker | 1,613,108 / 792,935 | 1,594,629 / 788,406 |
| hello-mvcfn `-Pspring`'s Worker | 756,359 / 418,591 | 749,754 / 417,438 |
| its component | 783,304 / 429,197 | 775,621 / 428,304 |
| hello-servlet's Worker | 203,109 / 88,944 | 201,950 / 88,584 |
| hello-clack's Worker | 758,273 / 293,185 | 756,025 / 292,040 |
| hello-ningle's | 1,632,717 / 569,133 | 1,631,850 / 570,517 |
| hello-tiny-routes' | 791,999 / 307,173 | 789,185 / 304,790 |

Boot's Worker: 29 dispatch functions of 94,627 B -> 7 of 6,592 (the prologues and the
report assemblies, some 800 B a dispatcher), 3,979 slots in 24 segments (11.9 KB of
element section), 1,701 functions appended (27 KB of bodies that were arms); its first
`GET /` under node 24 3,152 functions, 330,880 B of body and 2,654,608 B of machine code
-> 3,164, 277,521 and 2,126,132 ([startup-image.md](startup-image.md), "The first
request"). Each Worker answers its requests as before (twelve, four, fifteen, three, three,
six a Lisp Worker), the components under `wasmtime serve` too. Of 95 modules (the Java
examples at the default level and at `size`, size-report's programs and Workers, the
closed Workers and components) 51 are smaller, 44 the same bytes, none larger: raw
44,273,152 -> 44,106,445, gzip 16,214,689 -> 16,172,042 (gzip larger on four rows:
hello-config's Worker +408 B, mvcfn at `size` +424, hello-ningle's +1,384, httpbin-ningle's
+1,956); shiori at `size` 818,649 -> 798,030, spring-di at `size` 1,536,504 -> 1,520,865.
**A Lisp Worker's dispatch is its variadic arms**: hello-clack's six dispatchers 76,280 ->
63,910 B of 756 KB, the rest the code of arms that link a rest list or push the markers
of optional parameters: one arm a shape since, and those of three arguments and more in
the spread dispatcher alone ("The spread dispatcher hands a short list to a per-arity
one"). Its dispatchers are first called as the instance starts: an
instance, its `_initialize` and a first `GET /` under node 24 compile 800 functions and
1,778,276 B of machine code -> 801 and 1,640,836 (on the merged tree, 758,113 -> 755,865 B).
**No callee keeps its environment parameter to be its own slot** (2026-12-23): the pass
retypes a callee only calls name, and the merges share the functions appended for the
others. Kept where at most N other calls push a null for it, five modules' sum (hello-clack,
hello-ningle, spring-di at `size`, hello-mvcfn, rest-controller) is -111,330 B at N = 4,
-112,151 at 2, -113,555 at 1, -117,977 at 0, and -118,328 with no such rule.
Pins: `WasmKeyedCalleesTest` (a callee's slot, a null for a parameter never read -- behind
values the blocks hand in, which the arm leaves where they are --, the functions appended,
an arm kept for a local the dispatcher wrote, the report chosen by type,
two dispatchers' arms the same but for their callee one by a type and an arm
taking what the blocks hand in left out), `WasmTabledArmsTest` (the arms behind a table's
slots, the 20,000), `WasmDispatchPagingTest#aLadderIsFlatUpToItsCaseBound` (one body beside 64 callees left
to select, the fit), `WasmLispCompilerIntegrationTest#aSparseArityLadderDispatchesTheSame`
(closures, defuns and lambdas of zero to two parameters called with zero to two
arguments at `size`, the default level's answers and reports).

### The component WRAPPER: adapter + WASI surface
The adapter and the `wasi:*` declarations follow the core through one chain, every step *observed*
rather than declared (`WasmComponentBuilder.fixedSurface`; its `Variant` is the block and the adapter
narrowed: the base's, or a served component's block and preview1 bridge): the core's surviving
`wasi_snapshot_preview1` imports become exactly the adapter's exports, the adapter is shaken
**including its own `"w"` imports**, the surviving `"w"` names select their entries in `W_MEMBERS`,
and `ComponentImportBlock.prune` cuts the import blob to the members those name -- functions and
types inside an interface, since 2026-11-25 (`.kb/wasi-component.md`, "The prune drops members").

- **The projection closure is transitive, and one WIT `use` can widen a program's world**:
  `wasi:filesystem/types` `use`s `wasi:clocks/system-clock`'s `instant` for `descriptor-stat` and
  `new-timestamp`, so a program that asks for a file's date keeps `wasi:clocks/system-clock`,
  exporting `instant` alone. **Do not read an interface's presence as evidence that the program
  calls it** (`anOptimizedComponentThatOpensAFileKeepsTheFilesystemSurface`).
- **Nothing downstream may hold a fixed index.** The block's instance indices, the first free
  component type and the shifts all come back from the prune -- a stale constant yields a component
  that *validates* while binding the wrong interface, which is why `ComponentImportBlock.Pruned`
  returns the maps, not the bytes alone.
- **The filesystem is droppable only because the adapter is split**: `fd_write` dispatches on a
  runtime fd, so `adapter.wat` factors the fd-polymorphic shims into
  `$fd_write_stdio`/`$fd_write_file` and `$fd_read_stdin`/`$fd_read_file`. **`path_open` is the only
  writer of the adapter's fd table**, so a core that does not import it can never present a file fd:
  the wrapper then retains `fd_write_stdio` UNDER THE NAME `fd_write` (`WasmExports.retain` renames)
  -- the one place the component reads an adapter export whose name differs from `adapter.wat`'s.
- **A narrow half must be no more PERMISSIVE than the wide one.** `$fd_write_stdio` answers fd 1
  and 2 and TRAPS otherwise; `$fd_read_stdin` traps on any fd but 0. A SOCKET fd (>= 200) reaches
  `fd_write` whenever a write form escapes `WasmSocketsRewrite`'s dispatch table (`format` is one);
  a guard-less narrow `fd_write` would write those bytes to STDERR and return success
  (`anOptimizedComponentFailsAsLoudlyAsAPlainOneOnAnFdItCannotServe`). **Rule for any future
  narrow/wide pair: the narrow one rejects what it does not implement.**
- **The blob grammar is decoded, not pattern-matched**: `ComponentImportBlock` throws on any byte it
  cannot classify. `ComponentImportBlockTest` checks two prunes byte-for-byte against `wasm-tools`
  output (an interface cut, a member cut) and runs the 8,191 sets of `wasi:filesystem/types`'
  functions back through the parser.
- **`--emit-wit` moves with it** (`WasmComponentBuilder.wasiMembers` is the same map); package
  order follows the world's first references, as `wasm-tools component wit` prints them.
- **A served component imports what its core module reaches** (2026-12-24): a handler that fetches
  nothing imports no `wasi:http/client`, one that reads no clock no `wasi:clocks`; the bridge names
  its imports from `W_MEMBERS` (`WitOracleE2eTest#serveComponentWitMatchesWasmToolsModuloTheRestoredUseClause`).
- **What the program itself binds is cut by member too** (`importedBy`, `Import.narrowedTo`): a
  function, a built-in, a drop the core no longer imports is in no instance type and is not lowered.
  "The program makes nothing of this import" is refused before that cut (`rejectUnusedUserImports`),
  so shaking never raises it.

**The last fixed costs.** **`wasi:cli/stderr`, 185 B**: fd 2 is the RESERVED `*error-output*`
handle (`StreamDesignators.STANDARD_ERROR_HANDLE` alone), so "can this program present fd 2" is a
question about the SOURCE -- `WasmLispCompiler` answers it (`programUsesSymbol` over
`*ERROR-OUTPUT*` / `WARN` / `%WARN`, plus `--dynamic`) and hands it over as
`WasmComponentBuilder.Narrowing`; a third `fd_write`, `$fd_write_stdout` (fd 1 only), serves the
rest, and a program with `path_open` keeps the WIDE one and therefore stderr. *This depends on a
list being complete* (`.kb/standard-output-redirect.md`), and **a producer the compiler INJECTS
cannot join a scan of the user's text** -- the EH-mode landing pad (`WasmUncaughtReportCompiler`)
contributes its own emission fact (`emittedFor(ehMode)`, OR-ed into `reachesStandardError`), or
`--component --optimize` prunes the interface out from under the uncaught-condition report. The pad
counts only while the finished core still has a tag section (`WasmSections.hasTags`): no throw
reaches a module without one, and the shaker has dropped its handlers by then. A Java `main` that
throws nothing imported the interface for it until 2026-12-30 (hello_world 1,299 -> 1,137 B). Pinned
by `anOptimizedComponentWithAnUncaughtReportLandingPadKeepsTheStderrSurface`,
`anOptimizedComponentStillReportsAnUncaughtConditionOfItsEntryAndOfAnExport`.
**The shared `cabi_realloc`, 142 B**, is kept only when a canonical option references it
(`WMember.realloc()` is set only by the `lowerRealloc`/`builtinRealloc` factories, so it cannot
drift). **The floor**: the synchronous
`stream.write`/`future.read` built-ins sit behind `component-model-more-async-builtins`, not
default-on, while **rontolisp's contract is that a component runs with ZERO flags** -- so the
adapter's stream/future/waitable trio (~279 B) stays; when that gate opens, drop it from
`adapter.wat` and the async keyword from those two canons. The names all of this is wired by cost
next to nothing: `.kb/wasi-component.md`, "The names the core modules are wired by".

**Decoder correctness** rests on the backend emitting (a) no `call_indirect`/element segments --
first-class calls go through dispatch functions with direct `call` -- and (b) a finite, enumerated
opcode set (`0xFB` GC ops, `0xFD` SIMD via `skipSimd`, `0xFC` saturating truncations, and
`block (result …)` blocktypes including the ONE-BYTE `eqref` spelling,
`.kb/wasm-shortest-encoding.md`). An unknown opcode throws rather than emit a corrupt module.

**Why renumbering the core is invisible to the wrapper**: every linkage is by NAME. The wrapper
reaches in only through `alias core func (instance N) "name"` (`ComponentWriter.aliasCoreFunc`), and
everything it names is a core EXPORT, hence already a shaker root; what it supplies is what the core
still imports. The memory import is kept verbatim with every other non-function import.
**An export nothing aliases is a root for nothing**: a served core exported `run` and
`__ronto_alloc`, a `--no-gc` component's `__ronto_alloc*`; component mode exports what the wrapper
names and no more.

### A body a pass leaves alone
A pass reads a body inside `WasmBodyRefusal.attempt`, the one catch of `am.ik.wasm`
(`WasmBodyRefusalTest`):

- **Only a `WasmBodyRefusal` leaves the body as it was in silence**: an instruction or a type the
  decoder does not read. A finished module has one or two such bodies, what unpacks its data
  (`array.new_data`, `memory.init`); 578 compiles refuse nothing else and end in no defect (2026-12-31:
  the examples at size and default, the size report, the ci-spec and java-spec programs, the three Java
  Workers at size).
- **Any other throw is a defect of the pass**: an `AssertionError` that ends the compile where
  assertions are on -- the tests in process, the exec jar the examples' tests run --, a longer body where
  they are off (`java -jar`, the native binary). `Instr.named()` and `WasmLocalFlow` throw one for an
  instruction the decoder learnt and they do not list.
- A body nested past `WasmBodyTree.MAX_DEPTH` (one of `spring-boot-webmvc`'s Worker is) is no tree, null,
  and no refusal: a `requireNonNull` of it in an attempt is a defect.
- **A whole-module pass answers the module it was given where it throws.** `WasmLispCompiler.shakeCore`
  wraps every pass from one module to the next in `WasmBodyRefusal.attempt` with the input module as what
  stands for it (`pass`), so a defect anywhere in a pass -- including the rewriting behind a body read
  (`WasmFieldsOnce`, `WasmValuesOnce`, `WasmMissLandings`, `WasmDeadEnds`, `WasmLocalOrder`, `WasmPeephole`,
  `WasmBoxedReads`) and the frame shortening inside `WasmFrameParams.enter` and `WasmCallSites.absorb` --
  leaves the longer module where assertions are off and fails with `AssertionError` where they are on. The
  passes that decide over the whole module (`WasmCallSites`, `WasmUnusedParams`, `WasmConstantParams`,
  `WasmOperandParams`) are wrapped there too and answer what they would have for no change (no remap, the
  same whole-function set), since a body left alone would not fit its callers. The wrapper reads no state
  the pass owns: a module's bytes are never written in place, the arrays and predicates a pass is handed
  are read only, and the remap, the `funcNames` map and the runtime predicate are updated by the caller
  only after the pass answers.
- **Not wrapped in `shakeCore`: the shaker (`WasmTreeShaker.shakeWithRemap`) and the renumbering
  (`WasmIndexOrder.reorder`).** A reachability shake or index order gone wrong would emit a wrong module,
  and the shaker's remap is what every later `finished(...)` claim reads, so failing the compile is the
  safer outcome. (`WasmOutliner`'s internal `WasmIndexOrder.reorder` runs inside its wrapper, which
  discards the whole pass's answer.)
- `WasmBodyRefusalTest` pins a defect's `AssertionError` where assertions are on, and with assertions off
  the module given back byte for byte and executable.
- 500 compiles (2026-12-31) -- the examples at size and default (221 each), the size report (55) and
  the three Java Workers -- are byte-identical with the wrapper and without it; the three Java Workers
  are 3,299,506 / 3,907,071 / 8,557,187 B at size. Interleaved zlib compiles at size and default take the
  same CPU time (under the same machine load).

### What the passes cost on a large module
The ci-spec corpus (17,573 functions) at the default level by the native binary, 4 processors,
`-Xmx2g`, marks around the steps of `shakeCore`, 2026-12-30 beside other work (15,135,552 -> 5,070,014 B,
109 CPU s of the run's 203, the collector's not counted):

| step | CPU s | bytes |
| --- | ---: | ---: |
| what every call of a function does (`WasmCallSites`) | 23.2 | 148,886 |
| the runs of the cold code and of the misses (`WasmOutliner`) | 19.5 | 2,281,909 |
| the type tests' fold (`WasmRefTypeFolder`), one thread: [wasm-ref-type-fold.md](wasm-ref-type-fold.md) | 16.9 | 1,067,780 |
| a value a frame takes (`WasmFrameParams`) | 9.9 | 123,954 |
| the ends of the frames, both times (`WasmFrameEnds`) | 9.9 | 352,104 |
| what is computed once (`WasmValuesOnce`, `WasmFieldsOnce`) | 4.9 | 614,655 |
| the other 30 steps, 2.5 at the most | 24.4 | 5,476,250 |

- **A pass's work grows with a body, not with its square**: the corpus has bodies past 30 KB. What did
  not was work done again for each of a body's stores or frames: the stores a frame takes ("A value a
  frame takes"), and the ends of an `if` that leaves, whose arm and all behind it were copied in front of
  the first test (`WasmFrameEnds.leavingTail`). CPU a byte by the size of the body tells: from 300 B to
  past 30 KB it now stays within 2.4 times for each of these passes.
- **A thread takes eight functions at a time** (`WasmParallel.forEach`), whichever thread is free: a
  program's long functions stand together, and of eight contiguous ranges the one that held them took
  most of a step's wall (`WasmParallelTest#aThreadThatIsDoneTakesTheItemsBehindALongOne`). What gathers
  in the order of the functions has a range each (`forRanges`).
- **On a JVM a step starts with one thread and takes another every 50 ms, up to 8** (`WasmParallel`, 2027-01-01).
  Code that is not compiled yet counts its branches in one place for all threads: eight at once over cold passes cost
  four times one thread's CPU for a fifth of its time (the 30 passes of spring-di's default level in a fresh JVM: one
  thread 24.0 s own, 24.5 by the clock; eight 89.3 and 19.9; one more every 50 ms 47 to 53 and 17.5 to 18.7). With
  C1 alone, which counts nothing, one and eight are 37.5 and 42.6. A native image has no such counters and starts all
  eight at once. Whole compiles of spring-di in turn, user s: 596, 581, 505 -> 497, 481, 449.
- **A pass that walks a module until nothing changes keeps a worklist** (2027-01-01): `WasmDeadEnds.never` (what never
  returns) walked every function a round. With that, `WasmLocalFlow.unset` asked only for the locals whose first
  access could be a read, `WasmBoxedReads` its cheapest question first, `WasmRawIntegers`'s worklists and the threads
  above, spring-di's default compile (load 35 to 77 of 64 threads, in turn, the same bytes): the passes' own 101 -> 61
  s, the process while they ran 243 -> 188, the whole compile's user 518, 518, 459, 518 -> 440, 401, 421, 507.
- **Kept though dear for what it saves**: what every call of a function does, 6.4 KB a CPU second where a
  value a frame takes saves 12.5, the ends of the frames 36, the outliner 117 and what is computed once
  126. The module's bytes come before the compile's time.

## What an external optimizer still finds, and what it is made of

**Measure what the emitter emits, not what an optimizer can recover from it** -- one of three ways
"smaller" splits into numbers that do not move together ([size-measurement.md](size-measurement.md)
names the other two). A binaryen residue is context, never a target, in both directions: a lowering
change (the `car`/`cdr` one, hello-clack 916,587 -> 815,414 bytes) walks straight past it -- binaryen
found the SAME residue before and after -- so a residue is not a ceiling; and a residue near zero
is not "nothing left to win" -- a reactor within bytes of `-Oz` still carried a literal string
walked out of linear memory into a GC array and back, which no optimizer sees as a round trip, and
removing it at the emitter ([[wasm-import]] "A literal `:string` argument does not round-trip")
made it smaller with no optimizer than `-Oz` had reached. The residue tables say WHERE to look,
nothing more; the census names a site, and the shape is only known once the site is read.

`wasm-opt` (binaryen 130/132) is a PROBE over the shaken output, never a build step (the core
libraries take no external dependency). Two traps when reading it:

- **Binaryen's writer is not rontolisp's**: the module re-encoded with NO passes grows by kilobytes
  on the large modules, so every single-pass number must be corrected for that tax.
- **`inlining-optimizing` is not the inliner**: it re-runs the whole function pipeline over nearly
  every function, so alone it dominates the residue. With `-Oz --skip-pass=inlining
  --skip-pass=inlining-optimizing` the residue is largely intact on the large modules; only on the
  small ones is inlining the enabler (of `heap2local`).

The residue is local plumbing and lowering shapes, not functions (`coalesce-locals`,
`simplify-locals-nostructure`, `merge-similar-functions`, `local-cse` dominate). The census shapes are the
sections above plus `.kb/cons-access-runtime.md` and `.kb/lambda-lists.md`. "A boxed variable built
empty then `struct.set`" is not a shape: those are closures with a null environment,
`(cons x nil)` and the `labels` case that needs the cell first.

## The funcall-dispatch gate (what makes `--optimize` reach library code)
**A function gets an arity-dispatch case only when the program can actually reach it as a function
VALUE (source 1) or through a NAME a run-time designator can carry (source 2), and a `_lookup`
registry row only in the second case.** Without this the shakers are nearly inert on any program
that loads a library: the ladders `call` every registered function. The dispatch set
(`valueFuncIds` plus the rows) and the rows (`Wasm/JvmLispCompiler.registryFuncIds`) are **computed
together so they cannot drift**: a row whose funcId had no case would resolve and then fall through
to the ladder's default arm.

**Source 1, `Ctx.valueFuncIds`** -- the funcIds Pass 2 actually materialized as a closure. Collected
DURING emission, not from a pre-scan: a `#'identity` a macro synthesizes in Pass 2 is invisible to
any source scan. A context that does not inherit the field loses every closure it makes;
`Ctx.builder(proto)` inherits every field (`CtxBuilderSeedTest`,
[wasm-function-body-size.md](wasm-function-body-size.md), "A chunk context inherits every
module-wide field by construction").

**Source 2, the names a runtime SYMBOL designator can resolve** -- the registry's rows; a function
VALUE carries its funcId to the ladder and never passes `_lookup` ("A registry row is a name, not a
value" below). `_lookup` matches interned offsets (WASM) / string constants (JVM), so a row is
reachable only when the program already put that exact name there for another reason. The probe set
is **`Ctx.spelledLiterals`** -- every spelling Pass 2 emits as a runtime VALUE
(`Wasm/JvmEmitHelper.compileStringLiteral`), not the whole string table / constant pool, which
would arm rows for slot names and layout tables.

- **Eight spellings** are tried: canonical; the one with the other number of colons, which a run-time
  intern answers by the canonical name; the bare member name after
  the last colon; the FRAMED string-literal spelling of each of the three (`"NAME"`,
  quotes included -- clack's handler discovery spells `"RUN"`, not `RUN`); and the two package-less
  SYMBOL spellings whose name is the member, `:member` and `#:member`. **The eight live in
  `compiler.DesignatorSpellings`**, not once per backend -- a spelling added to one and not the
  other is precisely the "resolves on the JVM, not on WASM" divergence. `of(name, symbolBuilders)`
  is the probe order, `anySpelled` the decision, `matched` the report (`DesignatorSpellingsTest`).
- **A literal the compiler SYNTHESIZES as pure result data is exempted through `%unspelled-quote`**
  (`LispNames.UNSPELLED_QUOTE`): compiles exactly like `quote` but records nothing (grep it for the
  emitters; a user-written `slot-value`'s name keeps the plain quote). This is the symbol half of
  **no generated literal may spell a defun name exactly**. Every walker that skips
  quoted data must skip it too (`LispNames.isQuote`, or `case QUOTE, UNSPELLED_QUOTE`): read as a
  call, its datum is a variable reference, and inside a lambda `FreeVarAnalyzer` fails with
  `Cannot find variable for closure`. Consequence: `(funcall (cell-error-name e) ...)` /
  `(funcall (type-of x) ...)` stop resolving like any forged name, loudly; `--dynamic` restores them.
  A `defstruct` accessor's report text rides in it too (`(%unspelled-quote "PT-X")`, the backends
  take a string datum): as a plain string it spelled the accessor's own name, so with a symbol
  builder live every accessor kept its row, ladder case, body and name -- spring-di's 5,644 rows,
  every Java class's slot accessors (2026-12-07: Preview 1 6,490,342 -> 5,951,220 B, `--optimize=size`
  5,525,117 -> 4,986,438, the component 6,473,367 -> 5,930,931, the JVM jar 3,715,955 -> 3,223,249;
  the servlet / WebMvc.fn / session Workers -74 to -94 KB; size-report's other rows and the
  ci-spec corpus's modules, which read with `eval`, unchanged).
- **A package walk's spellings count as spelled** (`RuntimeNameProducers.packageWalkSpellings`):
  the baked package table carries each universe a walk may read as one packed string that `%split-packed`
  decodes and `intern`s at run time (`do-symbols`, `apropos-list`, ...), so a program defining that decoder
  holds every packed spelling and its member name; otherwise a walk symbol naming a defun nothing
  else spelled is undefined on the compiled backends only. `mayReachTrig` reads the same set. Pin:
  `PackageWalkDesignatorFixture` (interpreter, JVM, P1, component). What it costs wasm: a program that
  keeps a function taking a symbol out of the table and one call a symbol may arrive at (next section)
  holds every function of `cl`, 125 KB raw -- where a walk may read `cl`'s row, not where every walk
  names another package (`.kb/packages.md`, "Runtime tier").
- **A gensym's prefix is no spelling**: neither backend emits the `"#:G"` prefix through
  `compileStringLiteral` (with a builder present the `#:member` probe would arm any defun named `G`).
- **The five widened spellings apply only while the program contains a symbol BUILDER at all** --
  `RuntimeNameProducers.anySymbolBuilder`: `intern`, `find-symbol`, `make-symbol`,
  `uiop:symbol-call`. `make-symbol` is the safe over-approximation (its product can never match a
  row on WASM, but the JVM registry compares string VALUES). One of the compiler's own emissions
  is shape-exempt, provably unable to produce a FUNCTION designator: `(intern X :keyword)`.
- Pins: `widenedProbesApplyOnlyWithASymbolBuilderPresent`,
  `aKeywordPackageInternDoesNotWidenTheProbes`, `aFramedSpellingWithoutABuilderDoesNotHoldARow`,
  `aCompilerInternedTableNameDoesNotArmTheDispatchGate`,
  `aGeneratedReaderBodySlotNameDoesNotArmTheDispatchGate` and their `JvmDeadMethodEliminationTest` twins.
  Debug: `-Drontolisp.debug.dispatchgate=true` prints `name-armed <defun> by <spelling>` and names
  the operator that turned the gate off.

**The gate turns itself off** under `--dynamic` and, for every function a program can know ("A name no
program is told of" below), whenever
`compiler/RuntimeNameProducers.anyNameResolvable` holds -- the program contains a DATA EVALUATOR
(`eval`/`read`/`read-from-string`/`load`, or the injected `~/name/` renderer arm
`FormatRenderer.FUNCTION_DESIGNATOR`). That class is shared by both backends on purpose. On wasm it
does so only while the registry is live (next section) and the linked module keeps an evaluator ("A
name made of data lives while a kept function makes it"); the JVM's `_lookup` is live wherever a
dispatcher is, and an evaluator counts wherever it is written. **Without the data-evaluator bail the gate is not sound, and the failure is a trap
rather than a diagnosis** -- the clack path this exists for (`clackup` -> `find-handler` ->
`find-package-or-load` -> `(find-symbol "RUN" pkg)` -> `apply`) resolves through the framed-string
probe.

**The symbol BUILDERS do not bail.** Sound against the probes: a symbol a builder produces is built
FROM A STRING, and any string the program holds is a compile-time constant the widened probes
already read. What escapes them is a name assembled out of COMPUTED pieces -- `LibraryDefunPruner`'s
carve-out (the ordinary undefined-function error; `--dynamic` restores late binding). Judging the
`intern` ARGUMENT shape instead was REJECTED: it shrank nothing and broke ci-spec
`intern-into-a-literal-package` (the two-argument lowering folds the literal into the qualified
symbol before either probe sees it). Tests:
`internDoesNotHoldTheFuncallDispatchGateOpen`, `internDoesNotHoldTheDispatchGateOpen`,
`keywordInternStaysInternedInAGateShakenModule`, `componentCoreIsTreeShakenUnderOptimize`,
`optimizedServeComponentStillServesUnderWasmtimeServe`,
`FormatRendererTest.theFunctionDesignatorArmIsInjectedOnlyForAProgramThatSpellsTheDirective`.

### A name keeps a wasm function only while a symbol can arrive at a call
A symbol reaches a ladder through `_lookup` alone, so where none arrives the registry is a stub and
no name holds a case, whatever names a run can produce. `WasmDesignatorFlow` answers it for the
module as a whole, from what Pass 2 tells it as it emits: what a variable is bound and assigned to,
what a direct call passes, what each call through a function value calls. A `#'name`, a `lambda`, nil,
a number or a string is no symbol.

- **Told or anything.** A quoted name (a keyword too: `(defun :k ..)` is legal), a list element, a
  slot, a special, a call's value and a variable nothing was told of may be a symbol. New emission
  owes: a binder `Ctx.allocLocal(name, value)` or `bindLocal`; a read of a lexical's value `reads`;
  a direct call of a compiled function `calls` / `callsWithRest` / `callsWithAnything`; a runtime
  body calling one by index `isCalledWithAnything`; a site that calls a function value `dispatches`,
  one that calls `_apply` `applies` too. A missing one traps (`undefined-function` or `unreachable`)
  -- the last answers nil, out of `_apply`'s stub -- it does not grow.
- **Only what runs counts.** Sites and calls count in functions the top level, the host or a made
  value reaches; the injected wrapper catalog is told of like the program, so counting all of it
  kept every registry live through `REDUCE` and `SORT`.
- **A quoted symbol brings its own function alone** (`Arrival.QUOTED`): where no other arrives, the
  registry answers the names the program spells and none that a run makes of data.
- **A parameter holds what the running calls pass**, anything once its function is a made value. So
  `(funcall #'find-if 'evenp l)` and `(apply #'find-if (list 'f l))` resolve (they trapped while
  injected bodies were left out).
- **A keyword argument is followed through `%ll-key-cell` over the generated rest list alone**
  (`LambdaLists.isGeneratedRest`): a `&rest` list the program names can be written, by a default form
  or before a `destructuring-bind`, ahead of the scan.
- **`(the function x)` promises nothing** (`the` checks nothing). The runtime's own Lisp says what
  it knows with two internal types, which change no output: `(the rontolisp::%function f)` where a
  closure the runtime made or a value under `functionp` is called (a synonym stream's reader, a
  restart's invoker, a condition's and `format`'s function control), and `(the
  rontolisp::%function-designator f)` where `handler-bind` stores what `%run-handlers` calls: the
  arrival is told of where the value is stored. A second place storing into `%handler-clusters%`
  owes the same. So does a place storing a function in a readtable entry (`set-macro-character`,
  `set-dispatch-macro-character`): the readtable reader calls it as a `%function`, and the prelude's
  `get-macro-character` and `get-dispatch-macro-character` hand it back (`answersKept`, by the
  internal their bodies name: a program may define either name itself).
- A SYMBOL format-control of a condition is no report on every backend (it was called;
  `%format-condition` tests `functionp`): CLHS allows a string or a function, and `format` prints one.
- **A local function's parameter (`labels`, `flet`, a `lambda` a `let` binds) holds what its calls
  pass while its variable is only called**, anything otherwise. Two counts say so, and each sees what
  the other cannot. The binder's, over the `let`'s body (`LetBoundDesignators.onlyCalledLambdas`,
  shape-blind, the body's own `declare` apart), sees the value of an assignment and a slot read in
  place; the emission's, `reads` against the calls told of with what they pass, a binding written
  like a call, `(let ((funcall f)) ..)`. Every binding of the name in the function has to be such a
  one, and every value made of the `lambda` has to come to such a variable. An async function's
  parameters, and those of a `lambda` handed on as an argument, stay anything.
- **A name boxed as a function value keeps the registry live by itself**
  (`LispMacroExpander.usesRuntimeFunctionBox`): a computed `symbol-function` or `fdefinition`, and a
  `coerce` to `function` or to a COMPUTED type. A compound literal naming a collection, `(coerce x
  '(vector (unsigned-byte 8)))`, is not one: beside a `read` it cost a program 167,774 / 57,663 B
  for 34,261 / 15,170.

Raw / `gzip -9`, Preview 1, 2026-12-25:

| program | before | after |
| --- | --- | --- |
| the reader alone | 30,419 / 13,538 | the same bytes |
| `(mapcar (lambda ..) (read-from-string ..))` | 151,418 / 50,446 | 30,822 / 13,732 |
| `sort` `:key`, `reduce`, `find-if` of literal functions over the read data | 152,252 / 50,775 | 36,202 / 15,793 |
| the same `mapcar` in a program with a `make-package` | 204,273 / 78,356 | 82,765 / 42,662 |
| `defstruct` over the read data | 153,494 / 51,358 | 46,779 / 19,004 |
| a hash table of the read data, `maphash` | 159,542 / 53,589 | 38,781 / 16,959 |
| the forms of a file, sorted by `:key #'second` | 189,174 / 63,086 | 66,444 / 25,999 |
| `handler-bind` and `handler-case` around the read | 206,725 / 69,535 | 68,707 / 26,529 |
| the report of a condition `(apply #'error fmt args)` makes of it | 368,763 / 96,286 | 144,248 / 49,007 |
| `examples/browser/hiragana/infer.lisp` | 335,535 / 101,386 | 173,087 / 56,994 |
| the same with `--no-wasi` | 288,668 / 88,536 | 36,258 / 15,466 |
| a calculator taking its operators out of an alist: a symbol may arrive | 230,902 / 59,695 | the same bytes |

What following a local function's parameters is worth, by itself:

| program | anything | followed |
| --- | --- | --- |
| a `labels` walker handed a `lambda` over the read data | 149,063 / 51,720 | 30,270 / 13,613 |
| `examples/llm/llm.lisp` (`(lambda (f) .. (funcall f ..))` in its three loaders) | 827,354 / 211,213 | 590,483 / 156,799 |
| the same with `--simd` | 814,448 / 208,123 | 576,348 / 153,740 |
| the same with `--component` | 845,633 / 220,628 | 613,005 / 168,082 |
| the same with `--optimize=size` | 298,122 / 132,422 | 222,810 / 101,903 |

What following a readtable's macro functions is worth (2027-01-02), each beside one
`read-from-string`:

| program | anything | followed |
| --- | --- | --- |
| a `lambda` under `set-macro-character` | 249,193 / 83,375 | 97,939 / 42,743 |
| a quoted name there | 252,867 / 84,580 | 101,552 / 44,111 |
| functions copied from one readtable to another, one called by the program | 252,057 / 84,669 | 102,118 / 44,959 |
| `(setf readtable-case)` alone | 248,198 / 83,078 | 97,174 / 42,304 |
| names read at run time there | 254,524 / 84,999 | the same bytes |

Of the 555 ci-spec cases that read, evaluate, load or resolve a name, six shrink (1.6 to 160 KB), 548 are
byte-identical and one grows by 3 B (one function less, its data packs 6 B worse).

Byte-identical with it: 192 of the ci-spec's cases (one in eight, and each that reads or evaluates
data and has a local function), hello-clack, hello-ningle, both httpbins, hello-servlet, the Java
`HttpServer` Worker, the size-report's zlib and spring-di `--optimize=size`. The binder's walk is 20
ms of `llm.lisp`'s compile and 42 ms of spring-di's 74 s.

512 of the ci-spec's cases, each compiled alone, 2026-12-25: no name keeps a function in 425, 93
smaller, 32.87 -> 29.87 MB in all, the output of every module whose bytes moved the same. Four are
larger: three by 1 B, the data pack's over a pool of other names, and `alist-operations` by 1,912,
which reads and makes `#'rassoc` a value: its `:test` may be handed a symbol, which trapped.

The three clack Workers, hello-mvcfn-spring and rest-controller keep a call a symbol can come to
(`(funcall (intern "RUN" pkg))`, a functional interface's call) and moved by 0 to -1 B raw, -10 to
+6 `gzip -9`; spring-di `--optimize=size` and the size-report's small programs are byte-identical.
JVM class files are byte-identical but for `%format-condition` (+54 B).
Debug: `-Drontolisp.debug.dispatchgate=true` prints each call a symbol may arrive at with the
variable it comes through. Pins: `PackageWalkDesignatorFixture.ARRIVALS` (a program per way, on the
interpreter, the JVM and P1), `WasmTreeShakerTest#internDoesNotHoldTheFuncallDispatchGateOpen` (the
sizes), `aConditionCarryingRenderedTextReportsItOnce` in the three backend suites (the controls).

### A designator the compiler can READ never enters `valueFuncIds`
`Wasm/JvmDesignatorCall` is the one decision (a literal `#'name` / `'name` the backend's registry
answers at the arity in hand), asked by `funcall`, `mapcar`, `mapc`, `mapcan`, `reduce` and `sort`
on BOTH backends. A resolved site emits the direct call; the funcId is never materialized, so it
joins neither `valueFuncIds` nor the ladder.

**Deliberately NOT resolved**, all keeping the dispatcher: a computed designator; a name no registry
answers (a car/cdr composition, a `--dynamic` deferral); and **an arity the callee cannot take** --
the one not to "fix", because the arity contract of these operators is a RUN-time one, so
`(mapcar #'cons '(1 2))` must fail where it failed before (a WASM trap, the ladder's default arm on
the JVM) rather than becoming a compile error. On WASM the resolution is asked BEFORE the dispatch
ceiling check (`WasmFunctionCallCompiler.compileFuncall`), because a ceiling on the dispatchers
cannot bind a call that uses none. Lisp-2 shadowing needs no handling: `flet`/`labels` rewrite both
`(f x)` and `#'f` into their binding VARIABLE first (`.kb/flet-labels.md`).

Cost: a variadic callee reached wider than its required count links the rest list AT the call site,
so the no-flag JVM class grows slightly while `--optimize` pays back; dropping a value is worth
about ten times more on the JVM than on wasm.

**A gate test's scaffolding is affected, and silently.** `(print (funcall 'f))` used purely to keep
a ladder emitted is a direct call, so such probes must funcall a COMPUTED designator
(`(funcall (car (list #'f)))`). **Any future test about what the ladders keep alive owes the same
care.** Pins: `aLiteralDesignatorSiteBuysNoLadderCase` / `aLiteralDesignatorSiteBuysNoDispatchCase`,
`literalFunctionDesignatorsCompileAndRun` / `compileAndRunLiteralFunctionDesignators`,
`compileAndRunLiteralDesignatorOfTheWrongArityKeepsTheDispatcher`, ci-spec
`literal-function-designators-answer-like-computed-ones`.

### A designator BOUND to a temp is not a value either
Every expander that NAMES a designator to avoid re-evaluating it would undo the section above
(`expandMap`'s `(let ((__map_fn #'identity)) ...)`, reached by every `coerce` lowering;
`expandMapFamily`; `expandEverySomeFamily`). `compiler.LetBoundDesignators.propagate` closes it in
ONE place: **a `let` binding whose init is a literal designator naming a registered function, and
whose every use in the body is a function-designator position, is propagated into those uses and
the binding dropped.** `Jvm/WasmLetCompiler` call it on the way in. In the backends, not the
expanders, to keep the interpreter out of it: a literal AT the funcall site would evaluate the
designator once per element there, and a designator naming an UNDEFINED function would stop
signalling over an empty sequence.

**The safety argument is a COUNT, not a walker.** The pass certifies the occurrences it understands
(the designator argument of the six resolved operators) and separately counts EVERY occurrence of
the name with a shape-blind scan, rewriting only when the two agree. The certifying walk stays
opaque at data-carrying heads (`quote`, `declare`, the `def*` family, `case` keys, a lambda list):
CERTIFYING something non-evaluated would corrupt it. Further guards: a SPECIAL name is never
dropped; a name bound twice in one binding list is left alone; the designator must name a function
the registry answers (`ctx.functions`), which keeps `#'cadr` (a car/cdr composition synthesized per
site) out.

**Deliberately not listed**: `map`/`maplist`/`mapcon`/`mapl`/`every`/`some` bind the designator in
their own expansion, so only a literal reaching them through a HAND-WRITTEN variable stays outside.
Adding their slots to `designatorSlot` is the lever -- every slot there is a claim about an expander
that has to keep being true. Pins: `aDesignatorBoundToATempIsTheSameDirectCall` on both shaker tests
(byte-identical to the written-out literal's module), each paired with a VALUE use;
`LetBoundDesignatorsTest`; the ci-spec case's three shapes that KEEP the binding -- value use,
`setq`, shadowing.

### A ladder arm lives while a kept function makes its value
The WASM twin of the JVM section below. Every site that makes a function value goes through
`Ctx.noteFunctionValue`, which credits `WasmValueMakers` with the Pass 2 unit being compiled: a
defun (2a), `_start` (2b, its top-level chunks included), a lambda (2c). A body compiled while a
unit is open is reached only through code that unit emitted, so crediting the unit is never later
than the truth; a value noted outside every unit (import/export wrappers) is `UNATTRIBUTED` =
always made. **Trap: a quoted datum's builder is a unit of its own** (`WasmValueMakers.enter`), since
the first function to ask compiles it for all: credited to that one, a list two functions share lost
the arms of its names with the first of them dead, and the call trapped `unreachable`.

`WasmLispCompiler.narrowLadders` runs BEFORE `WasmImportInjector.inject` (a ladder rebuilt after it
would miss the renumbering), at every `eliminatesDeadCode()` level, over
`am.ik.wasm.WasmTreeShaker.valueReach`: a dispatcher's call to a valued target is followed only once
a reached function makes that value. A registry row's funcId is made by each function spelling its
name (next section), or by those that produce names nothing spells (the one after). The ladders are
rebuilt over the made set (a slot left over gets an `unreachable` body the shake drops). The rebuild
may intern no string (the data section is already written; checked). The values left are numbered
from 0 there and `_fun_name` keeps the names of those alone ("The numbers of the function
values"); the JVM's keeps the full set.

Pins: `WasmTreeShakerTest#aClosureWhoseEveryCreatorIsShakenTakesItsLadderArmAlong` (P1, component,
a host import), `#aValueCallIsFollowedOnlyOnceAReachedFunctionMakesTheValue`, the four ladder
programs in `WasmLispCompilerIntegrationTest#optimizedModulesPrintExactlyWhatTheUnoptimizedOnesDo`.

### A registry row lives while a kept function spells its name
`Ctx.spelledLiterals` is filled by every compiled body, dead ones included (a `defmacro` helper
defun that backquotes a name). `WasmValueMakers` credits each spelling to the unit emitting it, and
`narrowLadders` makes a row's funcId only from reached units holding one of its spellings
(`DesignatorSpellings.all`), or producing the name (next section). A dead row is no name of the finished module's ("The names of
the functions"); `_lookup` is the stub when every row is dead. Under `!usesIntern` the row's name is a body string
(`addBodyString`): `_lookup` compares offsets and reads no bytes. With `_intern` the name stays pinned,
since `(intern "FOO")` finds `FOO` only through the table. **The JVM is not narrowed this way**: a forged name spelled only
in dead code resolves there and misses on WASM, both inside the documented carve-out, and a dead row
on the JVM costs class bytes no host pays for by the kilobyte.

Debug: `-Drontolisp.debug.dispatchgate=true` adds `made <value> by [<functions>]` per arm. Pins:
`WasmTreeShakerTest#aNameOnlyAFunctionNothingReachesSpellsHasNoCaseAndNoRow`, ci-spec
`what-a-kept-function-can-name-and-what-a-fold-may-assume`.

### A name made of data lives while a kept function makes it
wasm only. The scan that turns the gate off is syntactic: the wrapper of `read`, a library function
nothing calls, spell an evaluator too. So the rows of the names nothing spells are credited, not to
`_lookup`, but to `WasmLispCompiler.nameProducers`: `_read_expr`, through which every `read`, `load`,
`#.` and `:s-expr` boundary reads; `_eval`, reached exactly where a reached unit evaluates a form;
the `~/name/` arm. A new way to take a name out of data joins `nameProducers`.

**`_eval` goes where nothing the module reaches calls it** (`narrowLadders`, 2026-12-28). `_apply` calls it
for an interpreted closure and `_store` for a place that is no variable; `_eval` alone makes the one and hands
on the other. So `valueReach` reads those two first as the bodies they have without it. Where `_eval` is not
reached then, they and the ladders are written so, and the names it compares with may be cut
(`StringTable.releaseEvaluatorNames`; in a module that evaluates, a name cut from packed data is a run of zeros,
1 or 2 B more). Where it is, the module is what it would be otherwise. **Nothing but `_eval` may make a
closure numbered -1, or hand `_store` a place that is no symbol or is a constant's** (`%set-mirror` traps on
those). This takes the evaluator out of every program that only asks for a variable or a function by a
computed name; one with no `eval`, no `load` and no late binding is written without it, and without the names it
compares with, from the start (`evalRunsForms`). Raw / gzip -9:

| program | before | after |
| --- | --- | --- |
| hello-clack | 161,642 / 90,722 | 157,588 / 89,157 |
| httpbin-clack | 166,992 / 93,516 | 162,785 / 92,136 |
| hello-ningle, httpbin, spring-di | an evaluator runs, or the module has none | the same bytes |
| P1, `fmakunbound` through an `intern`ed name | 5,289 / 2,895 | 2,634 / 1,624 |
| P1, a dead `(eval x)` beside a `funcall` (1,038 / 691 without it) | 1,744 / 1,092 | 1,067 / 712 |
| P1, a dead `(eval (read))` beside it | 682,193 / 235,820 | 202,686 / 104,486 |
| the same with `--optimize=size` | 341,194 / 180,007 | 134,222 / 86,538 |

Of 210 ci-spec programs that evaluate, read, load or use the symbol API, 37 are smaller and none larger.
The last two are 196,205 / 99,952 and 131,734 / 84,324 since a wrong count's report names only what is left
([error-handling.md](error-handling.md), "wasm-GC"). Pinned by `WasmTreeShakerTest#aNameOnlyAFunctionNothingReachesSpellsHasNoCaseAndNoRow`.

**A name of the baked package table is made by whoever takes a symbol out of it**, a walk or a lookup of
a computed name (`RuntimeNameProducers.tableReaders`): the callers of the decoder, `%split-packed`, and
of each lookup between (`%baked-access`, `%baked-symbols`, `%runtime-member-hit`, ...) in its place, by
the direct calls `WasmDesignatorFlow` was told of. A caller the list does not know counts, which costs
bytes and no answer. What asks and hands no symbol on is listed there: the printer with its two
questions, and the two that read the package designators. **A new question of the table joins them**, or
every name of `cl` lives beside it.

**A name code only compares with is no spelling either** (both backends,
`Wasm/JvmEmitHelper.compileComparedLiteral`: tested, so an `intern` still answers its other colons):
the key the eval mirror keeps a variable under, and the printer's per-package tables, a
`%unspelled-quote` over the list.

On the clack Workers no evaluator was dead code by itself; each was held by one of these, and closing
any one alone moved hello-clack by 0 to 3 B. The printer's table spelled `UIOP:ENSURE-FUNCTION` and
`CALL-FUNCTION` (a symbol a package shadows or re-exports, 60 of them), whose text arm reads and
evaluates; ironclad's `*ironclad-readtable*` holds `array-reader`, kept by the name template of
lack's `find-middleware` ([library-defun-pruning.md](library-defun-pruning.md), "The name-template
rule"); the mirror's keys spelled `%RT-STANDARD`, the reader's macro functions. Raw / gzip -9,
2026-12-27:

| program | before | after |
| --- | --- | --- |
| hello-clack | 340,840 / 175,398 | 229,343 / 124,358 |
| hello-tiny-routes | 354,979 / 182,551 | 240,670 / 130,240 |
| httpbin-clack | 344,770 / 177,545 | 235,540 / 127,025 |
| hello-ningle (yason reads its numbers) | 711,178 / 347,951 | 707,091 / 346,383 |
| httpbin, spring-di, rest-controller, hello-mvcfn on Spring, Spring Boot | no evaluator, no name in the tables | the same size |
| P1, a dead `(eval x)` beside a `funcall` | 157,948 / 49,863 | 1,771 / 1,108 |
| P1, a dead `(read-from-string x)` beside it | 47,826 / 25,314 | 6,017 / 4,657 |
| P1, a dead `(load x)` beside it | 689,761 / 238,601 | 229,704 / 112,751 |
| the same with `--optimize=size` | 348,427 / 183,190 | 154,980 / 93,384 |
| `--no-wasi --optimize=size`, a dead `eval` of a `read` form, a vector printed | 345,308 / 181,332 | 154,672 / 93,159 |
| P1, the same, printed in a package made at run time | 687,583 / 237,713 | 239,626 / 116,466 |
| P1, a dead `do-symbols`, a vector printed in a package without `cl` | 85,542 / 52,715 | 59,475 / 37,784 |

The last five take two things. The printer asks the package table whether a name is `cl`'s, which is all
of the last row; and `EvalReferences` references `#'compile` and `#'find-class` at the top level of a
program that evaluates a form it reads (`load` does), two defuns such a program gives a cell
(`toplevel-statement-values.md`), so there each alone is worth 0 and 60 B. None of our own programs has
a dead evaluator: the clack Workers, hello-ningle, httpbin, spring-di, rest-controller, hello-mvcfn on
Spring, Spring Boot and `postmodern-dao` are the same bytes; the ci-spec's cases as one program, whose
evaluator runs, 5,604,654 -> 5,604,532 (`--optimize=size` 2,407,060 -> 2,406,874).

The front end's gates read what is in the program, and that puts the printer of conditions, instances and
print variables into it, so a dead definition of the program, as a system's, goes ahead of them: the dead
`(load x)` is 1,038 B, not 196,080, and the `eval` beside a printed vector 4,138, not 129,585
([library-defun-pruning.md](library-defun-pruning.md), Part 3 and "The pass ahead").

### What a `funcall` brought into a small module
One `funcall` of a function in a `defvar` once took a `--no-wasi --optimize=size` filter from 9 KB to
41 KB. Several roots held the same helpers, so each fix alone showed little. The roots:

- **A top-level `(function name)`** that `FunctionDesignators.withDataCalledReferences` appends to
  open a wrapper's gate (its trigger may be a false positive: `(ecase map (:request 0) ...)` reads
  as `(map <computed type> ...)`), evaluated by `_start`, made the value.
  `ToplevelStatements.pruneFunctionReferences` drops such a form once the gates have read it, on
  both backends (`toplevel-statement-values.md`).
- **Registry rows spelled only by dead bodies**: the previous section.
- **The generic sequence family** (`(nreverse acc)` dispatching on string/vector): decided by the
  type-test fold over a list the program built (`wasm-ref-type-fold.md`).
- **`_charvec_to_str` as an identity** handed `~a` every value any caller passes:
  `emitCharvecToStrLocal` tests `TYPE_CELL` first, so a printer keeps only the arms of what reaches it.
- **Reports nothing reads** (`--no-wasi`; `error-handling.md`, "A module with nowhere to report"):
  the not-a-function and arity reports a dispatcher builds, and a class's `:report` run at the
  signal by `%no-applicable-method` / `%slot-read`.
- **Writes nothing reads** (`WasmWriteOnlyGlobals`, below).

Left as they are:

- **Specializing `%pc-walk` on a constant `escape`** buys nothing: `~a` alone reaches no walk
  (`pretty-printer.md`), and a symbol and a framed string are one struct, so the fold cannot retire
  the symbol arm while a string reaches `%print-cased`.
- **A `print-object` route plus a print control** keeps both walks; a split would save under 2 KB.
- **`test_plugin` and `gateway`** are held by `%serialize-pairs`' `replace` over `(car pair)` and
  `~a` of what a cons holds: the fold's field sets are per type, so a cons of strings and a cons of
  anything read alike.
- **`(setf aref)` of a general vector** reaches `%SCHAR-SET-RUNTIME`: `_charvec_p` is no type
  question, so the fold cannot retire it.
- A second fold round behind the inliner: about 150 bytes, rejected.

### The write-only globals
`am.ik.wasm.WasmWriteOnlyGlobals.rewrite`, behind the fold and in front of the peepholes in
`shakeCore`. A global no reachable body reads: its writes become `drop`s, and an update
`global.get G; i32.const K; i32.add|sub; global.set G` goes whole. The shake then drops the global.
Exported and imported globals stay. A `(defvar *x* (f))` keeps its call. A start function it leaves
empty goes with its section (`WasmTreeShaker.dropUnreachable`), e.g. `_lit_init` when every literal
it built was a dead body's (`.kb/wasm-gc-strings.md`, "A literal is one object"). **It runs again
behind the first shake** (2026-12-30, both backends' pipelines), over the globals whose readers that
took: raw, `--optimize=size`, hello-ningle 492,763 -> 490,641, spring-di 1,026,047 -> 1,025,614, the
`--no-gc` Java `dom_reactor` 866 -> 847 (a static the start function set, and with it that function).
Two peepholes behind the first pass: `call <pure>; drop` goes for what `peepholePureNonNullCalls`
vouches for (a `drop` per parameter in its place), and `i32.const K; ref.i31; ref.cast (ref i31);
i31.get_s` is `i32.const K` where K fits 31 bits. Pins: `WasmWriteOnlyGlobalsTest`,
`WasmPeepholeTest#foldsALiteralBoxedForAParameterThatUnboxesIt`.

### A declared fixnum binding compared raw (`--optimize=size`)
A declared fixnum binding (`Range.fixnum`) never assigned whose every use is a comparison operand,
10 or more (`DeclaredIntegerTypes.comparisonOperandUses`, `WasmLetCompiler.SIZE_DECLARED_COMPARISON_USES`),
is an exact `RawLocal.declared` at the size level too: one unbox and range check at the binding,
then each comparison reads the i64 slot directly. A no-bail site whose every leaf is an exact raw
local's read reads the slot without the snapshot copy (`evalLeaves`), and a negated condition on
a direct raw-local/constant compare emits the complemented i64 opcode (`i64.ge_s` for `<`) instead
of the compare and `i32.eqz` -- only that shape: folding it for computed compares broke a
`WasmOutliner` run share and grew reflection +2 B and logging +12 B (`.kb/wasm-int-fusion.md`).
Arm-search node before: `local.get %i; global.get K; call <wrapper>; i32.const 1; i32.and;
i32.eqz; if`; after: `local.get i64; i64.const K; i64.ge_s; if` (8 B).
Rest-controller `Application` Worker 2,196,006 / 1,068,526 -> 2,193,958 / 1,066,364, its start-up
left 2,446,433 / 1,146,227 -> 2,444,812 / 1,144,767, `WebMvcApplication` 1,851,310 / 864,142 ->
1,850,033 / 861,094 (left the same), hello-mvcfn-spring 1,810,397 / 892,163 -> 1,808,995 /
887,911 (size 5,143,649 / 1,722,206 -> 5,142,255 / 1,720,200), lite 258,775 / 113,557 -> 258,775
/ 113,380, mvcfn-spring 1,897,827 / 930,968 -> 1,896,251 / 927,651, spring-proxies 2,126,761 /
1,081,183 -> 2,125,484 / 1,078,393, spring-di 3,605,751 / 1,053,883 -> 3,590,993 / 1,047,657,
size 1,700,704 / 812,892 -> 1,699,454 / 810,662, component 3,618,109 / 1,060,128 -> 3,603,348 /
1,053,297, size component 1,711,934 / 818,537 -> 1,710,689 / 815,903; 1,315 comparisons direct on
`Application` (499 + 380 + 372 in `%string`/`%equals`/`%hash`'s arm searches, 64 in another
searched dispatcher). The 31 Java examples default: 30 smaller / 1 same / 0 larger (raw -57,440,
gzip -21,456); size: 4 smaller / 27 same / 0 larger (raw -2,877, gzip -411; logging -1, Shiori
-884, spin-postgres -742, spring-di -1,250). ci-spec corpus default wasi 12,820,912 -> 12,820,224,
gzip 2,088,653 -> 2,088,304, size wasi 5,549,014 -> 5,548,997 / 1,598,897 -> 1,598,891, default
no-wasi 12,324,037 -> 12,323,356 / 1,995,073 -> 1,994,634, size no-wasi 5,393,345 -> 5,393,328 /
1,556,838 -> 1,556,946. size-report 39 rows: 5 smaller / 32 same / 2 larger (+9, +3, both the full
tiny-routes rows: their scratch directory names differ by one character in the source path the
module embeds; the same path compiled with both jars is byte-identical), the 5 smaller raw -484,
gzip -181. spring-boot-webmvc Worker (`mvn package`, after the integration merge) 5,178,789 /
2,481,244 -> 5,113,395 / 2,469,309. Pins:
`WasmLispCompilerTest.theSizeLevelShrinksTheModuleAndTheDefaultLevelIsTheBareFlag` (a declared
binding's comparisons smaller than the undeclared one's) and
`WasmLispCompilerIntegrationTest.theSizeLevelTakesTheSmallerEmissionOfEachSiteWithoutChangingAnyResult`
(a 12-`if` declared comparison answers 1/0 at the boundaries on both levels).

### A dispatcher's identical arms share a clause (2026-12-18)
`JavaLowering.objectSearch` merges arms whose lowered defun bodies (name excluded) are
alpha-normalized equal (`normalizedBody`: parameters and temporaries numbered by binding
order), tags owned first-wins in clause order, one clause and one call between them:
rest-controller `Application` `%string`/`%equals`/`%hash` merge 80/82/91 arms (26/22/22 are
dead after StartupImage wraps unmade clauses in `NIL`; placeholders keep the indices). With
fewer than 10% merged every clause keeps its place and the `armChain` runs over merged
runs (renumbering breaks a `WasmOutliner` shared run between `%equals` and `%hash`: Shiori
merges 1 and 5 arms of 137/138, +655 B at size before the fix); above 10% the clauses are
renumbered to the kept arms. The 274/217/266 identical wasm leaf forms are the constants'
and callees' merges and shared outlining, not Lisp-name variants: alpha-renaming alone
+575 B; parameterizing immutable globals in `WasmOutliner` +3,628 B on Shiori (greedy run
fragmentation), rejected. Rest-controller `Application` 2,199,972 / 1,070,206 -> 2,196,895
/ 1,069,006 in round 11; round 12's clause-place fix brought Shiori default 2,462,843 ->
2,462,876 (+33) and size 1,327,270 -> 1,326,509 (-761), the Spring Boot Worker 5,178,441 /
2,481,133 -> 5,178,789 / 2,481,244 (29,039 under pre-round-11) and every Worker at or under
its pre-round-11 size.

### The classes' arm search is a chain over the arm's index (every level)
The Java front end's dispatchers over class structures (`JavaLowering.structureDispatch`,
`objectSearch`) found the arm by a binary search of `<` compares on the clause index;
`armSearch`/`armSearchAt` are gone and `armChain`/`armChainAt` write a chain of
`(eql %i K)` tests instead (dense arms: keys 0 to n-2, the last arm the else; runs of merged
arms: a key list each, an `or` of `eql`s). The index is always one the dispatch chose, so
the last arm as else is the answer the binary search gave for every value that reached it.
A declared `(type (integer 0 n) %i)` over an `eql` chain stays a boxed plain local (its uses
are no integer operation), which is what the wasm backend's
`KeyDispatch`/`WasmKeyDispatchCompiler` take without a change: a `br_table` over the keys where that is fewer bytes than the chain
counted short, the arm blocks and labels as for `case`. The binary search was never smaller:
chains over 2, 3, 4, 8 arms and 64 classes with 60 runs (raw
41,421/41,477/41,538/41,752/44,275 -> 41,417/41,469/41,524/41,705/43,977) are smaller at
every size, so no dispatcher keeps the binary search.
Measured 2026-12-18/19 (raw / gzip -9 -n; same path, same tree `d72df6dd6` both arms):
rest-controller `Application` 2,163,724 / 1,058,363 -> 2,156,950 / 1,055,989 (`%string`
19,114 -> 16,562 B, `%equals` 15,461 -> 13,496, `%hash` 14,498 -> 12,573; br_tables 134 ->
138, the four arm searches: 499, 380, 372 and 64 arms), start-up left 2,412,762 / 1,136,522
-> 2,405,980 / 1,133,747, `WebMvcApplication` 1,823,477 / 853,566 -> 1,819,665 / 851,898,
hello-mvcfn-spring 1,783,998 / 882,295 -> 1,779,294 / 879,482 (size 5,126,944 / 1,717,245 ->
5,122,252 / 1,714,347), lite the same bytes, mvcfn-spring 1,871,140 / 920,587 -> 1,866,185 /
918,078, spring-proxies 2,098,928 / 1,071,041 -> 2,095,116 / 1,069,221, spring-di 3,568,970 /
1,041,739 -> 3,564,646 / 1,040,135, size 1,672,918 / 803,960 -> 1,668,593 / 802,267,
component 3,581,325 / 1,047,348 -> 3,577,001 / 1,045,471, size component 1,684,151 / 809,277
-> 1,679,826 / 807,445. 31 Java examples: default 3 smaller / 28 same / 0 larger (raw -8,506,
gzip -3,714: shiori -2,418/-1,401, spin-postgres -1,764/-709, spring-di -4,324/-1,604), size
3 smaller / 28 same / 0 larger (raw -8,489, gzip -3,802); only programs of 64 classes or more
change, the rest byte-identical. ci-spec corpus wasi default 12,823,357 both arms, size
5,549,298 -> 5,549,299 (identical but for the embedded build timestamp string's compression;
the corpus --no-wasi compile refuses on both jars: `uiop:quit`). size-report 40 rows: 0 smaller
/ 38 same / 2 larger (the two full tiny-routes rows +8/+3, scratch directory names; the same
path compiled with both jars byte-identical). spring-boot-webmvc Worker (`mvn package`, baseline
`edb47df19` against the merge, same tree plus this lever) 5,091,245 / 2,463,613 -> 5,063,853 /
2,455,450. The 60-run probe's JVM class 84,504 -> 84,192 B.
First request CPU under node 24 (10 runs each, `Application` `/hello/Spring`, load 24): base
median 605 ms (550.6-630.1), after 598 ms (555.5-621.4), body the same. Pins:
`JavaLoweringTest#aTableOverManyClassObjectsIsCutIntoFunctionsOfBoundedArms` (the 600-arm
dispatcher is the `(EQL |%i| 0)` chain), `WasmLispCompilerTest#aChainOverIntegerKeysIsATable`
(a declared integer binding's dense `eql` chain is a table too), `JavaSpecE2eTest` (986 run, 0
failures at `d72df6dd6`, before the change, and on the merge), `FetchSpecE2eTest#javaHttpServer`
(`-Drontolisp.fetch-spec.profiles=spring`: 1,280 run, 0 failures, 26 skipped) and
`ExamplesE2eTest` (`-Drontolisp.examples=true -Drontolisp.examples.only=java/shiori,java/spin-postgres,java/spring-di`:
17 run, 0 failures), `CiSpecE2eTest` locally (950 run, 0 failures; no native binary, the
backend legs skipped) and the `WasmLispCompilerIntegrationTest`/corpus pair unchanged.

## cl-ppcre, decided
Adding tiny-routes to a Clack reactor nearly triples the module, and the extra is **cl-ppcre**: a
route template is compiled to a scanner at RUN time (`path-template.lisp` even builds one at LOAD
time, `*path-token-scanner*`), so the regex pipeline is genuinely reachable. **Quickloading cl-ppcre
alone puts the module in EH mode, and scanner building is live even for a single literal `scan`** --
the engine IS the anchor, so the shaking levers cannot pay.

1. **TAKEN -- the Worker examples build at `--optimize=size`** (the wasm-GC `build.sh` lines;
   `hello` stays `--optimize` because it is `--no-gc`, where the level is a no-op).
2. cl-ppcre's eight `define-compiler-macro`s never fire on the routing path, and firing would not
   shrink anything -- the scanner BUILDER still ships (`.kb/compiler-macros.md`).
3. A leaf-module substitution of `path-template.lisp` (`ShimLibraries.leafModuleForms`) was
   REJECTED AS A DEFAULT (it breaks `:regex t` and silently changes keyword-template semantics) and
   ships as the opt-in system **`tiny-routes/lite`** (`.kb/asdf.md`).
4. **Loaded-but-unreferenced cl-ppcre is anchored by its CLOS surface** -- handled by the pruner's
   CLOS candidates + per-method gates (`.kb/library-defun-pruning.md`), ~30% out of every clack
   Worker. What the AST argument cannot touch is the `let`-over-`defmethod` root.
5. Splitting the parse half from the match half is not a plan: a scanner is a tree of closures
   closing over each other, and `load-time-value` runs INSIDE the module at load time.

On a USING app CLOS-aware shaking cannot pay -- the engine's 27 defgenerics ARE the build pipeline
and every parse-tree node class is instantiable from `create-scanner`; only code DENSITY moves it.
Compile-time lowering of literal regexes stays un-taken: one dynamic regex brings the whole engine
back silently.

## What a request never calls (`rest-controller` Worker, 2026-12-19)

Measured on the `--no-wasi --host-output --optimize=closed` Worker of
`examples/java/rest-controller` `Application` (start-up kept): 2,150,658 raw / 1,057,746
gzip -9 -n B, bodies 1,502,871 B in 14,436 functions (`-Drontolisp.wasm.debug-func-sizes`).
The finished module was instrumented outside the compiler: one mutable i64 global per
defined function, exported as `__hit_<final index>`, with
`global.get g; i64.const 1; i64.add; global.set g` at each body's entry (after its locals).
One Node 24 instance serves the 15 `java-http-server-spec.yaml` `rest-controller` requests,
the first request's DispatcherServlet start-up included; the instrumented and plain modules
answer the 15 identically. A normal build is not instrumented.

Called at least once: 563,085 B / 4,283 functions. Never called: 939,786 B / 10,153
functions (62.5 % of the body bytes). Largest never-called packages (body bytes / functions):
java.util 62,615 / 666; org.springframework.beans.factory.support 45,893 / 318;
`RONTOLISP::` 40,424 / 289; org.springframework.expression.spel.ast 35,922 / 220;
`%class-*` tables 30,910 / 171; `_func_`/`_appended_` 26,353 / 738;
org.springframework.beans 24,038 / 212; am.ik.servlet.httpserver 23,657 / 172;
org.springframework.util 22,061 / 249; java.text 21,693 / 102; `%FMT-*` 19,354 / 121;
`FUNC_*` 17,892 / 68; rontolisp.internal 16,834 / 148; java.io 15,431 / 236;
java.time.format 14,731 / 110; the four never-called ladders `_dispatch_3`, `_dispatch_4`,
`_dispatch_8`, `_dispatch_spread` 12,936. As a whole: SpEL 69,966 / 483; beans.factory
55,790 / 509; web.servlet 46,438 / 571.

**Why never called**: every uncalled function is statically reachable from an export or
start through a `call`/`return_call`/`ref.func`. Attributing each to the first edge from
called/root code along that graph and propagating through the uncalled island it seeds:
415,674 B / 4,441 f an untaken branch of a called function; 264,987 B / 3,075 f behind
`%jdk-*`/`%class-*` reflection tables (the start-up image's); 45,083 B / 600 f
behind Object dispatcher arms (`%string`/`%equals`/`%hash`); 213,364 B / 2,032 f behind
funcall-dispatch ladder arms; 678 B / 5 f only from roots.

- Untaken branches: `%PRINT-OBJECT-LEAF` (371 calls) never runs `%CONDITION-REPORT-STR` ->
  `%FORMAT-CONDITION` -> `%FMT-RENDER-RAW`, keeping the whole `%FMT-*` renderer (19,354 B);
  `%JAVA-TO-STRING` (96 calls) never takes the float arm (`%JAVA-FLOAT-STRING` 2,230 B);
  `%JAVA-FORMAT-CHECKED` is uncalled although 8 called functions call it (e.g.
  `SynthesizedMergedAnnotationInvocationHandler.invoke`, `%string`), each in an untaken
  branch (a control with directives), which keeps `%JAVA-FORMAT-TO` and `_dispatch_8`;
  `_dispatch_spread`/`_dispatch_3`/`_dispatch_4` hang off `%SIGNAL-TEXT` from `_start`'s
  untaken branch; `%POS-TEXT` (371 calls) never runs `%POS-WALK` (1,830 B).
- Ladder arms (exclusive attribution): `_dispatch_0` 95,542 B / 829 f, `_dispatch_2`
  53,378 / 589, `_dispatch_1` 44,605 / 542, `_dispatch_8` 9,978 / 67, `_dispatch_spread`
  9,800 / 3, `_dispatch_4` 57 / 1, `_dispatch_3` 4 / 1; each arm exists because a kept
  body makes its funcId.

### What the named guards are held by (2026-12-20, at `25a3c0d85`)

`Application` Worker (`-Drontolisp.startup-image=true`) 2,147,378 raw / 1,055,700 gzip -9 -n B,
14,382 functions, bodies 1,500,023 B. Node 24.22.3, the 15 requests, the same instrumentation:
called 4,283 f / 562,977 B; never called 10,099 f / 937,046 B; first static entry from
called/root code: untaken branch 440,761 B / 4,762 f, reflection tables 229,931 / 2,691, ladder
arms 208,244 / 1,957 (`_dispatch_0` 85,128 / 646, `_dispatch_1` 58,465 / 633, `_dispatch_2`
56,968 / 632, `_dispatch_8` 7,683 / 46), Object dispatcher arms 58,110 / 689. Ceilings (subtree
of the never-called first-entry forest, B): `%CONDITION-REPORT-STR` 29,446 / 159 f (the
`%FMT-*` family is 123 f / 21,157); `%JAVA-FORMAT-CHECKED` 16,406 / 86; `_dispatch_8` 11,734 /
47; `%JAVA-FLOAT-STRING` 3,442 / 19; `%POS-WALK` 2,798 / 12; `_dispatch_spread` 3,125; `_dispatch_3`
2,842; `_dispatch_4` 2,874.

**No sound static lever in these pools (2026-12-20):** each named guard is a reachable error or
message path, and its removal changes an answer.

- `%CONDITION-REPORT-STR` / `%FMT-*`: `%SIGNAL-TEXT` (called by `_start` and the Worker's
  `handle-request` wrapper `_func_31419`, catch arm) calls it directly on the caught condition;
  `%PRINT-OBJECT-LEAF`'s `ref.test $instance` arm is reached through `princ-to-string` of a
  condition (`%java-condition-text` <- `%java-exception-of` <- `%java-raise` <- called
  `%java-substring` etc.). `conditionNarrowing` bailed to `none()` on `(error FAILURE)` (computed
  datum, java.lisp `%java-http-failed` and the delayed responder; it no longer does,
  [error-handling.md](error-handling.md), "The condition floor"), so the renderer was not
  declined; literal-datum signals with format args (`(error "~A" failure)`) call
  the renderer at the signal site whatever `declineRenderer` says.
- `%JAVA-FLOAT-STRING`: direct calls from `HashMap.<init>(int,float)` (called 27x; the
  "Illegal load factor: " branch), `WeakHashMap.<init>(int,float)` (reflection),
  `ObjectUtils.nullSafeToString(float[])`, `SynthesizedMergedAnnotationInvocationHandler.toString`,
  `%JAVA-TO-STRING`'s `(eq (cdr x) :float)` boxed-Float arm, and the `%jdk-methods` tables.
- `%POS-WALK`: `%POS-TEXT` calls it when the value is a cons or a non-string vector; the type
  fold keeps the test because the `%FMT-*` argument printers take any format argument, so the
  cons and vector types are in `%PRINT-OBJECT-STR`'s parameter set. A printed list changes text.
- Ladders: `_dispatch_spread` <- `FUNC_APPLY`; `_dispatch_3` / `_dispatch_4` / `_dispatch_8` <-
  `%FORMAT-CONDITION` and `_dispatch_spread` (`_dispatch_8` also `%JAVA-FORMAT-TO`).

Ladder-arm makers (dispatch-gate report; 439 gate-listed arms = 201,112 B, 172 direct callees the
gate does not list = 47,240 B, e.g. `ResourceArrayPropertyEditor.getResources(String)` 10,399 B,
`%class-constructor%placed%make` 8,478 B), by maker: `Assign.getValueInternal` 57,562 B / 2
arms, `AbstractHandlerMethodMapping.detectHandlerMethods` 20,672 / 2, `FrameworkServlet.loadInitializer`
7,766 / 2, `java.lang.reflect.Field.jdk` 7,707 / 1, `%class-members%placed%rest%a30` 5,233 / 1,
`MultipartParser.BodyState.enqueue` 4,777 / 1, `DefaultListableBeanFactory.getBeanNamesForType`
4,614 / 1, `PathMatchingResourcePatternResolver.doFindPathMatchingFileResources` 4,083 / 3,
`WebAsyncManager.startCallableProcessing` 3,908 / 5, `%EQUALP-HASH-TABLES` 3,815 / 2,
`%STARTUP-CLOSURE-82` 3,594 / 1, `WebAsyncManager.startDeferredResultProcessing` 3,255 / 5,
`_start` 2,934 / 83. The top makers hand the closure to a method that funcalls it (`Assign`:
`children[0].setValueInternal(state, supplier)`) or store it in a member table the reflection
dispatch reads; none was shown statically not to reach a call through a value.

### Annotated controller against `hello-mvcfn-spring` (same tree)

`Application` bodies 1,502,871 B / 14,436 f against `hello-mvcfn-spring` 1,235,265 B /
11,484 f (module 1,772,692 / 881,249): +267,606 B / +2,952 f. Grouped by function body
(names normalized for lambdas and the top-level chunk, so renumbering does not count as
difference; the remaining +36,464 B is spread over startup, Lisp runtime, servlet and spring
classes):

| group | added body bytes |
| --- | --- |
| controller machinery (`mvc.method.annotation` 24,127, `mvc.method` 9,764, `web.method` 14,340, `mvc.condition` 7,987, `web.bind.annotation` 7,537, `web.bind` other 3,511, `web.servlet.mvc` other 824) | +68,090 |
| reflection tables `%class-*`/`%jdk-*` | +29,467 |
| `java.*` | +20,077 |
| `org.springframework.http` (ContentDisposition 2,680, multipart converters ~4,600, ServletServerHttpRequest 1,254, HttpHeaders 831, ...) | +18,611 |
| Lisp `%` helpers | +18,093 |
| `org.springframework.web` other (AbstractHandlerMethodMapping 2,037, WebAsyncManager 2,034, RedirectView 1,732, ...) | +15,699 |
| funcall dispatch ladders | +12,943 |
| `am.ik.servlet.httpserver` | +11,766 |
| `org.springframework.core` other | +9,688 |
| `org.springframework.validation` (DataBinder 4,250, ...) | +7,765 |
| `am.ik.json` (tiny-json) | +7,028 |
| `org.springframework.beans` | +2,833 |
| annotation synthesis `core.annotation` (AliasFor 2,365, AnnotatedMethod 1,151, AnnotationUtils 582, TypeMappedAnnotation 481, SynthesizedMergedAnnotationInvocationHandler -1,205, ...) | +5,414 |
| proxies (`jdk.proxy1` 1,571, `java.beans` 21) | +1,592 |
| the controller `com.example` (Application 285, HelloController 230, `$Members` synthetics) | +2,076 |

Shares of the annotated controller's own additions: handler mapping/adapter, resolvers,
conditions and annotation classes 68,090 B (25 %), annotation synthesis 5,414 B, proxies
1,592 B (no CGLIB class proxies; the JDK's only for annotation interfaces), the controller
2,076 B; tiny-json, HTTP converters, DataBinder, the servlet transport, the reflection
tables and the ripple through dispatchers/Lisp helpers make up the rest. Of the +68,090 B
machinery only the request handlers run; the mapping, adapter, resolvers and condition
classes are reached through `DispatcherServlet.initStrategies` and the mapping scan.

## JVM
The shake runs as `am.ik.jvm.JvmClassSplitter.write` writes the class, on the `ClassDefinition` as
DATA: the call graph comes from every body's `invoke*` operands (`am.ik.jvm.OwnCallGraph`), methods
reachable from `main` are kept (plus `_apply` when the program uses `java:` interop -- the embedded
bridge looks `_apply` up REFLECTIVELY, an edge bytecode cannot show; under `--no-main` there is no
`main` root), and an unreachable method, or a field only unreachable methods reference, is never
written. The pool holds only what the members reference, at every level including `off`. No
renumbering: JVM methods are referenced by name. Mechanics and cost:
[jvm-method-size-limits.md](jvm-method-size-limits.md), "How a class is written".

**A `rontolisp:jvm-export` wrapper is a third liveness source**, next to `main` and the
dispatchable-funcId set: every export's Java method name joins the roots (its caller is Java code
the bytecode cannot show), and the wrapper's `invokestatic` keeps the target defun's graph. This is
what makes a compiled LIBRARY survive `--optimize`. The wasm side needs no equivalent because a wasm
export IS a module export the shaker already treats as a root; an export root keeps a method, not a
registry row. Mechanics and pins: [jvm-export.md](jvm-export.md).

Tests: `JvmDeadMethodEliminationTest` (structural + behavior, incl. the `_apply` root) and
`JvmDeadMethodEliminationCorpusTest` (the whole `ci-spec.yaml` corpus at `off` and default, asserting
shrink + identical run output -- the completeness guard for `CodeReplay`'s record player, like
`WasmTreeShakerCorpusTest`); `JvmClassSplitterTest#aShakenDefinitionWritesOnlyWhatItsRootsReach`.
Limitations: README "Optimize".

### A dispatcher case lives while a kept body makes its value
A funcId joins `valueFuncIds` when Pass 2 COMPILES its `(lambda ...)` / `#'name`, wherever that code
sits, a defun the shake then drops included. `MethodCode` carries two facts the writer never writes:
`makesValueOf(name, desc)` (also every `_lookup` row) and `invokestaticThroughValue`, a dispatcher
case's call. `OwnCallGraph.reach` follows such a call only once a KEPT body makes the target's value.
A value is no instruction and mints no pool entry -- a master-pool entry minted early would shift
the `ldc` widths the size budgets read. A value recorded in dead instructions of a kept method still
counts.

Then `JvmLispCompiler.rebuildDispatchers` rebuilds the dispatch methods over the values a kept body
makes; an arity the fewer cases bring under one segment gains its copy there, and
`retargetValueTails` points its `_vtc<n>` at it ([jvm-tail-bounce.md](jvm-tail-bounce.md)).
**It is asked after `_unw` is written**, so every caller of a dispatcher counts: when every call
through a value is a tail call, the value tails' `_vtc<n>` and the trampoline's re-entries are the
only ones, and a closure made only behind them must keep its case or the call that lands on it
answers NIL. The trampoline gate asks before, over the same value semantics. `_funName` keeps
`dispatchableFuncIds`; `--optimize=off` writes every case. `-Drontolisp.debug.dispatchgate=true`
prints how many dispatchable funcIds no kept body makes.

The WASM twin: "A ladder arm lives while a kept function makes its value" above.

Pins: `JvmClassSplitterTest#aCallThroughAValueKeepsItsTargetOnlyWhileAKeptBodyMakesTheValue`,
`JvmDeadMethodEliminationTest#aClosureWhoseEveryCreatorIsShakenTakesItsDispatcherCaseAlong`,
`#theRegistryKeepsTheCaseOfEveryNameItAnswers`, `#aClosureMadeOnlyBehindATrampolineBounceKeepsItsCase`,
`#valuesTheCallSitesDoNotStateAnswerAsUnoptimized`.

### A registry row is a name, not a value
Both backends. Every row is a maker of its funcId's value, so rows covering every dispatchable
funcId would keep a `#'name` compiled only in dead code. The rows are `registryFuncIds` -- the
name-armed set alone (all non-call-only defuns under `--dynamic`, those a program can know under
`anyNameResolvable`) -- and a value-only funcId's case lives only while a kept body makes the value.
`_funName` / `_fun_name` keep the dispatch set.

**A helper the compiler injects is call-only** (`callOnlyRuntimes`: every one injected after the
wrappers). The interpreter has no such function, and `(funcall (read-from-string "%sort-runtime") ...)`
called it compiled. In a program that reads names a row kept each alive and, on wasm, its parameters
boxed. The rows gone, raw / gzip -9, 2026-12-25: hello-clack 400,035 / 189,902 -> 399,490 / 189,072,
hello-ningle 847,146 / 379,980 -> 846,595 / 379,778, `console/roman.lisp` (rove) 1,330,592 / 342,088 ->
1,328,549 / 341,834; a program that reads no name is byte-identical.

**A name no program is told of has a row only where a constant spells it**
(`DesignatorSpellings.arrivesUnspelled`, both backends): an internal function of the bundled Lisp
(`ImplementationNames.isInternal`), which the interpreter's `fboundp` of a name read at run time
denies too, and one the compiler minted (`MintedName`, [packages.md](packages.md), "Names the compiler
mints"), which it alone finds (`|%AREA--m0|`, `|%POINT--new|`). Two exceptions:
- `EvalMacroRows.ENTRIES`, which `_eval` and `_store` hold themselves. A new hook the eval runtime
  calls by name joins that list, or its row is gone. Over the ci-spec corpus (a counting `_lookup` on
  the JVM; 1,447 of 7,856 functions internal and unspelled) they are the only such names a run asked
  for: an expansion's helper is quoted by the row or the macro that names it.
- A function the program defines in a built-in package (`(defun rontolisp::%mine ..)`), whose name its
  source writes (`RuntimeNameProducers.writtenInternals`), or a front end that keeps the case of
  names defines in the minted shape. The front end asks before it splices anything and hands the
  names to the builders; a compile without it has none.

**What calls a minted function holds it as code, never as a name** (2026-12-26): `make-instance` of a
class named at run time (`%mop-make-instance` applies `#'` the constructor), `error` / `signal` /
`warn` / `make-condition` of a computed type, `change-class`, `slot-value` of a computed name,
`allocate-instance`, a macro row, a form compiled ahead. A `_lookup` that reports the dropped rows
(JVM, every one of them put back) was asked for none over the ci-spec corpus (1,430 cases; 2,310
minted names of 7,874 functions) and the 39 standalone cases that read, evaluate or intern. So no list
of exceptions exists to keep.

Raw / gzip -9, 2026-12-26: hello-clack 367,319 / 182,734 -> 351,061 / 174,060, hello-ningle 749,476 /
360,761 -> 733,736 / 348,715, `console/roman.lisp` 1,143,984 / 333,131 -> 1,088,459 / 318,582;
`console/calc.lisp`, httpbin, hello-servlet and spring-di byte-identical. The methods' bodies are 876 /
1,795 of hello-ningle's and 18,619 / 5,067 of roman's. The rest of the minted names: hello-clack ->
350,351 / 173,447, hello-ningle -> 730,064 / 346,234, roman -> 1,077,097 / 315,597 (its JVM classes
2,865,109 -> 2,743,659), the ci-spec corpus 5.68 MB -> 5.50 MB; the same four byte-identical.
Leaving `ENTRIES` out too gave hello-ningle
713,513 / 340,168: that is the run-time macro table, and `eval` reaches it.

**The soundness argument**: a symbol reaches `_lookup` only by a path the probes read. A quoted
symbol or a string a builder interns is a spelled literal; a data evaluator turns the gate off for
every name but those no program is told of; a name built from COMPUTED pieces is the existing
carve-out. No operator turns a function object back into a symbol: `function-lambda-expression`
answers a nil name, and the print table yields a string, which needs `read` (gate off) or a computed
`intern` (carve-out). The package walk is covered by source 2's walk bullet. Consequence:
`(funcall (intern <computed>))` naming a function the program also takes as `#'name` signals
undefined-function like any forged name (documented in `doc/*/compiling/{jvm,wasm}.md`); `--dynamic`
restores it.

Pins: `JvmDeadMethodEliminationTest#aFunctionValueWhoseNameNothingSpellsHasNoRegistryRow` (also
the gensym prefix), `#theRegistryKeepsTheCaseOfEveryNameItAnswers`, its
`WasmTreeShakerTest` twin, `PackageWalkDesignatorFixture` on the four backends; the helpers:
`JvmLispCompilerTest#compileAndRunFboundp`,
`WasmLispCompilerIntegrationTest#fboundpChecksFunctionsMacrosAndSpecialForms`, ci-spec
`symbol-runtime-api`; the names themselves, and that a definition expands to no other:
`DesignatorSpellingsTest#aProgramThatReadsNamesAsksForTheFunctionsItIsToldOf`; the program's own `%`
function: the standalone cases
`a-gated-built-in-answers-a-name-a-string-spells`,
`eval-reaches-every-standard-name-from-a-form-read-at-run-time`.

### A table no kept body reads goes with its reader
The `_funcrefs` fill is straight-line code in the always-kept `<clinit>`, so it would keep the
field alive after `_funcref` shook away. `JvmLispCompiler.dropDeadFuncrefTable` (after the
dispatcher rebuild) drops field, method and fill segments when `_funcref` is unreachable and
reassembles `<clinit>` around the fill -- possible because the fill binds no label, so no branch
crosses a piece boundary. Sound because nothing but those pieces references the field (a kept eval
runtime boxes through `_funcref`). Pins: `JvmDeadMethodEliminationTest#dropsUnreferencedFields`
(the exact field list, plus `_funcref` gone and the class still printing `1`).
