# Declarations: no-op semantics, declaration-driven array emission, eval-when, check-type/assert

Declarations are NOT pure no-ops: on wasm-GC a `(declare (type ...))` (or a `defstruct` slot
`:type`) drives single-arm array-access EMISSION, an integer range (or a `the` of one) a raw
value with no fallback ("Declared integer ranges" below) and a float type an f64 local and raw
float arithmetic ([wasm-unboxed-locals.md](wasm-unboxed-locals.md), "Declared floats"), and a
structure's name in a `(the structure form)` under one of its slot readers the read with no miss
([defstruct.md](defstruct.md), "A call of a predicate or a reader is the primitive"); on the JVM
a `(declare (type double-float ...))` routes arithmetic onto the unboxed IEEE path
([jvm-double-arithmetic.md](jvm-double-arithmetic.md)), an integer range makes a fused leaf a
cast with no bail and an array type makes a fused read or store take its representation's arm
("Declared integer ranges", "On the JVM"). A `special` declaration is semantics on
every backend but `--no-gc`, scoped as CLHS 3.3.4 scopes it
([dynamic-special-variables.md](dynamic-special-variables.md)); the interpreter and `--no-gc`
ignore every other declaration. On wasm-GC a function body head's `(declare (optimize
(speed 0)))` has that function written at the speed levels as the size levels write every
function (`compiler.DeclaredOptimize`;
[optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A function written
for its bytes"). At the size levels every function is so already, and the declaration says only
that no dispatch of the function grows (`WasmTabledArms`).

## The false-declaration policy (all backends)
**A declaration may change EMISSION, never the RESULT of a correctly-declared program -- and where
a backend TRUSTS a declaration, a FALSE one becomes a DETERMINISTIC error at the site the trusted
representation meets the contradicting value, never a silently coerced or wrong value.**

- wasm-GC: an uncatchable `ref.cast` TRAP at the access (a checked signal would cost the dispatch
  bytes the feature removes); for an integer range the cast or an `unreachable` at an unbox or a
  store, for a float the cast at a store, a parameter's entry or a routed read, for a structure
  the cast at the slot read (the speed levels; the size levels' call signals the `type-error`). JVM: a
  `checkcast java/lang/Double` (`java/lang/Long` for an integer range) failure, surfaced as a
  CATCHABLE Lisp error -- catchability is a side effect, not a promise. One softening on both:
  an integer LITERAL assigned to a declared float variable widens at compile time.
  Interpreter and `--no-gc` are the oracle for CORRECTLY-declared programs only.
- A falsely-declared program DIVERGES across backends (CL: undefined behavior), documented in
  `doc/*/reference/macros/declare.md`. Coercing through `_dbl` was rejected: silently WRONG data,
  still divergent.

## What ships
Seven `LispMacroExpander` expansions (no per-backend codegen), in `PackageRegistry.CL_MACROS` with
`expandBuiltinMacro` cases so `macroexpand-1` works:

- `declare`/`declaim` -> `nil`, arguments never evaluated or validated; `proclaim` -> `nil` behind its
  evaluated argument ([argument-evaluation-order.md](argument-evaluation-order.md));
  `the` -> its value form. A wasm classifier reading a form before expansion
  must read through `the` (`WasmIntFusionCompiler.withoutThe`), or a declared integer loop loses
  the bare one's code (5x slower measured); the JVM's need not (same time either way).
  `eval-when` -> "An eval-when's position" below.
- `check-type` -> `(error 'simple-type-error :datum .. :expected-type 'spec ...)`, so `(type-error
  (c) ...)` catches it; the spec is printed at EXPANSION time, the place as written (below), and a
  computed string operand runs once the check has failed. **The report is rendered at the
  signal** ([error-handling.md](error-handling.md), "The condition floor"): a run-time `~s` kept
  the format renderer in every program that could reach a `check-type` (115,034 -> 19,257 B for a
  `.class` reaching `integer-decode-float`). Outside EH mode on wasm-GC no report is built. The
  expansion runs AFTER the whole-program gates, so the gates name `check-type` themselves
  (`constructsInstance`, `constructsCondition`, `ConditionTagScan`, wasm's `usedLayoutTags`). Pin:
  `LispMacroExpanderTest#conditionNarrowingCollectsLiteralTagsAndDeclinesTheRenderer`. In restart
  mode the same error sits inside a `store-value` retry loop (see the section above).
- **Its test is the literal `typep`'s** (`expandCheckType(cons, registry)`, the compilers'
  `ctx.closRegistry` or the interpreter's live one, [interpreter-expansion-memo.md](interpreter-expansion-memo.md));
  the no-registry overload serves passes that run no class test. A false refusal is the risk, so
  `checkableTypeSpec` widens, in a positive position, what `typep` answers empty on purpose
  (`generic-function`, `structure-class`, `logical-pathname`, `extended-char`); an undefined
  specifier and `restart` (a cons here) still pass, and SBCL's run-time error is not copied because
  a class can be defined at run time on a compile path. Measured as 140 specifiers x 55 values on
  all four against SBCL 2.2.9. Deliberate differences from SBCL: the binary32 float subset, the
  string name collapse, `standard-class` on a struct's class, `standard-object` on a condition, the
  `t` stream designator, a package being a keyword.
- `assert` -> `(if test nil (error ...))`, after the gates, which read its datum as that `error`'s
  ([error-handling.md](error-handling.md), "cerror, signal-operator function values, runtime type
  dispatch"); in restart mode with places it is a `tagbody` retry
  whose `store-value` restart stores into every place ([error-handling.md](error-handling.md),
  "The correctable operators in restart mode"); no `continue` restart; the lite form drops the
  places list.
- **A report names the place and the test as written** (`macro/WrittenReports`), whatever stands there when
  the operator is expanded: the expansion of a macro or a symbol macro, the `funcall` of a local function,
  an operand inside its `%check-` call. The text stands in the form: the message as an `assert`'s datum,
  `(%report-subject "The value of place" [string])` as a `check-type`'s string operand (not in `%place`,
  which means restart mode). Two writers:
  - `keeping`, in a walk that changed how the form prints: `UserMacroExpander`, the symbol-macro and the
    `flet` rewrites (all three the interpreter's too), `CallSiteWalk` (a JSON call, a folded `make-pathname`
    or `boundp`, ...). **Only a walk that knows the shapes may call it**: in `(let ((assert (f x))) ...)`
    nothing is asserted.
  - `compiler/ReportTexts`, over the program the JVM or the wasm-GC backend has just resolved, where a name
    prints as the interpreter's does: every form without a text yet, before the backend's own rewrites.
  - Not covered: a spelling only the resolution makes the home's (`uiop:` for `uiop/stream:`, `flex:` for
    `flexi-streams:`, `rontolisp::json-parse`), a `(find-package :k)` the resolver folds, and what a walk of
    its own makes of a test (the `%operator-function` of an `fdefinition`). Measured 2026-12-27, each `(print X)` of ci-spec as a failing `(assert (and (f) X))`: 23
    of 6,454 reports are not the interpreter's on the JVM and on Preview 1 (15 spellings, 6 packages, one of
    each walk), 753 of 6,436 without the two writers (JVM).
  - Bytes: a form that prints as written gives the same module. hello-clack 340,846 / 175,352 (raw / gzip
    -9), hello-ningle 711,204 / 348,077, httpbin 73,539 / 38,331 and spring-di 1,034,688 / 625,684 are the
    same bytes. Elsewhere the literal is the source's print, the longer one where a macro call prints longer
    than its expansion.
  - Pins: ci-spec `correctable-operators-store-value-restart`,
    `NoGcWasmCompilerTest#emitsPlainMvpModuleWithNoGcTypesImportsOrMemory`.

## Declaration-driven array emission (wasm-GC only)
A rank-1 `aref`/`(setf aref)`/`length` site whose array representation is pinned emits that ONE
accessor behind a trapping `ref.cast` instead of the inline 4-way dispatch chain (196 B per rank-1
`aref` site, 232-1540 B per `%aset` site; 21.1% of chipz `zlib`'s instruction bytes at
`--optimize=size`). In a closed module the type-test fold (`.kb/wasm-ref-type-fold.md`) already
prunes most arms, so a pin there buys speed and the reads nothing pinned before (13,217 -> 12,765 B
for a fully declared Java zone reader).

`compiler.DeclaredArrayTypes` maps a specifier to a `Kind`: `U8`/`U16`/`U32` (only with an
explicitly rank-1 dims spec: an unknown-rank spec could be a rank-n GENERAL array), `FLOAT`,
`GENERAL`. **A string specifier and a character element type map to NOTHING**: a string is the
immutable `TYPE_STRING` or a marked general character array (`copy-seq`/`subseq`/`make-string`), so
a cast to `TYPE_STRING` trapped on a correct declaration (plump). A bare `vector`/`array` proves
nothing; `(vector t)` and `(simple-array t (*))` prove `GENERAL`. **A packed kind is the
representation only of a `simple-array` (`Pin.simple`, `Pin.provesRepresentation`)**: an adjustable,
fill-pointered or displaced array of a packed element type is a general array, so the packed cast
trapped on a correct `(vector (unsigned-byte 8))` / `(array double-float (*))`. wasm's
`arrayPinOfExpr` answers only a pin that proves the representation; the weaker facts (a non-string
array: `provesArrayValue`, `nonStringArefStore`, a `let` init) read the raw pin, and a `let` whose
declaration proves none takes its init's (`(make-array 3 :element-type '(unsigned-byte 8))`). The
JVM keeps the packed kind of a non-simple pin: its pinned arm bails on another shape. Measured
2026-12-03: narrowing changes no byte of the chipz `zlib`, ironclad (sha256 + hex) or cl-base64
encode modules, nor of the ci-spec corpus or any standalone case (their non-simple declarations
reach no pinned site), so a site that tests the packed type and falls back was not built; a hand
loop over a `(vector (unsigned-byte 8))` parameter is now an undeclared one (2,565 -> 2,617 B;
100,000 x 300 stores 69-82 -> 152-170 ms, reads 68-81 -> 98-103 ms). Pin:
`ArefRankAndSubscriptChecksFixture.ORDER_SOURCE`'s `ao-nv`/`ao-nf`/`ao-n32`/`ao-n16` row.
Specifier symbols resolve through the deftype table including an all-`&optional` deftype's DEFAULTED expansion
(`LispMacroExpander.defaultedDeftypeExpansion`; the unsupplied-optional default is `*`).

Four sources (`WasmArrayCompiler.arrayKindOfExpr`):
1. A declared lexical variable (`Ctx.declaredArrays`, scoped like `Ctx.locals`; body-head and
   `let` declarations, bound AND free -- a lambda list's generated `let*` prologue leaves parameter
   declarations free). Not specials, not at top level, not in async bodies.
2. A binding INITIALIZER this compile chose a representation for (`initExprPin`): a literal packed
   `make-array`, a `make-array` with NO `:element-type` (`GENERAL`, not with `:displaced-to`), a
   slot-typed accessor call, a kinded outer variable -- only while the body never reassigns the
   name. **An `:element-type` known at run time proves nothing** (`isRuntimeElementType`): read as
   `GENERAL`, the first access of a `(make-array 2 :element-type et)` holding bytes trapped (ci-spec
   `runtime-element-type-make-array`). Without the pin `(setf (aref v i) x)` on a
   `make-array`-bound `v` asked `stringp` per store (11% of a Starlark `list(range(n))`). **Every modify form assigns**
   (`macro.AssignedVariables.collect`: `rotatef`, `shiftf`, `(setf (values ..))`, not
   `setq`/`setf` alone), or the cast stays on a variable handed another array and a correct
   program traps; pin `swap-made` in
   `WasmLispCompilerIntegrationTest.declaredArrayTypesEmitSingleArmAccessorsWithoutChangingResults`.
3. A `defstruct` slot `:type` read through its accessor (`ClosRegistry.registerStructSlotType`, a
   side table; `LispLayout` stays type-free). Trusted only while the accessor's generated body is
   the ONE definition the call can reach: off under `--dynamic` and for a name defined more than
   once (`Ctx.duplicatedDefunNames`).
4. A `(the spec expr)` wrap at the array position.

- **A `GENERAL` site takes the inline arm of an unpinned vector at the speed levels**
  (`.kb/adjustable-arrays.md`, "What an element access costs"), in and out of EH mode; what the
  arm refuses is checked as an unpinned read's is. A general-array move: 66 -> 9 ns (undeclared
  21-25). The JVM reads a pin for its fused reads and stores and its string arm ("On the JVM").
- **The checks before the access.** A packed-kind site tests the ONE type inline and calls
  `_arr_check_rank` only when it fails (`emitKindedCheckRank`; the unconditional call was 9% of an
  ironclad PBKDF2 component). A subscript whose SHAPE answers an integer skips `_idx_chk`
  (`WasmIntFusionCompiler.answersInteger`).
- **A fused read takes the pin too** (`.kb/wasm-int-fusion.md`): a DIRECT read casts like the
  unfused one, so a false declaration traps there as well; a general array whose elements are
  integers by the pin is read with no bail ("Ranges, and sites with nothing to bail on" there). A
  constant's packed vector (`WasmArrayCompiler.constantArrays`) is a fused read's kind only, never
  `arrayKindOfExpr`'s: its global is nothing before the definition ran, which the unfused read must
  keep reporting as the generic read does.
- **A pinned packed store takes a raw subscript** (`WasmArrayCompiler.emitRawSubscriptAset1`,
  `WasmIntFusionCompiler.tryCompileRawSubscript`): subscript as i64, then the value, then the
  direct read's checks. A 50,000,000 sieve 8.9 -> 1.8 s on wasm (JVM 2.9 s). **The `GENERAL` kind
  too** (`emitSimpleVectorAccess` with a raw slot); its value stays boxed. Pins:
  `ArefRankAndSubscriptChecksFixture.ORDER_SOURCE`'s `ao-d8put` and `ao-dtput` rows.
- **nil and a general array's elements** (what the Java front end declares, `.kb/java-frontend.md`,
  "Numbers"). A declaration pins a `DeclaredArrayTypes.Pin`: the kind, `orNull` (`(or null X)`;
  an `(and ..)` admits nil only where every pin does) and, for `GENERAL`, the element integers
  (`elements`): CLHS's `type` declaration of an array type makes every element read of the
  EXPRESSED element type, so `(simple-array (signed-byte 64) (*))` is a general array of integers.
  An element access checks nil before the cast, after the subscript and a store's value, so it
  takes the kind either way; what reads the kind alone takes it only of a surely-array value
  (`Pin.arrayKind`: a packed `length`, `provesArrayValue`). Pins:
  `ArefRankAndSubscriptChecksFixture.ORDER_SOURCE`'s last rows (every backend and level); java-spec
  `the-run-time-raises-the-language-s-exceptions`.
- A `replace`/`fill` whose DESTINATION is pinned non-string calls the array-arm-only shared runtime
  (`provesArrayValue`, [sequence-op-runtimes.md](sequence-op-runtimes.md)). That predicate also
  answers on the WEAKER fact "an array of some representation" (`Ctx.arrayLocals`) --
  **`initExprPin` must keep refusing those**: it picks an accessor and a wrong rank is a wrong
  accessor.
- Emission at EVERY optimize level, in the generic (array, index, value) order; a false declaration
  may observe index/value side effects before the cast traps -- inside UB.
- **A parameter pinned to a packed kind is cast once** (`WasmPackedViews`, the speed levels): a
  required parameter a declaration pins to a simple array of `(unsigned-byte 8|16|32)`, not nil's
  stand-in, an ordinary local the body never assigns (`AssignedVariables.assigns`: a
  store through `aref` or a struct accessor is no assignment of it) and accesses twice, an access
  in a loop counted twice, is cast where the function starts into a `(ref null T)` local of a
  run of its own (`Ctx.packedViews`, by the parameter's slot, so a binding that shadows the name
  has none). `WasmPackedViews.push` writes that local at every site of the kind where it wrote
  `local.get; ref.cast`, and `evalArray` hands a site the parameter's own slot. **Why**: the
  engine tests an `eqref` local's type at each cast and merges none (twelve instructions, four
  loads), and a site in a module that reports bounds casts twice. **A false declaration traps
  at the entry** where it trapped at the first access; nil passes the cast (`ref.cast (ref null
  T)`) and is answered where it is read, as before (a library's unread nil). Measured
  2026-12-24 (wasmtime 51): ironclad PBKDF2, 40 derivations of 4096 rounds, 5.68 -> 4.12 s of
  CPU at the median, 4.69 -> 3.29 at the best (alternating, load 43-57); `update-sha256-block`
  20,630 -> 20,101 B (190 fewer casts), a module of `xor-into` alone +11 B (three vectors read
  once each in a loop: three casts and a run of locals for six casts fewer). Left as they were:
  a `let` binding, a struct slot's accessor (`(sha256-block state)`), the size level. **A
  constant's table is held the same way** ([wasm-int-fusion.md](wasm-int-fusion.md), "Ranges,
  and sites with nothing to bail on", its constant arrays). Pins:
  `WasmLispCompilerIntegrationTest.declaredArrayTypesEmitSingleArmAccessorsWithoutChangingResults`
  (an unread general vector traps at the entry and answers at size; nil unread answers; a
  lambda's parameter of the name has no view).
- **A declared dimension bounds a subscript its range proves below it** (`Pin.length`, the one
  dimension `(simple-array element (n))` spells; not of nil's stand-in): a fused direct read
  (`ArefLeaf.length`, a constant's own length as before) and a raw-subscript store of a packed
  vector then make no comparison of their own, in a module that reports bounds too. A vector
  shorter than its declaration says is a false declaration, trapped by the engine's check where
  the report stood. Every level. Measured 2026-12-24 (wasmtime 51): the ironclad component
  1,049,797 -> 1,042,309 B (gzip 239,426 -> 238,400), `update-sha256-block` 20,101 -> 17,677,
  `sha256-expand-block` 376 -> 254 (its store keeps the comparison: a counted variable's range
  holds the value it leaves the loop with); no function grew; 20,000 message schedules 98.9 ->
  69.8 M fuel; a PBKDF2 derivation's CPU time within the noise of a machine at load 68-94. Pins:
  `WasmLispCompilerIntegrationTest.declaredArrayTypesEmitSingleArmAccessorsWithoutChangingResults`
  (the budget; a vector of two declared four traps).
- **`(simple-array double-float dims)` with the rank spelled** is read beside the pins
  (`DeclaredArrayTypes.doubleArrayRank`, any rank): the variable is unpacked once where the
  declaration holds and its element accesses are raw f64 ([wasm-unboxed-locals.md](wasm-unboxed-locals.md),
  "Declared arrays of doubles"); a false declaration traps at the unpack.

## Declared integer ranges (wasm-GC; the JVM)
**A variable or a `the` value a declaration gives an integer range within i64 is taken raw: a
fused site unboxes it with no bail, so a site with nothing else to bail on has no fallback.**
What the Java front end lowers every `int` and `long` operation to (`.kb/java-frontend.md`,
"Numbers").

- **Which specifiers** (`compiler/DeclaredIntegerTypes`, over `macro/IntegerTypeRange`):
  `(signed-byte n)`, `(unsigned-byte n)`, `(integer lo hi)`, `(mod n)`, `bit`, an `(and ...)` of
  them and a `deftype` alias, bounded within i64 at both ends. **`fixnum` proves no bound**: its
  `typep` is `integerp` here, so `(the fixnum (expt 2 70))` is a true declaration and must answer.
  Only the long form `(declare (type spec var...))` at a body head is read. Every binder but `let`
  shadows the name (`WasmShadowedNames`), or an outer declared array of the same name traps on the
  cast. `let*` puts every declaration in its innermost `let`, so an outer binding's is free there,
  its reads trusted and its slot not kept raw.
- **A trusted leaf** (`ExprLeaf.trusted`): a declared variable no raw local holds, or a `(the spec
  X)` of a leaf. `emitTrustedUnbox` checks only what the representation does not prove, then
  `unreachable`. It is not a guard of an order boundary (`pendingGuard`).
- **An exact local over a declared range** (`RawLocal.declared`): a declared `let` binding or
  required parameter, only where nothing captures it, only `setq`/`setf` assign it (an `incf` or
  `decf` of it is one) and it is **read
  mostly raw** (`DeclaredIntegerTypes.readMostlyRaw`, the JVM's rule too): every other read boxes it
  again, past the fixnum range an allocation each. Measured: every declared variable raw beat none
  (Booking 1,143,837 -> 1,136,369 B), the rule beat that (1,133,686), every declared parameter raw
  was worse (1,143,772). A store checks the range unless the value's range is within it
  (`emitStoreCheck`), a boxed value's in the arm of each representation that does not prove it
  (`emitShadowStore`). On wasm a binding that would be a dual local is exact too, and so is a
  binding or parameter nothing assigns that is read raw twice, its boxed reads the box it came in
  ([wasm-unboxed-locals.md](wasm-unboxed-locals.md), "The exact flavour").
- **A false declaration traps where the trusted value is taken** -- the unbox, the store -- and
  never yields a wrong value: no range is used before its check. The interpreter reads none of
  these. The size level reads a declared fixnum binding (`Range.fixnum`) never assigned, and only
  where every use is an operand in a comparison (10 or more): that binding is an exact
  `RawLocal.declared` there too, unboxed once with its range check, and each comparison is one i64
  compare instead of the generic wrapper call. It saves 1,315 comparison sites on rest-controller
  `Application` (499 + 380 + 372 in `%string`/`%equals`/`%hash`'s arm searches, 64 in another
  searched dispatcher): 2,196,006 -> 2,193,958 B raw, 1,068,526 -> 1,066,364 gzip -9 -n.
- Pins: `WasmLispCompilerIntegrationTest.fusedLocalFunctionsAndUnboxedLocalsMatchTheGenericPath`
  (`testsupport/DeclaredIntegerProgram` on P1 and the component, fixnum included; two false
  declarations that trap), `.declaredArrayTypesEmitSingleArmAccessorsWithoutChangingResults` (the
  lambda that shadows); `JvmLispCompilerTest.aDeclaredIntegerLeafIsCastAndAMethodWithNothingElseToBailOnHasNoFallback`
  (both levels, a handler-case variable, a false declaration caught); ci-spec
  `declared-integer-ranges-answer-what-undeclared-code-answers` (the four backends).

### On the JVM
**A leaf the declarations prove an integer within `long` is a `Long`
(`.kb/core-representation.md`): the fused method takes it with a cast, and a method with nothing
else to bail on has no fallback, no `ArithmeticException` handler and no all-Double path.** The
JVM uses no range, so it checks none: an integer outside its declared range is computed as
undeclared code computes it (diverging from wasm's trap); a non-integer fails the cast, a
catchable `type-error`, and so does an integer past `long` an exact local stores
(`.kb/jvm-int-fusion.md`, "Exact locals").

- **What is trusted** (`JvmIntFusionCompiler.declaredLong`): a variable whose declaration is its
  binding's own -- `Ctx.declaredIntegers` maps the name to the binding it resolved to (`bindingOf`),
  so a binder that shadows it without knowing the map (a handler-case variable) is untrusted. A
  `(the spec (aref a i))` is the aref leaf where a declaration pins the array, else an opaque
  leaf (`.kb/jvm-int-fusion.md`, "Packed aref leaves").
- **An array type** (`DeclaredArrayTypes.Pin`, `Ctx.declaredArrays` under the same binding
  rule): a fused read or store takes the pinned representation's arm and bails for anything else
  (`.kb/jvm-int-fusion.md`, "Declared arrays") -- trusted nowhere, so a false one answers what
  undeclared code answers. Trusted in one place: `(setf (aref var i) v)` of a pinned variable has
  no string arm, so a string there fails the store, a catchable error, where wasm traps.
- **The cast stands behind its own `instanceof`** (`emitTrustedCheck`): a bare `checkcast` made
  `Sieve` 0.8 -> 1.5 s under the Graal JIT (Oracle GraalVM 25's default); C2 runs either alike.
- Measured: `Zone.class` 271,493 -> 260,065 B, handlers 196 -> 75; times within noise -- C2 and
  Graal already prune the cold fallback and scalar-replace the boxes.
- **Not taken: range proofs that drop `Math.addExact` and the other checks.** The checked
  operations left in a declared Java program's classes are mostly library Lisp, and a range used
  would need the range checked.

### The run time's own Lisp
**A library function of ours declares the numbers it holds where a program's loop runs over them, and
speed 0 where none does** (`regex.lisp`, `java.lisp`, `localtime.lisp`, `uri.lisp`, 2027-01-01;
`url.lisp`, `http-server.lisp`, `http-reactor.lisp`, `unicode-normalization.lisp`, `usocket-names.lisp`,
`usocket-wait.lisp`, `format`'s renderer, `search`, `equalp`, `%octets-to-string`, the expansions'
`%subseq-runtime`, `%replace-runtime*`, `%parse-integer-runtime`, `%typep-compound-runtime`, `%jdk-tests`,
2027-01-02). At
the speed levels an operation on an undeclared number is its arms in line, and a number handed on is a
box.

- **Which type.** `(signed-byte 31)` is the range of an `i31`, so its read is the cast alone, 6 B: a
  position, a character's code, a group's number, a place in the compiler's own texts. Any other range
  adds a check, and one past it a second arm (`(signed-byte 32)` 18 B). What can be any int of a program
  is `(signed-byte 32)`: a repetition's bounds, a format's width.
- **What is not declared**: a number a caller makes up -- Clojure hands a split's limit whatever its
  program wrote, where a JDK's answer is an exception and a false declaration traps -- until a check in
  front of it has told its range; a least length the study of a pattern multiplies (a bignum); the
  seconds of an instant and the sizes a damaged zone file tells; a `format` radix (`~37r` is no error
  here). A parameter's declaration holds from the entry: what a check settles is bound again behind it.
- **A loop is a `do`**: a `dotimes` keeps the declaration of its variable in the body, not where it is
  bound, and its count is compiled for twice.
- **Typed or speed 0.** Typed code stays in line and is no slower than the undeclared; speed 0 is the
  size level's code, about half the bytes and up to twice the time. An input's every position is typed, what
  runs once a pattern, a class, a zone or a file is speed 0, and so is what a host's call outweighs. Both:
  speed 0 for the maker of a closure, the closure typed (a lambda keeps its own speed). Where the generic
  operation is the loop, speed 0 is slower and was not kept: `equalp` 1.21 to 1.33, `search` 1.31 to 1.36,
  `%java-digits` 1.26, `%java-rotate` 1.19, `%java-replace-text` 1.13, `format`'s `~r` 1.46 and `~x` 1.28
  (with the two trades alone declined); with the whole of the size level's form, what `getClass()` and an
  annotation's read run (`%java-text-number`, `%java-text-placed`, `%java-text-sparse`) 1.3 and 2.3, and the
  seven functions every directive of a computed control runs (`%fmt-run`, `%fmt-step`, `%fmt-directive`,
  `%fmt-token`, `%fmt-params`, `%fmt-arg`, `%fmt-value`) 1.12 to 1.36: those declare `(speed 1)`.
- **At the size levels speed 0 changes nothing and a type can cost**: a declared number is computed with in
  line where an undeclared one is a call (`%http-percent-decode` and what it takes in 363 -> 481 B, the
  decoder of a body 1,393 -> 1,561), so what no loop needs typed is at speed 0 and not typed. The last store
  into a variable nothing declares takes in the store into a string (`%schar-set-runtime`) when the other
  stores are typed: an octet vector a function makes is declared too (`%http-utf8-encode` 386 -> 302 B). A
  decoder reads the bytes behind a lead byte only there: 0.95 of its time at speed 0, where it was 1.13.
- **The declaration is read at a function's head whatever its parameters** (`DeclaredOptimize`): through
  the `%fn-block` and the `let*` that binds `&optional` and `&key` ones. `FormatRenderer.read` puts it on
  every function of the renderer; one that loops over numbers declares `(speed 1)` and their types.
- **Measured**, raw / gzip -9 at the default level: spring-di 1,795,963 / 729,021 -> 1,739,243 / 718,549
  (the engine's functions 70,432 B -> 54,002 and its closures 29,047 -> 25,216, `%java-*` 62,138 ->
  43,506, the zones and the URIs 26,664 -> 10,282), Booking 408,369 / 156,441 -> 378,397 / 151,440, the
  shop 83,466 / 34,873 -> 78,914 / 32,355, hello-servlet 208,388 / 83,619 -> 200,646 / 82,063. The ci-spec
  corpus 5,448,554 -> 5,435,816 B, at off 18,148,923 -> 18,118,995. At size the corpus is the same file,
  spring-di 847,181 / 501,607 -> 847,050 / 501,591, the other programs the same bytes or up to 120 B
  less. A jar with the engine is 0.5 % larger. CPU of what was touched (`RegexBench`,
  `RegexCompileBench`, `UniProbe`, `JavaCold` among the artefacts of spring-di): 0.84 to 1.00.
- **Measured, the files of 2027-01-02**, as above: hello-clack 237,398 / 96,780 -> 212,032 / 91,578,
  httpbin 105,500 / 41,797 -> 96,481 / 40,408, hello-servlet 199,696 / 81,634 -> 189,390 / 79,719, Booking
  363,976 / 148,524 -> 354,381 / 146,451, zlib 76,819 / 30,299 -> 75,744 / 30,097, spring-di 1,721,668 /
  715,730 -> 1,718,228 / 715,522; none of 31 programs larger. At size none of 33 but zlib (45,415 ->
  45,418): hello-clack 136,445 -> 136,316, Booking 189,438 -> 189,190. CPU (`library.lisp`,
  `formats.lisp`, `JavaMoves` among the artefacts of spring-di): `parse-integer` 0.61 to 0.66, `subseq`
  0.88, the movers and searches of `java.lisp` 0.84 to 0.98, the rest 0.9 to 1.0; a compound type `typep`
  computes 1.09 (1,920 B for 2,196).
- **Measured, speed 0 as the whole of the size level's form** (2027-01-02, the same functions and some 60
  more: what makes a class's or a file's answer in `java.lisp`, the makers of `regex.lisp`'s closures, the
  paths of `LispPreludeLibrary`): hello-clack 203,818 / 89,341 -> 192,572 / 89,072, Booking 354,535 / 146,498
  -> 334,879 / 145,983 (with the library's `@Cold`), `formats.lisp` 60,352 -> 56,374, `RegexBench` 125,922 ->
  112,132; at size the same bytes. CPU, least / median in turn: twelve patterns searched, replaced and split
  1.00 / 1.00, compiled 1.05 / 1.06, `UniProbe` 0.97, computed controls 0.86 to 1.09, the movers of `java.lisp` 0.92 to
  1.03, its conversions 0.94 to 1.06. **Kept though slower**: a *compound* type specifier `typep` computes,
  90 -> 140 ns (`%typep-compound-runtime` 2,950 -> 1,804 B; with no declaration 3,864 B and the old time).
- **Not declared though true: the state of a search as a `simple-vector`.** In spring-di it was 7.4 KB less
  where the engine stores while an untyped store had an arm a representation (some 300 B; one call since,
  [adjustable-arrays.md](adjustable-arrays.md)); in a program of the engine alone 0.9 KB more, and 0.2 KB
  more at size, where the access is in line and the undeclared one a call. And at size two declared
  numbers' midpoint is computed in line, 7 B longer than its calls:
  one of the two in `%regex-uni-run-value` has no declaration.

## makeTypeTest (shared type-specifier tests)
`LispMacroExpander.makeTypeTest(value, spec)` builds a truthy test form; `makeTypecaseTest`
delegates to it, so `typecase`/`etypecase` heads accept the same specs as `check-type`. The value
form may be evaluated several times, so callers bind a temp.

- **A class object** (a `#.(find-class 'name)` clause key, made by the read-time evaluator's
  registry) designates its proper name's class. Any standard metaclass's instance is recognized by
  its layout tag, since that registry is not the expansion's. ci-spec `typecase`.

- **A list that is no specifier signals as an unknown name does** (`isMalformedTypeSpecifier`, the one
  judge, ahead of every arm): a dotted one, one of arguments its head does not take, and any
  `(function ...)`, which CLHS `typep` refuses by name (`(values ...)` heads no type here). A bound or a size
  that is a symbol compiled as a variable before. Computed, a function type signals in a program that holds
  one (`typep-functions`, an arm of `%typep-compound-runtime` no other program carries); of the others a
  compiled program reads what it can, where the interpreter signals: telling them apart costs every program
  with a computed `typep`, and CLHS leaves them undefined. **The parts of an `or` and an `and` decide in
  order**, so `(and string no-such-type)` is nil of a number where SBCL signals, and the element type of
  `(vector no-such-type)` upgrades to `t`. ci-spec `runtime-type-dispatch-and-symbol-designators`.
- **EMPTY types** (constant-nil, agreeing with runtime `typep`, all in `PackageRegistry.CL_TYPES`):
  `generic-function`/`standard-generic-function` (a defgeneric dispatcher is a plain function value
  with no marker), `structure-class` (a defstruct class metaobject IS a standard-class) -- routing
  trivia level2 onto its portable fallback; `logical-pathname`/`extended-char` (no such value).
  `CLASS`/`STRUCTURE`/`TYPE` are in CL_TYPES because trivia NAMES its patterns with them, and the
  defpattern site and a user's pattern site must resolve to the same bare spelling.
- **Atomic map** (`atomicTypePredicate`): `ratio` is `(and (rationalp v) (not (integerp v)))` (as
  `rationalp`, jonathan's `(ratio)` method took `3`); `array` does NOT check the rank (`vector` goes
  through `makeArrayTypeTest`); `standard-char` is spelled with `char-code` because a type test
  splices no prelude defun. **`fixnum`/`bignum` stay `integerp` on purpose:**
  `most-positive-fixnum` is 2^30-1 on wasm, so a real test would refuse `(check-type x fixnum)`
  over 2^30 there and take every library's `fixnum` arm off the values SBCL keeps on it.
- **A standard type's name resolves BARE in a package that uses `cl`** (`CL_TYPES`), so a qualified
  symbol of that member is the package's own type or no type's, which signals ([clos.md](clos.md), "Name
  resolution gotcha").
- **A collapse claims two names denote the SAME SET, so it answers `T` in both directions; an edge
  answers it one way.** `bfloat16` is an EDGE below `SINGLE-FLOAT` (`SUBTYPEP_PARENTS`), never an
  synonym (`TYPE_SYNONYMS`), because its set is EMPTY (the width lives in array storage,
  `.kb/bfloat16.md`): as one `(subtypep 'single-float 'bfloat16)` answered `T` against
  `(typep 1.0 'bfloat16)`'s `NIL`. `atom` is above every name but those of a cons, by rule and with no edge.
  Pins: `LispFloatArrayTest`, `JvmBFloat16ArrayTest`, ci-spec `bfloat16-type-lattice`.

## single-float is the floats a binary32 holds
**Every float is one binary64. `float`/`double-float`/`long-float` are that type; `single-float`/
`short-float` are the SUBSET a binary32 holds exactly (a NaN included), on all four backends.**
One test, `%single-float-p` (`Binary32.holds`; wasm adds `f64.ne` for a NaN, since a demotion may
invent one), so literal and computed `typep`, `typecase`, `check-type` and a method's specializer
all take it; a single-float method ranks ahead of a double-float one. `coerce` to it and an
`f`/`s` exponent marker answer the binary32 nearest the double. Unchanged: arithmetic (binary64),
printing (`0.1f0` prints `0.10000000149011612`), `float-digits` 53, `type-of` `FLOAT`, array storage.

- **Why.** Under the collapse every float met a library's single arm first: cl-conspack wrote each
  double as float32, cl-postgres sent float4. Quicklisp has a single arm ahead of the double one in
  cl-conspack, cl-store, cl-postgres, coalton (`CoaltonForms`: a `d` marker F64, else F32),
  petalisp, lisp-unit, mt19937, mcclim, float-features.
- **Why not a real binary32 value.** Every numeric operation on four backends would carry a second
  float (`LispDouble` alone 577 references in 101 files), and it would buy a library little: with
  `*read-default-float-format*` `double-float`, which every program and page assumes, `1.0` stays a
  double, and CLHS's initial `single-float` changes the printed text of every float program.
- **Deviation.** CLHS's float arrangements are one format or disjoint ones; a subset is neither.
  `(typep (* 0.1f0 3) 'single-float)` and `(typep 0.1 'single-float)` are nil where SBCL answers t.
  A rational converts through the double, so a 17+ digit token or a ratio near a binary32 midpoint
  rounds twice. **Trigger:** a consumer needing binary32 ARITHMETIC (rounded per operation), or a
  format a value's history decides.
- Pins: ci-spec `single-float-is-the-floats-a-binary32-holds` (all four), `postmodern-language-incidentals`,
  `bfloat16-type-lattice`; `LispEvaluatorTest#evalExponentFloatLiteral`, `LispFloatArrayTest`.

## The array type lattice: type-of BUILDS the compound specifier
**`type-of` answers an array's COMPOUND specifier and `makeTypeTest` takes the same one back -- one
contract, they must move together.** Shapes are SBCL 2.2.9's (`(SIMPLE-VECTOR 4)`, `(VECTOR T 4)`
for fill-pointer/adjustable/displaced, ...), except `STRING` for `"abc"` (SBCL:
`(SIMPLE-ARRAY CHARACTER (3))`).

- **`type-of` is the PRELUDE defun** (`LispPreludeLibrary`), one source for four backends. Its
  array arm is guarded by `%arrayp` to keep CHARACTER arrays out (a rank-1 character array is a
  string VALUE on the interpreter, a marked general array compiled; both DESIGNATE `STRING`). **The
  SIMPLICITY arm is tested FIRST** (a remembered element type and a fill pointer coexist), with
  `%simple-array-p`: the public predicates cannot see a displacement.
- **The element type is compared UPGRADED** (`upgradedArrayElementType`): the float widths,
  `(unsigned-byte 8|16|32)` and `bit` keep their name, the character family is `character`,
  everything else `t`. So `(typep a '(simple-array fixnum (4)))` is a `t`-array test: conformant,
  and the one shape array-operations' suite still fails on.
- Both VECTOR spellings, `vectorp` and a bare `vector`/`simple-vector` clause pin rank 1; only
  atomic `array`/`simple-array` stay rank-blind.
- **Trap:** `expandVectorp` takes the `arraysExist` flag and drops the whole array arm when the gate
  is off -- `vectorp` has an injected first-class wrapper every program carries until the shaker
  runs, and an ungated rank read there put `_arrayDims` in `(print 1)` and forced the entire array
  runtime back on ([adjustable-arrays.md](adjustable-arrays.md)).
- A rank-n (n>1) CHARACTER array is the plain general array on ALL backends and REMEMBERS its
  element type, so `type-of` answers `(SIMPLE-ARRAY CHARACTER dims)` everywhere.

## The COMPOUND half of the runtime typep dispatch
**A computed specifier takes the set a literal one does: on the compile paths the compound
families are interpreted out of the specifier VALUE by one Lisp source** --
`LispMacroExpander.RUNTIME_COMPOUND_TYPEP_SOURCE`, the `%typep-compound-runtime` defun -- separate from
`%typep-runtime` because of the JVM's 16-bit branch offsets. The interpreter quotes the value and the
specifier into the literal form instead ([clos.md](clos.md)).

- **`%typep-runtime`'s FIRST cond arm is the `consp` route into it**; then `nil` and `t`, an arm each
  distinct test of a built-in name (names of one test share it), the `%typep-tag-table%` scan, whose
  miss signals. A built-in type some instances are of (`stream`, `function`) is its arm's, a predicate
  call, and has no row.
- **A name missing from both signals when computed**: a type name added joins `RUNTIME_TYPEP_BUILTINS`,
  or is one the dispatch tests where the program quotes it (`isRareTypeName`).
- Size: it reaches the generic array accessors and `funcall`: `hello-clack` Worker
  (`--no-wasi --optimize=size`) +5.2% raw / +5.9% gzipped, ~half the ARRAY arm; no computed
  `typep` -> byte-identical. **Trigger: if a Worker row needs the bytes back, move the array arm
  into a defun of its own on a narrower gate.**

## A `deftype` ALIAS resolves at RUN TIME too
**A type designator held in a VALUE resolves a user `deftype` exactly as its literal spelling does,
on all four backends** (and a computed result type of `coerce`, `map`, `merge`). The compile paths put the alias
set in a quoted DATA table (`%deftype-alias-table%`) scanned once from `%typep-runtime`, AFTER the
metaobject normalization that turns a class object into a name.

- **A name the dispatch already decides -- a built-in spelling, a registered class, a struct -- is
  left OUT of the table**: the literal path resolves a `deftype` only after those three, so
  normalizing first would reorder the reading.
- **The table carries only the aliases the program SPELLS** (`narrowedDeftypeAliases`): unnarrowed
  it cost array-operations +10.7% (the alias NAMES), narrowed +1.9%.
- Not covered: a designator built at run time out of characters names no type on the compile paths
  (the interpreter resolves it). `subtypep` and `make-array` resolve one: what they read holds the
  `deftype`s whether the program spells them or not, so the tree-shaker keeps a library's for them
  ([library-defun-pruning.md](library-defun-pruning.md), "A library's `deftype`").
- **Every reader of an ELEMENT type resolves it, an alias or a parameterized `(name args...)`,
  literal or computed**: `make-array`, the sequence constructors, `typep`, `subtypep`. A computed
  `coerce` asks `typep` of the vector `make-array` built, so one reader behind the others is a
  `type-error` over a right answer. A literal goes through `resolveElementTypeAlias`; a computed one
  through `%deftype-alias` in `%typep-compound-runtime`, only where an entry names a specialized type
  (`RuntimeDeftypeTable.namesElementType`), and through `%make-array-et-alias` in `make-array` and
  `subtypep` ([array-literals.md](array-literals.md), a DIFFERENT narrowing). ci-spec standalone
  `every-sequence-constructor-reads-its-type-s-element-alias-and-length`.

## The expander of a `deftype`
**The body is a function of the environment the definition stands in (CLHS deftype), run where the
type is first asked for; the answer is kept until the definition runs again** (probed on SBCL 2.2.9: a
helper defined, or a closed-over variable assigned, between the definition and the first use is read).
The interpreter makes it the function a macro's definition is (`LispEvaluator.evalDeftype`,
`makeUserMacro`); a body that fails is asked again the next time. The lambda list is a macro's with `*`
for a missing default, in a nested pattern too (`LambdaLists.deftypeAsMacro`); the bare name of one
with a required parameter is no type. ci-spec `typep-resolves-user-deftype`.

## A `deftype` below the top level
**The compile paths resolve a type when they compile, wherever its `deftype` stands**; the form answers
its name where it stood, as every definer does (nil under `--no-gc`, where no value is a name).

- A literal one (an empty lambda list and a quoted specifier,
  `NestedClassDefinitions.literalTypeExpansion`, which `expandDeftype` reads too) is HOISTED ahead of
  its top-level form, as a nested `defstruct`.
- The macro-time evaluator defines every one the walk meets, a macro's among them, inside the scopes
  around it (`UserMacroExpander.defineType`, `inside`: [defmacro-backquote.md](defmacro-backquote.md),
  "An expander sees every scope"). The forms stay as they are; what the compilers cannot tell from them
  is appended at the end: `emitMacroGeneratedDeftypes` a bare name's type, `emitDeftypeInstances` each
  compound use. A literal put in the place of the form would drop the parameters where a spliced system
  is replayed.
- Unknown there: one whose body reads what the running program binds or assigns, and one whose type
  holds an object no literal spells (`(list 'member #'car)`; `UserMacroExpander.hasLiteral`).
- Residual: the type exists from the start, one a branch never runs is defined anyway, and the last
  definition of a name serves every use of it. One in a form handed to `eval` stays the compiled
  `eval`'s (`CompiledAheadForms.TOP_LEVEL_ONLY`), an undefined function.

## A PARAMETERIZED `deftype` as a compound specifier
**`(name args...)` is what the deftype's body returns over those arguments, on all four
backends, literal or computed** (trivial-types' `(proper-list integer)`).

- Compile paths have no evaluator, so `UserMacroExpander.emitDeftypeInstances` expands each
  compound use in the RESOLVED program and appends `(declaim (%deftype-instance 'spec
  'expansion))` -- a declamation because every pass reads one as inert data. Appended at the END,
  so bare symbols are spelled `cl-user::` (`contextFreeSpelling`). The instances join
  `%deftype-alias-table%`. A spec assembled at run time from NEW arguments resolves on the
  interpreter only. Pins: `LispEvaluatorTest#evalRuntimeTypepResolvesADeftypeAlias`, ci-spec
  `typep-parameterized-deftype-compound`.

## What `subtypep` answers
**One decision of three values (`macro/Subtyping`: no, unknown, yes, CL's two values spelled `nil t`,
`nil nil`, `t t`), the same on all four backends, literal or computed.** Written twice --
`LispMacroExpander.subtyping` over the AST (the interpreter's builtin AND the literal fold) and
`RUNTIME_SUBTYPEP_SOURCE` (`%subtypep-decide`) over a run-time specifier VALUE. Twins, not one source:
the static side stays Java because the emitted table of names is GENERATED from it. **Change them
together**: `LispMacroExpanderTest#theRuntimeSubtypepAnswersEveryPairAsTheFoldDoes` evaluates the emitted
twin over every pair of names and of a list of compounds. Pins: ci-spec
`subtypep-of-literal-and-computed-specifiers` (every row SBCL's) and
`subtypep-of-unknown-and-undecided-types`, `SubtypepFixture` in the three backend suites.

- **Over-claiming is a wrong answer, under-claiming is conforming.** The ANSI suite's `check-equivalence`
  fails a false "no": `(and (cons symbol *) (cons * symbol))` really is `(cons symbol symbol)`. So a "no"
  is given only where both sides are read exactly: names, ranges of reals, arrays, enumerations, the parts
  of `cons` and `complex`, and a sub whose head is not below the super's. `(not ...)`/`(satisfies ...)`, and
  an `(or ...)` super or `(and ...)` sub of which no part holds alone are "unknown". Of the `types-and-classes` chapter (627), 607 pass on the interpreter, 595 on the JVM
  and 594 on wasm since 2027-01-01 (493-497 before).
- **A deftype is its expansion, on either side, ahead of every rule** (`expandedType`), a compound headed
  by one too: its bare head may be no type. **One whose expansion never ends is an unknown type NAME**
  (`expandsForever`), on both sides: postmodern's `(deftype tsvector () 'tsvector)`; SBCL hangs there.
  The run-time table holds no row of such a one. `typep` over it still recurses (undefined in CL).
- **An unknown name is "unknown" against everything but itself, `t` and nil**, as in SBCL.
- **A range of reals is the kinds it holds and two bounds** (`macro/RealTypeRange`, `%subtypep-interval`).
  The bounds are exact values, `-0.0` is 0, and only the integer kinds close an open one. An empty range is
  below everything. `bignum` is a kind of its own, and a range beyond 2^30 is "unknown" under it:
  `most-positive-fixnum` is 2^30-1 on wasm, the type `fixnum` 63 bits everywhere.
- **An enumeration is below a type when each element is of it** (`typeOfValue`, `%subtypep-value`), a
  `(not ...)` super included, **and a type of finitely many objects is below an enumeration when each of
  them is**: an integer range is listed (`RealTypeRange.among`, `%subtypep-listed`), `null` and `boolean`
  read as `(eql nil)` and `(member nil t)`. Only symbols, characters and reals are judged: an element of any
  other kind is "unknown" under a type of another kind, where SBCL decides.
- **Array specifiers decide by their parts** (`macro/ArrayTypeShape`: upgraded element type, dimensions,
  simplicity). **Deviations**: a string IS `(array character (*))` here, one character type, where SBCL has
  base strings besides, and `make-array` upgrades `short-float` and `long-float` to `t`.
- A numeric name the branches of an `(or ...)` super cover is a subtype (`NUMBER_PARTITIONS`, CLHS 12.1.1;
  serapeum's `dispatch-case` exhaustiveness).
- **A bare lattice name is that type, and a package's own type of the member another**
  (`SubtypepName.canonical`): `coalton:bit` is no `cl:bit` ([clos.md](clos.md), "Name resolution
  gotcha"). ci-spec `subtypep-fixnum-is-a-63-bit-interval`,
  `a-type-named-as-a-standard-one-in-a-package-that-shadows-it`.
- **fixnum is SBCL's (signed-byte 63)** on all four: `RealTypeRange`, `IntegerTypeRange`,
  `%subtypep-interval`, and `most-positive-fixnum` `2^62-1` on the interpreter and the JVM (`ClConstants`;
  wasm keeps its i31 bound). **The width is ours to change, not typo's to absorb:** `typep` of `fixnum` is
  `integerp`, so the type is a convention, not a representation, and libraries were written against a tagged
  fixnum narrower than a word. typo's primitive list puts `(unsigned-byte 63)` after `fixnum` and
  asserts no later entry is a subtype of an earlier one, so it needs 33..63 bits (coalton at least
  32). `sxhash` masks by the constant. Pin: ci-spec `subtypep-fixnum-is-a-63-bit-interval`.
- The second value crosses the call boundary through the ordinary multiple-value tier
  (`%subtypep-valid`, the shape of `find-symbol`'s `%find-symbol-status`, [[multiple-values]]). A
  LITERAL specifier is passed through the lowering rather than bound to a temp, or the fold would
  not see it.

### What a program with a computed `subtypep` carries
Two tables of quoted data and the parts of `RUNTIME_SUBTYPEP_SOURCE` its specifiers can need; a program
without one carries nothing.

- **`%subtypep-names%` is the order of the names as rows of CHILDREN**, the transitive reduction of what
  the fold answers about the pairs; `%subtypep-deftypes%` what stands for another type, a synonym or a
  deftype. Against the ancestor sets it replaced (2027-01-01, `--optimize=size`): a program of two computed
  calls -842 B raw, -261 gzip, one over intervals -2523/-1019, `examples/db/bbs-api.lisp` -7089/-2563,
  `postmodern-crud` -7841/-3296, `postmodern-dao` -8356/-2726.
- **The parts are reader features** (`runtimeSubtypepDefuns`, `compoundTypeParts`): intervals, arrays, `cons`
  and `complex` parts, an enumeration's elements, compound deftypes, metaobjects, run-time classes, the second
  value. A specifier the
  program builds counts where `list`, `list*`, `cons` or a backquote names its head; one built otherwise is
  decided by its head alone, which tells less and nothing false (the test's lesser twin).
- **Trap:** without a compound deftype, nothing the twin reads out of a CONS may reach `%subtypep-decide`
  ahead of a `consp` test, or `WasmRefTypeFolder` no longer sees that no compound specifier exists and keeps
  `%subtypep-compound`.
- **Trap:** a lattice LEAF with no `SUBTYPEP_PARENTS` entry (`hash-table`, `function`, ...) has no
  edge, so `subtypepUniverse` adds every `RUNTIME_TYPEP_BUILTINS` name except `T`;
  without it a runtime `(subtypep 'hash-table 'hash-table)` answered nil compiled.
- The stream subtypes are edges to `STREAM`; they join the universe only for the names
  `runtimeStreamTypeNames` keeps (`.kb/gray-streams.md`).
- **The table resolves each name ONCE** (`SubtypepName`): it asks about every PAIR of the universe, and
  re-resolving both names per pair made mito's table (1,218 names) ~40 s per `JvmLispCompiler` retry
  attempt, 90% of a 253 s compile; 0.3-0.45 s with the lookups kept. `ClosRegistryTest` pins that they
  follow registration.

## The `simple-` names are lattice EDGES, not aliases
**`simple-vector`, `simple-array` and `simple-string` name strictly smaller types than
`vector`/`array`/`string`, so `subtypep` answers `T` one way and `NIL` the other, on all four
backends** (`LispMacroExpander.SUBTYPEP_PARENTS`). So `simple-vector` <= `sequence` while
`simple-array` is NOT a sequence, and `simple-string` is NOT a `simple-vector`.

- **`string` was a decision, not a fix**: "every string here is immutable" is true of a LITERAL only
  -- a fill-pointered character vector, an `:adjustable t` string and a displaced string VIEW are
  all `stringp` and none is simple. So `(subtypep 'string 'simple-string)` is `NIL`.
- **`base-string`/`simple-base-string` stay collapsed** onto `string`/`simple-string`: ONE character
  type here. **Trigger: if a narrow character type lands, these two must become edges in the same
  pass.** It is the only place the pinning program deviates from SBCL.

## `typep` checks SIMPLICITY, through `%simple-array-p`
**`(typep x 'simple-vector)` and its two siblings answer `NIL` for a value that is not simple -- a
fill pointer, `:adjustable t` or a displacement -- on all four backends, and the one predicate that
decides it is `%simple-array-p`** -- or `%array-type-p` with `KIND_SIMPLE` in its pattern, where the
specifier states an element type or a rank as well ([packed-integer-vectors.md](packed-integer-vectors.md),
"An array type test is one call") --, which is TOTAL (`nil` for every non-array value), so a call site
needs no guard.

Why not the public probes: `%array-disp-target` throws on a plain string and a packed vector, and
displacement is the one condition the public surface cannot be asked about; a value can be BOTH
`stringp` and `%arrayp` or neither, so no ordering of guards covers every backend.
`simple-string-p` takes it (CL requires it to agree with `(typep x 'simple-string)`), and so does
`coerce`'s "already of the result type" guard: `(coerce x 'simple-string)` on a NON-simple string
copies it.

**JVM trap:** `make-array :element-type 'character` with no `:fill-pointer` (`make-string`
included) must leave the header fill-pointer slot nil, not the capacity: mutability is the
character-vector MARKER's, not the fill pointer's.

## A sized string specifier measures the DIMENSION (`%string-dimension`)
**`(typep x '(string n))` and its siblings compare `n` against the array DIMENSION of the string,
never against `length`, on all four backends** (`length` of a fill-pointered character vector is
the FILL POINTER). The internal accessor is also SMALLER than `length` on both compile backends,
and the public-surface alternative would drag `ctx.usesArrays` and the whole array runtime into a
program with a string test and no arrays. `%string-dimension` is NOT total and need not be: every
call site is inside a string arm `stringp` already gated.

- **Unresolved divergence:** `vector-push-extend`'s DEFAULT extension. Growing a capacity-2 vector
  to five elements leaves dimension 8 in SBCL, 8 on the interpreter for a character vector but 5
  for a general one, and 5 on the JVM for both. `.todo/614`.

## Top-level flattening (flattenTopLevel)
`LispMacroExpander.flattenTopLevel` splices top-level `progn` and `eval-when`. Called at
`UserMacroExpander.expand` entry (so an `eval-when`-wrapped `defmacro` registers at compile time)
and in the compilers before `expandTopLevelDefstructs` (direct compiler invocations). A malformed
`eval-when` is left unspliced so the expander's validation error surfaces.

**Known gap:** `LoadInliner` runs BEFORE `UserMacroExpander`, so a top-level
`(load ...)`/`(require ...)`/`(asdf:load-system ...)` wrapped in `eval-when` is NOT inlined on the
compile path. Unwrapped directives are unaffected.

## An eval-when's position (CLHS 3.2.3.1)
All four against SBCL 2.2.9 (ci-spec `eval-when-at-no-top-level-asks-for-execute`,
`eval-when-at-top-level-stays-there`).

- **At no top level** only `:execute` or `eval` runs the body, the form answering nil otherwise
  (`expandEvalWhen`). `SpecialVarCollector.collectBoundForm` walks the body regardless: it does not
  know the position, and a needless binding costs nothing.
- **At top level** any situation runs it, an empty list none: a program stands for both its compile
  and its load, so all four print a `(eval-when (:compile-toplevel) (print 1))` a source spelled.
  What a macro expanded to is read as `compile-file` reads it
  ([defmacro-backquote.md](defmacro-backquote.md)).
- **What keeps its body at top level:** `progn`, `locally`, `eval-when`, `macrolet`,
  `symbol-macrolet`, a macro's expansion, and what `flattenTopLevel` opens:
  `uiop:with-upgradability`, `with-deprecation`, a `handler-bind` binding nothing (as SBCL; its
  `with-compilation-unit`, `handler-case`, `prog1`, `when`, `cond`, `let`, `flet`, `block`, `the`
  do not, measured). `uiop:nest` does not here.
- **Compile paths:** no program leaves `UserMacroExpander` with a top-level `eval-when` or any
  `symbol-macrolet`: `--dump-ir` relies on it. The playground and a direct compiler call never
  enter the pass, so the backends run `withoutSymbolMacrolets` and `flattenTopLevel` themselves.
- **Interpreter:** top-level entries end in `evalAtTopLevel`, which marks the form (per thread, by
  identity); only the macro call, `macrolet` and `symbol-macrolet` ask the mark, so `evalCons`'s
  hot `progn` asks nothing.
- **Libraries sized**: every `eval-when` naming no `:execute` below a syntactic top level in
  `src/`, `examples/` and the quicklisp cache is a macro's body or template used at top level, or a
  test; 383 non-test systems loaded with `expandEvalWhen` dropping nothing.
- Lite: a macro call in a body that does not run still expands on a compile path. A compiled
  run-time `load` goes through `_eval`, so only `:execute` runs there (the interpreter's `load`
  runs a form for every situation).

## Wiring points
`FreeVarAnalyzer` needs explicit cases (BOTH methods) that expand first: the default walk would
misread the type symbol in `(the integer x)` as a free variable reference and collect declaration
specifiers.

## Tests
- `LispEvaluatorTest`: `evalDeclareIsANoOp`, `evalDeclaimAndProclaimAreNoOps`,
  `evalTheReturnsTheValue`, `evalEvalWhen{ActsAsProgn,WrappedDefmacro}`, `evalCheckType`,
  `evalCheckTypeSatisfiesAndMember`, `evalAssert`, `evalTypecaseCompoundSpecifiers`,
  `evalComputedCompound{Type,Subtypep}Specifiers`,
  `evalTypeOfAndTypepAnswerTheCompoundArraySpecifier`, `evalVectorpChecksTheRank`,
  `evalRuntimeTypepResolvesADeftypeAlias`, `evalSimpleTypeName{SubtypepLattice,TypepChecksSimplicity}`.
- `JvmLispCompilerTest` and `WasmLispCompilerIntegrationTest` carry a twin of each, plus
  `compileAndRunDeclarations`/`The`/`EvalWhen`/`CheckType`/`Assert`,
  `compileAndRunEvalWhenWrappedDefmacroThroughUserMacroExpander`,
  `declaredArrayTypesEmitSingleArmAccessorsWithoutChangingResults`; `ChipzE2eTest`.
- `testsupport/DeclaredFloatProgram`: the true float declarations, on the JVM (both levels, with
  its false ones) and wasm-GC (P1 at default and size, the component).
- ci-spec: `declarations-eval-when-check-type-assert`, `check-type-tests-what-typep-tests`,
  `standard-type-names-answer-literal-and-computed`, `declared-array-types-single-arm-access`,
  `declared-float-scalars-answer-what-undeclared-code-answers`,
  `declared-integer-ranges-answer-what-undeclared-code-answers`, `computed-compound-type-specifier`,
  `array-type-of-and-compound-array-specifier`, `vectorp-and-the-vector-specifier-check-the-rank`,
  `runtime-typep-deftype-alias`, `computed-compound-subtypep-specifier`,
  `simple-type-name-subtypep-lattice`, `simple-type-name-typep-simplicity`,
  `postmodern-language-incidentals`.
