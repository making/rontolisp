# Multiple values -- syntactic tier

The `multiple-value-bind`-over-`floor`/`gethash` idioms real CL code uses, WITHOUT a runtime
multiple-value representation. A `%mv-spill` global carries the cases the syntactic tier cannot.

**Invariant: the channel is EXACT -- after any form a consumer can read it behind, it holds that
form's own extra values and nothing older.** nil is one value, a fresh list the values after the
primary, `t` (`LispMacroExpander.MV_ZERO_VALUES`) no value at all. The interpreter keeps it as a
value-count register (every primitive step clears), the compile paths by settling every function
tail ("A tail settles the channel"); the four backends agree line for line with SBCL on the
`multiple-values-single-value-contexts` ci-spec case. **The channel is one per THREAD** on the
interpreter and the JVM ("One register per thread"): exactness is a per-thread property.

## What ships
- `values` is a CL **function**, NOT in `expandBuiltinMacro`, so `macroexpand-1` leaves it alone as
  in CL. `multiple-value-call` as a macro deviates from CL's special operator.
- `macroexpand-1` answers the consumers as the calls they are in CL, not by the lowering below
  ([[symbol-runtime-api]]). `(multiple-value-call #'list form)` is `multiple-value-list` on every path, without the spread
  (a `values` form: wasm -12 B, JVM -113 B; a call of a function: 0, -759 B).
- Secondary values for the floor family, `gethash`, `subtypep` and `read-line`: on the compile
  paths ONLY inside consumers and through the walks below; on the interpreter every call publishes.
  Each as a FUNCTION object publishes too. Two-argument `(floor a b)` elsewhere lowers to `(floor
  (/ a b))`, which no backend divides through a ratio when both are integers (`.kb/linalg-simd.md`,
  "Two integers").

## The lowering (`LispMacroExpander`)
`lowerMvProducer` binds ordered `__mv<id>` temps as **nested single-binding lets** so evaluation
order holds on every backend. `gethash`'s missing-key default is the internal symbol
`%GETHASH-ABSENT` (+ `(eq v sentinel)`), NOT a `(gensym)`: a gensym advanced the program's gensym
counter on every lookup (the corpus printed `#:G2` for `#:G1`) and cost more than the lookup.
`subtypep` ([[declarations-type-checks]]) and one-argument `read-from-string`
([[read-load-streams]]; more arguments go to `%read-from-string-full`, whose tail answers both) are
recognized too. A form NOT recognized goes through `spillEscapingMvProducers` FIRST, so a recognized
producer in the TAIL of a wrapper `(let ...)`/`(progn ...)` publishes -- else the tier boundary is
visible through a wrapper. `multiple-value-call`: fn temp FIRST, then producers' temps, one direct
`funcall` (static count).

## The `%mv-spill` runtime channel
`values` PUBLISHES its extras as it returns its primary; zero values are represented
(`MV_ZERO_VALUES`), and `values-list` of nil says the same.
- A consumer whose producer may pass values along clears the spill, evaluates the SETTLED form,
  then snapshots it with `(prog1 %mv-spill (setq %mv-spill nil))` -- the snapshot CLEARS, so an
  enclosing consumer cannot re-read what an inner one took. A producer the tail walk proves
  single-valued takes the temp-only path (extra variables nil).
- The zero-values marker is a non-list, so every read normalizes (`allValues`, `restAsList`).
  `multiple-value-bind` cannot tell zero from one, which is CL.
- `multiple-value-call` with any spill producer spreads at runtime via `apply`, so it forces the
  eval runtime (`usesEval`).
- Interpreter: a FIELD of the global `Environment` (`mvSpill`), not a binding: it is written on
  every primitive step, which a map put could not afford. Compilers call
  `LispMacroExpander.injectMvSpillGlobal` AFTER lambda-list desugaring, gated on a name scan.
  Scalar `--no-gc` keeps `expandValuesPrimary` (no reference globals).
- **A program WITHOUT the global still compiles every expansion that names the channel**: a read is
  nil, a `setq` keeps only the value, `FreeVarAnalyzer` never counts it free. Sound because the gate
  puts every CONSUMER in the scan. Such expansions exist: `restart-case`/`with-simple-restart` carry
  the primary form's values through `multiple-value-list`/`values-list`. Pinned by ci-spec
  standalone `restart-case-in-a-lambda-without-the-spill-global`.
- `parse-integer`, `values-list` and `multiple-value-setq` are in the `injectMvSpillGlobal` scan
  (ci-spec standalone `multiple-value-setq-as-the-only-multiple-value-operator`). The `#'values`
  wrapper is `(values-list r)`, so `(apply #'values '())` answers as `(values)` on every backend.

## An unwind-protect cleanup may not clobber the channel
**Invariant: a cleanup's values are DISCARDED and the protected form's value COUNT is restored.**
Save before the cleanup sequence, write back after, on every exit path (`runUnwindCleanups`,
`JvmUnwindProtectCompiler.compileCleanups`, `WasmUnwindProtectCompiler.compileCleanups` -- via a
LOCAL, not the operand stack: landing pads run with the caught `exnref` beneath them).
- The save lives in the SHARED cleanup emitter, so every exit path inherits it, including the copies
  a `return-from`/`go` inlines at an escape site.
- Byte identity for unaffected programs: the `injectMvSpillGlobal` gate, and the compiler's own
  `(%hc-depth-dec)` cleanup (`internalOnly`) is excluded.

## `handler-case`'s `:no-error` clause is a multiple-value consumer
The clause is a function of the protected form's VALUES: a count that is not its variables' is the
`program-error` of a call, `Function expects 1 argument, got 2`, on all four and in the compiled `_eval`, which
applies one (`%eval-handler-case`).
- The backends' binder takes REQUIRED-ONLY variables, behind a count of the channel's snapshot (`valueCountCheck`): on
  wasm `_arity_chk`, which counts a spread call's list and is there where a program names `:no-error`, on the JVM
  `length`. Nothing is left of it where the form answers one value for sure. Preview 1, raw / gzip -9 (2027-01-01): a
  program of little more than `(handler-case (floor 13 5) ... (:no-error (q r) ...))` +727 / +421,
  `examples/console/error-handling.lisp` +159 / +102, without the clause nothing. In place with `length`: +2,014 / +991
  and +129 / +78; with a loop: +927 / +383 and +97 / +81, once per clause. `list-length` is a library function no
  pass splices for a form the codegen makes.
- **Trap: the protected form is no tail of what is around the `handler-case`** (`settleHandlerCase`). A lambda's tail
  cleared a `dolist`'s result form there: `(lambda () (handler-case (dolist (x l (floor 9 2))) (:no-error (q r) ...)))`.
- **Any other lambda list** (`&optional`/`&rest`/`&key`/`&aux`; ANSI `handler-case.29`) is rewritten
  after CLHS's own expansion, `(block B (apply #'(lambda ll . body) (handler-case
  (multiple-value-list form) (type (v) decls (return-from B (progn . forms)))...)))`
  (`LispMacroExpander.expandNoErrorLambdaList`): exact arity there, as SBCL. Two call sites: the
  interpreter's `handler-case` dispatch, and `UserMacroExpander`'s walk -- which must see it before
  `FreeVarAnalyzer` and the other pre-codegen walks, which read a clause's variables as symbols --
  activated by `usesNoErrorLambdaList`, so no other program changes. Pin: ci-spec
  `handler-case-dispatch-rethrow-no-error-and-signal`.
- `usesMvOperator` includes `HANDLER_CASE` with `:no-error`, so a `handler-case` without it stays
  byte-identical and one with it in an otherwise mv-free program still publishes.
- `LispEvaluator.evalHandlerCase`, `JvmHandlerCaseCompiler` / `WasmHandlerCaseCompiler
  .compileNoErrorClauseBody` (gated on the spill global's existence).

## `read-line`'s missing-newline-p
**Invariant: `read-line` answers `(values line missing-newline-p)` on all four backends, through a
consumer, a function tail, `#'read-line`, every stream kind, a parked `unread-char` and a Gray
`stream-read-line`; SBCL 2.2.9's answers.**
- A syntactic producer: `lowerReadLine` does ONE read, `(%read-line-pair stream)` -> `(line .
  missing-newline-p)` or nil at end. A call outside a consumer or a tail keeps the one-value
  built-in: only a site that can observe the value pays.
- The pair reads a character at a time (`BufferedReader.readLine` drops the terminator). WASM's
  shared `_read_line` stores its flag in `READ_LINE_END_ADDR`, an alias of `TIME_SCRATCH_ADDR`,
  sound because the expansion reads it straight after the call in a single-threaded module (the low
  256 bytes hold no free word). Line terminators: [[read-load-streams]], "`read-line`, `read-char`,
  `peek-char`".
- Gates: JVM `_readLinePair` exists where `%READ-LINE-PAIR` is spelled OR (the spill global exists
  AND the program names `read-line`). The first clause is load-bearing: a settled tail has already
  REPLACED its `read-line` by the pair, so a program whose only `read-line` is a tail names none.
  `MutableStringProducers` lists the pair for the same reason.
- Library wrappers carry the value through quiet operators (next section).
- A Gray method's `("" t)` (SBCL's end of file) needs the second value in the dispatch, so
  `GrayStreamsLibrary` splices it with a REAL `multiple-value-list` when the program defines its own
  `stream-read-line` method (else such a method loops forever on `""`).
- Pinned by `ReadLineValuesFixture` in the three backend suites (P1 and component); on a socket
  by `TcpOutputBufferFixture` on all four ([tcp-sockets.md](tcp-sockets.md)).

## Quiet operators in library source
`(%quiet-values form...)` / `(%quiet-multiple-value-list form)`: for library source whose extra
values only a program's OWN consumer can observe. Neither is in the `usesMvOperator` scan;
`injectMvSpillGlobal` spells them as the real operators where the program has the channel, as
`prog1` / `list` where it does not, so splicing a library never makes a program a multiple-value
one. Calls, not binding forms, so earlier passes read them right either way.

## Further values that cost bytes
**A prelude function whose further values take work of their own has two forms, and a compiled program
gets the wide one only where it can tell** (`LispPreludeLibrary.VALUES_SOURCES`, `tellsTheWideForm`;
the interpreter always runs the wide one): `rename-file` (the truenames are `probe-file`'s),
`ensure-directories-exist` (whether anything was created, and `:verbose`),
`make-load-form-saving-slots`. `%quiet-values` would not do: it evaluates every form.
- The program names an operator that reads values AND a call stands where they can be read, by the
  operators around it (`standsForSeveralValues`: a statement -- of a conditional's clause too, where
  lack's backtrace middleware, in every clack Worker, makes a log's directory --, an argument of a
  `cl` function, a `let` initial value, a loop body and a mapping function's designator are single;
  a function's last form and anything under an operator it does not know are not); or a call may
  pass `:verbose`.
- The position half is worth its walk: gating on the reader alone put `probe-file` into a program
  that only renames a file and calls `floor` for two values, 26,092 -> 34,790 bytes P1 raw
  (10,213 -> 12,759 gzip -9), and the same with `ensure-directories-exist` 21,710 -> 25,635
  (2026-12-24). With it both are byte-identical to a program without the wide forms.
- Pinned by `LispPreludeLibraryTest.aFunctionsFurtherValuesAreSplicedOnlyWhereTheProgramCanReadThem`
  and the `filesystem-write-create-rename-delete-and-probe` ci-spec case.

## A syntactic producer's tail escapes through the spill
**Invariant: the tier boundary is not observable through a function return.** A recognized producer
in a value-escaping position publishes (`spillEscapingMvProducers`), so `(defun f (h) (gethash "K"
h))` answers two values however many calls away, including through a `defmethod`. Wiring is
SELECTIVE -- an unconditional spill would tax the hottest built-ins on every call:
- TAIL positions only (through `progn`, the `let` family, `if`/`when`/`unless`, the last form of
  `and`/`or`, clause bodies -- a bodyless `(test)` clause keeps one value --, blocks, an
  `unwind-protect` protected form, `return`/`return-from`, `the`).
- The publish is a `(values primary secondary)` CALL, not `(progn (setq %mv-spill ...) primary)`: on
  the interpreter the step after a publish clears the channel, so the publish must be the last step.
- Applied to every top-level `defun` (gated on `usesMv`; interpreter ungated; `--no-gc` never) and
  to lambda and `flet`/`labels` bodies at any depth (`settleLambdaTails`; the interpreter memoizes
  by the body's cons identity, `lambdaTailSettlements`, `.kb/clos.md` "Interpreter, the call side").
  It runs BEFORE Pass 2 on purpose: after `expandFloorFamilyDivisor` the body's `(floor (/ a b))`
  has a different remainder. A built-in WRAPPER's tail stays one value, the floor family's
  excepted. `multiple-value-prog1` needs no walk.
- **A `return`, `return-from` or `throw` anywhere** (`settleExits`, compile paths): its value leaves
  however deep the exit sits (trivia's `match` returns from inside a `tagbody`; serapeum's `href`
  is an early return). The value is settled as a tail -- a single value, a bare exit's nil too,
  CLEARS -- and a `%nlx-catch` (a block a cross-lambda exit leaves) is a block to the tail walk.
  The walk goes by POSITION (`exitPart`): a variable, a `case` key or a clause head NAMED `return` or
  `throw` is no exit (`(let ((return 5)) ...)` did not compile). Quoted data and `defmacro` are skipped.
  **Trap**: without either, a `return-from` out of an `flet`, or the normal exit of its block,
  passes on what the caller's arguments published (`(funcall (values f nil nil) 1)` answered
  `(-2 NIL NIL)`: 44 ANSI `misc` tests once their `compile` was compiled ahead). Pinned by ci-spec
  `a-return-out-of-a-dotimes-answers-its-values-from-a-function-tail`. Cost (2026-12-03): 75 of
  the 261 example, size-report and bench programs change (147 of their `.class`/`.wasm` outputs,
  +121,656 B over 225 MB, at most +9,038 on a 2.9 MB class part).

## The floor family as a function object
**Invariant: `#'floor`/`#'ceiling`/`#'round`/`#'truncate` and the `f` twins take the optional
divisor and answer both values, through `funcall`, `apply`, a variable, `mapcar` and a function
return, on every backend.**
- Interpreter: `Environment.floorFamilyValues` is `passesValues` and publishes the remainder
  itself, so a call in any position comes here (a producer a macro expands to has no lowering). The
  exception is `(floor (/ a b))`, the lowering's shape, which rounds the exact quotient and answers
  one value.
- Compile paths: the wrapper is `unaryOptionalSecond`, and `settleWrapperLambdas` runs the `PUBLISH`
  walk before the `CLEAR` one, gated on the spill global. A LITERAL `(funcall #'floor ...)` direct-
  calls that wrapper, so `settleTail` classifies it as passing values.
- No divisor: the remainder is `(- x q)` (`floorFamilyRemainder`), one correctly rounded subtraction
  since `q` converts exactly, with CL's zero signs (`(truncate -0.0)` is `0`, `-0.0`). It replaced
  `mod`/`rem` by 1, which dominated the cost. A program referencing neither is byte-identical.

## The other producers as function objects
**Invariant: `#'gethash`, `#'find-symbol`, `#'intern`, `#'subtypep`, `#'read-from-string` and
`#'array-displacement` answer both values through `funcall`, `apply`, a variable, `mapcar` and a
function return, on every backend.** Pinned by the `multiple-value-builtins-function-object` ci-spec
case and its three backend-test copies.
- Interpreter: `LispEvaluator.installValuePublishingFunctions` rebinds each to a `passesValues`
  function.
- Compile paths: the wrapper publishes and takes the full lambda list ONLY in a program that names
  the operator as a designator (`BuiltinFunctionWrappers.designatedValueProducers`) or runs forms at
  run time. Unlike the floor family's, these wrappers are reachable in programs that never take them
  as values (the JVM keeps every wrapper under an eval runtime; a shaken wrapper's literals still
  move the WASM string table), so an ungated change touched every program that interns or reads.
  Given up: the second value of a wrapper reached only through a run-time designator.
- Computed arguments carry the computed-name deviations (`.kb/symbol-runtime-api.md`, "Computed
  `find-symbol`"): `(funcall #'find-symbol "CAR")` is `(CAR :INTERNAL)` compiled, `:INHERITED` in
  SBCL and the interpreter.

## A tail settles the channel (compile paths)
**Invariant: once a function body's tail has run, the channel holds that body's extra values. The
channel is read only by a consumer that cleared it first and then ran a settled form, so a publish
in a non-tail position never reaches a consumer.** `LispMacroExpander.settleTail` classifies a tail:
- **Passes values along, untouched**: a `values` tail; `funcall`/`apply`/`eval`/
  `multiple-value-call`/`multiple-value-prog1`; the functions answering several values here, `cl`'s
  and the natives' (`passesMultipleValues`), the standard generic functions a program's methods
  answer for among them (`make-load-form` answers two values by definition) but not `slot-unbound`
  and `slot-missing`, of which the caller uses the primary value alone (CLHS); a call of a name the
  walk does not know -- a user's, a local or a library function, whose own tail settled the channel.
  A LITERAL designator is classified by its name. `rontolisp:await` too (`.kb/async-await.md`,
  "Multiple values").
- **One value, cleared**: atoms and constructing forms get `clearBefore`; any other `cl` function
  call -- the ones the expander rewrites in line (`typep`, `format`, `make-instance`:
  `PackageRegistry.isInlineExpandedClFunction`) and every `c[ad]+r` included --, the assignment
  macros, the definers get `clearAfter` (an argument or a callback may have published), or
  `clearBefore` when the operator is in `QUIET_OPERATORS` and every argument is quiet.
- **A native a backend lowers where it is called is one value too** (`macro/SingleValuedNatives`:
  every row of `NativeCallShapes`/`InternalCallShapes`, `java:`, `ffi:` and a list of the rest). No
  function tail stands behind it, so left unknown it hands on what an argument, or a form in front
  of it, published (`(progn (values 8 9) (rontolisp:version))`; a structure's reader and predicate:
  ci-spec `a-structure-reader-or-predicate-answers-one-value-from-a-function-tail`). Whether it
  publishes is the interpreter's `LispFunction.passesValues`; `LispPreludeLibraryTest` compares the
  two for every native and every prelude defun, so a new one is caught there.
- **A kernel lowered in place of a library function** (`vec:`, `linalg:`, `geom:` under `--simd`,
  `--blas`, `--gpu`): the function's tail would have cleared, and only the backend knows it is not
  called, so the backend clears behind the kernel (`settleKernelCall`). Pinned by the ci-spec rows of
  `vec-kernels-cross-backend`, `linalg-package-cross-backend`, `geom-solids-cross-backend` (`--simd`)
  and `JvmSimdAccelCompilerTest`.
- **`(setf (values ...) form)`, `shiftf` of a `(values ...)` place, `time` and the `do-symbols` family
  answer every value** where they can escape: the walk makes the expansion that publishes
  (`setfAnsweringValues`, `expandTimeAnsweringEveryValue`), anywhere else the extra values would be a
  list consed for nothing. The interpreter always makes it.
- **A `with-accessors` is substituted in front of the walks** (`lowerMultipleValues`), as every
  `symbol-macrolet` is already ([symbol-macrolet.md](symbol-macrolet.md)): to them a name is a
  variable, one value, and the name may stand for `(values 1 2)`. The interpreter wraps a consumer's producer that spells a global one in a
  `symbol-macrolet` of nothing (`readingSymbolMacros`).
- **A `uiop` macro expands in the backends, behind the walk over the program's lambdas**, so the tail
  walk settles the lambda over its body itself: `(multiple-value-list (uiop:with-safe-io-syntax ()
  (floor 7 2)))` answered `(3)`. ci-spec `uiop-utility-helpers`.
- `while`, `tagbody` and
  a result-less `dotimes` whose body names no nil-block exit get `clearAfterStatement` (an exit out
  skips the clear and keeps its own values). **A `dotimes` whose body may `return` gets a cleared nil
  as its RESULT form instead**: its own nil block takes the `return`, so a clear behind the whole
  loop threw the returned value away (ci-spec
  `a-return-out-of-a-dotimes-answers-its-values-from-a-function-tail`). The test is a lexical scan
  (`mentionsNilBlockExit`).
- **Tails of their own, settled each**: bodies of the binding/block forms -- a `block` or `catch` is
  never single for sure, its value may come through an exit fired anywhere inside (ironclad's
  `loop ... finally (return (values a b c))`) --, `if` (a missing else is a cleared nil), the
  protected form, exit values, `handler-case` parts, `restart-case` clauses, `typecase` clauses.
  `with-simple-restart` is a block too: its restart answers `(values nil t)`. `cond`/`case`/`and`/`or`/
  `when`/`dolist`/`do-symbols`/`loop`/`prog1`/... are EXPANDED first -- only the expansion shows a `cond`'s
  fall-through nil or a `prog1`'s temporary -- while `dotimes` keeps its form (the wasm counted loop
  and the JVM typed loop read it).
- Where it runs: every top-level `defun` (`settleDefunTails`, gated on `usesMv` -- a consumer-free
  program stays byte-identical); every `lambda` as the backends compile it; the built-in wrappers
  (`settleWrapperLambdas`); an int-fusion-inlined local function or defun gets its clear at the
  fused call site (`clearedForm`, [wasm-int-fusion.md](wasm-int-fusion.md)); every consumer's
  producer; a `:no-error` protected form. `TailMode`: `PUBLISH` (the interpreter; a macro form keeps
  its shape because the macro-time purity walks read stored bodies), `PUBLISH_AND_CLEAR`, `CLEAR`.
- Every rebuild carries the original's source position (`SourceProvenance.inherit`,
  [[source-positions]] "Half 2"; `RontoLispCliTest.aMalformedFormKeepsItsLineWhenTheProgramAlsoTriggersALibrarySplice`).
- **Trap: a recognizer of a body's shape has to read a settled tail** (`LispMacroExpander.clearedForm`
  peels both clears). One that does not falls back without a word: the start-up image's instance maker
  ([startup-image.md](startup-image.md)) cost 621 B of hello-servlet's Worker that way.
- Residue, by construction: a program REDEFINING a `cl` function to answer several values is
  classified by the name (one value).
- Cost: a program without a multiple-value operator is byte-identical. With one, the settled
  `let`-temporary tail costs nothing measurable on the JVM, and on wasm the same as a bare tail once
  the generic helpers' i31 head landed (`.kb/wasm-int-fusion.md`).
- **The clears left in a wasm module are not worth joining** (2026-12-24, hello-clack, whose consumers
  sit behind the funcall dispatcher): 943 at `--optimize=size` in 699 of 3,311 functions, 1,875 by
  default, 4 B each; hoisting one out of both arms of an `if`, moved up over code that touches
  neither the channel nor a call, joins 20 and 146 of them.

## A store no consumer reads (wasm-GC)
**Invariant: on wasm-GC (every `--optimize` level but `off`), a store to the channel goes when
every path from it stores the channel again before reading it** (`am.ik.wasm.WasmDeadGlobalStores`,
behind the peepholes in `shakeCore`). A tail's settling clear is read only where a consumer's
producer reaches the function through tail positions, an `unwind-protect` cleanup's save and
restore only where what the restore puts back is read: in a program whose consumers call only
built-ins (a Java program: `java.lisp`'s `integer-decode-float` consumers), all of them go.
- The liveness is interprocedural: per function, may it read the channel before writing it,
  return or throw without writing it (least fixed point over the call graph); what is live
  after a call is what is live after the callee returns or throws. The module's entries leave
  the channel to each other only where one reads it before writing it; a host call may run one.
- **A save is a read only where its restore is live**: a local written only by `global.get;
  local.set S` and read only by `local.get S; global.set` (the cleanup emitter's) carries the
  channel's value, the least fixed point grown from none. **Traps**, both seen on spring-di: the
  peephole makes an empty cleanup's pair `global.get; local.tee S; global.set` (a save whose
  store writes back what the channel held, not a read); a `local.tee` feeding a dead store
  becomes a `local.set`, so the sink takes the value with it. Miss one and the channel is live in
  most of the functions (spring-di: 15,071 of 37,157 stores dead before them, 35,924 of 35,926
  after).
- **A region's shared landing is walked once a way** (2026-12-24): its cleanups stand behind both the
  normal exit and an exception ([wasm-landing-pad-refresh.md](wasm-landing-pad-refresh.md), "The
  rethrow"), and what an exception goes on to is not what the normal exit does. An exception's way
  has nodes of its own (`landings`, `split`), a landing in a landing both of each, and a save slot
  used there alone is two. Miss a landing and the channel is live behind it, then in most functions:
  with those that hold a region refused, 48 of 848 on `spring-boot-rest-client`'s Worker, 55,175
  stores stayed instead of 29,749 and the module was 44,667 B larger.
- **A struct field can be a save slot too** (2026-12-17): a field every `struct.set` of which is fed by `global.get G` and every `struct.get`/`get_s`/`get_u` of which feeds `global.set G` is a save slot in the heap; a read that goes anywhere else fouls it. Its restores' liveness is module-wide (`Program.heapLive`: live if any live restore reads the field), and one restore live keeps every save reading the channel. A dead save deletes its `global.get` and turns its `struct.set` into the `drop` of its reference; a dead restore turns its `global.set` into `drop` (the `struct.get` stays). The JVM keeps its clears.
  - Measured 2026-12-17: the closed Spring Workers (`--optimize=closed`, one thread) have no async frames and no channel global at all: 0 `struct.set` / 0 reads (hello-mvcfn 2,458,083, rest-controller 2,952,891, spring-boot-webmvc 7,177,494 B). The size-level hello-mvcfn Worker (`--no-wasi --optimize=size`, 6,039,721 / gzip 1,707,510 B) holds 4 `struct.set(73,3)` of its 1,509 channel reads, not the 6,219 / 6,665 of 2026-12-08, and its one restore is live (an await caller reads the channel), so its bytes do not move. mvcfn Preview 1 620,732 -> 610,556 (182,545 -> 181,008 gzip), its component 748,410 the same. Pinned by `WasmDeadGlobalStoresTest#aHeapSaveSlotIsDeferredLikeALocalOneAndGoesWhereItsRestoreIsDead`.
- **A body no entry reaches reads nothing** (`WasmTreeShaker.reachableBodies`; 2026-12-10): the
  pass runs in front of the shake, and an `async-defun`'s wrapper reads the channel behind its
  body, which it calls through the funcall dispatcher. One such wrapper the shake was about to
  drop made the channel live after every function the dispatcher calls: in the rest-controller
  Worker 9,674 of 36,124 functions (6 without `java.lisp`'s two unreached wrappers), 5,904
  clears and 169 saves kept. Raw / gzip -9: that Worker 4,372,632 / 1,396,198 -> 4,340,522 /
  1,388,452 (no clear left), its `WebMvcApplication` 5,153,501 / 1,626,428 -> 5,117,530 /
  1,619,121, hello-mvcfn-spring's 4,237,674 / 1,363,728 -> 4,206,998 / 1,354,464, the lite one
  474,158 / 163,221 -> 466,916 / 161,246; spring-di, whose wrappers run, the same bytes.

Measured 2026-12-07 (raw / gzip -9): spring-di Preview 1 4,615,432 -> 4,472,403 (1,578,292 ->
1,553,093), `--optimize=size` 3,400,217 -> 3,306,984 (1,265,646 -> 1,243,804), the component
4,622,408 -> 4,479,351, at size 3,406,503 -> 3,313,242; hello-mvcfn-spring's Worker 13,824,605
-> 13,799,169 (2,922,813 -> 2,915,447); the ci-spec corpus -2 KB (consumers everywhere, and run
-time `eval`), its output the same. Pins: `WasmDeadGlobalStoresTest`, `WasmTreeShakerCorpusTest`,
the `multiple-values-*` ci-spec cases.

## The interpreter's value-count register
**Invariant: on the interpreter the channel reflects the LAST value-producing step, exactly -- a
native implementation's value-count register.** Every primitive step that is not a publish and not
a call of user code clears it (`Environment.clearSpill`, `LispEvaluator.singleValue`): an atom (a
symbol read reads the channel first, which is how the snapshot works); a closed argument list; a
built-in's return unless it `passesValues`; a constructing special form (`setq` answers ONE value
however many its value form produced).
- **A new `LispFunction` that publishes or passes values must say so** (`passesValues`), or its
  extra values die at its own return. A callback the built-in ran may have published; the built-in's
  answer is one value regardless.
- NOT `await`: it publishes the values its future settled with (`.kb/async-await.md`, "Multiple
  values"); `%async-run` answers one value, its future.
- A form that merely passes a sub-form's value on leaves the channel to that sub-form. That includes
  the last form of an `or` on all four backends (`LispMacroExpander.expandOr`): `(or nil (values 1
  2))` answers both values as CLHS 7.4 says.

## Through `eval`
The interpreter's `eval` settles its form's tail as a function return does (`.kb/eval-runtime.md`,
`evalDatum`). `_eval` keeps the channel exact itself (`.kb/eval-runtime.md`, "The built-in macros",
Values); its consumers are compiled helpers over a closure (`%eval-values-of`). Pinned by ci-spec
`eval-binds-specials-by-name-and-answers-its-own-values`.

## One register per thread
**Invariant: each thread that runs Lisp code has its own channel** on the two multi-threaded
backends; the WASM tiers are single-threaded (the component's tasks suspend only at an `await`,
which publishes afresh).
- Why: async bodies, `make-thread` threads and served requests run in parallel with `main`, and
  every primitive step (interpreter) or function tail (JVM) writes the channel; through ONE register
  a sibling cleared the values between a callee's publish and its consumer's read (8 threads x
  20,000 `multiple-value-bind`s failed on every run), and an async body's values were lost between
  its tail and its future.
- Interpreter: `ValueCountRegister` -- the creating thread keeps a plain field behind one
  `Thread.currentThread()` compare; every other thread a `ThreadLocal`.
- JVM: `JvmMvChannel`, under `lispOnOtherThreads`, the one gate the special-binding representation
  also follows (`.kb/dynamic-special-variables.md`, "One thread"; it includes every thread a HOST
  calls in on -- a jvm-export, the java: bridge, callbacks). The OWNER keeps its register in the
  middle slot of `_mvBox` (a 64-slot `Object[]`), every other thread the `_mvTl` ThreadLocal. The
  owner is the first thread into `main`'s prologue or a jvm-export wrapper, claimed once
  (`_mvClaim`) and never moved: a moved claim strands the values the old owner just published. A
  war's handler claims nothing (each request is a fresh virtual thread, so the first would hold the
  claim dead). Every emission goes through `ctx.mvChannel`, never `globalFields` directly. Any other
  program keeps the plain static field, byte-identical. Pinned by
  `JvmExportTest#anExportCalledOnSeveralThreadsKeepsEachCallsMultipleValues`.
- Why a box and not the static field: every non-owner reads `_mvOwner` on every access, and the
  owner writing a register among the class's statics invalidated that cache line under them.
- Why an owner fast path: a `ThreadLocal.set` on EVERY write doubles fib 34's time.

## The REPL echo is a consumer
`LispEvaluator.evalValues(form)` is the ONLY multiple-value entry point outside the macro expander.
A SYNTACTIC producer is echoed wrapped in `multiple-value-list`; anything else is evaluated
UNWRAPPED with the spill cleared first and read back after, so a top-level `defun`/`in-package`
still evaluates at top level. Resolution runs ONCE: package resolution is not idempotent under a
`:shadow` package. `ReplBuffer.eval` echoes EVERY form (as SBCL does); `PlaygroundRepl.eval` the
LAST. Remaining difference from SBCL 2.2.9: `print` omits CL's leading newline / trailing space.

## Documented deviations
- A program's own `defun` of a `cl` function name answering several values is one value on the
  compile paths ("A tail settles the channel", residue).

## Wiring points
`FreeVarAnalyzer` both walks (expand before walking); `UserMacroExpander.expandAll` +
`LispMacroExpander.rewriteLocalCalls` keep the mv-bind variable list verbatim;
`SchemeLowering.exitGuardValue` and `SchemeValueCount` (a Scheme loop's leaf that may answer other
than one value leaves through a `return-from`).

## Tests
`ReadLineValuesFixture`; `ThreadTest`/`JvmThreadTest.eachThreadHasItsOwnMultipleValueChannel` and
the `AwaitValuesMatrix.CONCURRENT_PROGRAM` tests; `JvmExportTest#theFirstThreadToCallAnExportOwnsTheChannelForGood`;
`LispEvaluatorTest` (`evalValues*`, `evalMultipleValue*`, `evalNthValue`,
`evalUnwindProtectCleanupKeepsTheProtectedFormsValues`,
`evalSyntacticMvProducerTailPublishesThroughAFunctionReturn`,
`evalSyntacticMvProducerTailPublishesThroughALambdaReturn` (+ JVM/wasm twins and the
`mv-producer-lambda-tail` ci-spec case), `evalMultipleValueConsumerClearsTheSpillChannel`,
`evalValuesAtTopLevelIgnoresValuesPassedAsAnArgument`,
`evalMultipleValueChannelIsExactInSingleValueContexts`);
`LispPreludeLibraryTest.everyFunctionThatAnswersSeveralValuesIsKnownToTheTailDiscipline`;
`RontoLispCliTest.theSchemeReplEchoesThroughTheSchemePrinter`, `ClPpcreE2eTest` (`(scan "abc"
"xyz")` is `(NIL)` on every leg); `RontoLispCliTest.replEchoesEveryValueOnItsOwnLine`;
`JvmLispCompilerTest.compileAndRun*` and `WasmLispCompilerIntegrationTest` twins
(`*MultipleValueChannelIsExactInSingleValueContexts` is the shared matrix, one program:
`MultipleValueContextsFixture`); ci-spec
`multiple-values-core`, `multiple-values-single-value-contexts` (SBCL's answers),
`floor-family-function-object` (+ `evalFloorFamilyFunctionObject*` and twins),
`unwind-protect-values` (adds `--component`), `mv-producer-function-return` (its
`find-symbol`/`intern` rows probe a USER symbol because a non-literal name's runtime status diverges
between interpreter and compile paths), `split-sequence-residue-features`,
`rontolisp-package-introspection`; scheme-spec `multiple-values`. The unwind-protect pins run a
cleanup-shape x exit-shape matrix. Caveats: compiled `print` returns nil; JVM argument evaluation
order inside one call differs -- side-effect assertions go through `setq` in separate top-level
forms.
