# Core representation

Encoding and pipeline invariants shared by the interpreter and both compilers.

## Encoding

- JVM class version 61: emitters write frame-free v50-style code; `am.ik.jvm.StackMapFrames`
  (post-pass at the end of `JvmLispCompiler.compile()`, after the optional shake) adds the
  frames and stamps the version. [stack-map-frames.md](stack-map-frames.md).
- WASM function types stay OUTSIDE the rec group (wasmtime's WASI host needs plain `(func ...)`
  for imports); the first one holds the cons, string, cell, closure and float structs and the
  buckets array (`TYPE_HASH_BUCKETS`, its last member: the cell's storage field names it).
- symbolp/stringp: quoted symbols and string literals share one representation, split by a
  leading `"`; so no symbol is the empty string ([symbol-runtime-api.md](symbol-runtime-api.md),
  "The empty name").
- consp on the JVM: cons cells and function references are both `Object[]`, split by
  `arr[0] instanceof Integer`. A two-field class measured ~4% slower on a `cdr` walk.
  Instances (`String[]` head), ratios (`BigInteger[]`) and async values (`Object[3]` + marker)
  are `Object[]`s too; every cons READER tests the same shape as `consp`
  (`JvmOperandTypeRuntime.ConsShape`, [error-handling.md](error-handling.md), "What is a cons
  on the JVM").
- General arrays on the JVM start PACKED: plain `(make-array n)` (no fill pointer /
  adjustability / displacement, initial element nil or integer) is an `ArrayList` holding a
  length-6 header whose last slot is a flat `long[]`, `Long.MIN_VALUE` nil's word in one made
  of nil and the integer itself in one made of integers; the
  first non-packable store widens in place (`_rmGet`/`_rmSet`, `_arrayWiden`;
  [adjustable-arrays.md](adjustable-arrays.md)). Where another thread can run the program's
  Lisp the list holds the elements boxed as well, every store keeps both, and widening is the
  one store of the header.
- `%` prefix: internal helpers outside the public API (`%remf-tail`).
- `JvmLispCompiler.mangleMethodName()`: `/ < > : . [ ;` ->
  `$div`/`$lt`/`$gt`/`$le`/`$ge`/`$colon`/`$dot`/`$lbrack`/`$semi`, `%` -> `$pct`
  (`[` and `;` since 2026-09-19: a name spelling one failed to load, `ClassFormatError`
  "Illegal method name"). Trap: `%` is legal in a JVM
  method name but OpenJDK's JVMCI treats it as a *format string*, so a hot `%`-prefixed defun
  aborts JIT compilation and warns into stdout.
- Template-class embedding is a last resort: prefer (1) macro expansion, (2) a
  `Jvm/Wasm<Name>RuntimeBuilder`, then (3) an embedded Java template class
  ([template-class-embedding.md](template-class-embedding.md)).

## String quotes are STORAGE; escaping belongs to the printer

Frame quotes are part of the stored value on both compile backends, so `*print-escape*`
escaping happens at PRINT time on the content between them.

- `LispString.literal()` (raw `"`+content+`"`) is what every compile-path STORAGE site emits:
  `Jvm/WasmExprCompiler`'s `LispString` case, `Jvm/WasmQuoteCompiler`, the keyword-name path of
  `Jvm/WasmSymbolApiCompiler`. **Trap: `print()` at a storage site bakes the escapes into the
  value**, so `length`/`char` see them.
- `LispString.print()` adds `\` before each embedded `"` and `\` (`LispString.escape`). Per
  CLHS 22.1.3.4 only terminator and single-escape escape; a newline prints LITERALLY (the
  reader also accepts `\n`/`\t`, so the writer deliberately covers less).
- Sites: interpreter `LispString.print()`; JVM `_strEsc`
  (`JvmRuntimeBuilder.buildStrEscBody`) from `_lispToString` and `emitArrayBranch`
  (`_lispToString` is also the hash-table key function, hence `_strEsc`'s no-op fast path);
  WASM GC/component `_write_str_gc(str, from, to, esc)` with `esc = 1`
  (`WasmStringRuntimeBuilder`), passed the CONTENT range so frame quotes are not escaped
  ([wasm-gc-strings.md](wasm-gc-strings.md)); `--no-gc`
  `NoGcWasmCompiler.emitWriteStringEscaped`, run-based, no allocation
  ([no-gc-scalar-wasm.md](no-gc-scalar-wasm.md)).
- `princ` / `~A` / `princ-to-string` / `write-line` are the no-escape half BY DEFINITION.
  Un-escaping mirror: `WasmReadRuntimeBuilder`'s string scanner, `LispReader`.
- Pins: `prin1EscapesQuotesAndBackslashesInStrings`, `prin1OutputReadsBackAsTheSameString` in
  `LispEvaluatorTest`; ci-spec `prin1-escapes-quotes-and-backslashes`,
  `prin1-escapes-quotes-and-backslashes-in-strings`, `prin1-output-reads-back-as-the-same-string`.

## Three-pass compilation

Pass 1 collects defuns; 2a defun bodies, 2b top-level, 2c iteratively lambda bodies
(top-level must compile before lambda iteration).

**`compiler/FreeVarAnalyzer` must walk EVERY subform.** Backends use `findFreeVars` /
`collectCapturedVars`; the interpreter captures its whole `Environment`. Trap: a skipped
subform is no compile error but a THREE-WAY divergence -- interpreter right, JVM reads a fresh
copy (silently wrong), WASM refuses with `Cannot find variable for closure: <NAME>`. Rule for a
new head: consume the form's FULL argument list (`setq` takes place/value PAIRS). Pins:
`JvmLispCompilerTest#compileAndRunMultiPairSetqBuildsAClosureInALaterPair` and its
`WasmLispCompilerIntegrationTest` twin (move together). The backends ask once per lambda, so the
exclusion sets (the program's functions, globals and specials minus the lexicals the lambda sees)
are views, not copies: a copy per lambda took the wasm backend half an hour over coalton's whole
library (2026-11-06, 1.2 million globals then).

**One owner decides "this name needs a cell"; every BINDER asks it.** The EMITTER
(`JvmLambdaCompiler.compile` / `WasmLambdaCompiler.compileValue`) takes captures from
`findFreeVars`; the BINDER picks value vs `Object[1]` / `$cell` and must ask
`FreeVarAnalyzer.findCapturedVars`. Trap: a binder that skips it hands the closure a FRESH cell
holding a COPY -- no crash; the two sides mutate different cells and the program answers the
initial value forever. Binders: `Jvm`/`WasmLetCompiler`; the defun/lambda prologues in
`Jvm`/`WasmLispCompiler`; `Jvm`/`WasmLambdaCompiler.compileCall` (an inline
`((lambda (p) ...) a)` binds `p` in the CALLER's frame). A non-top-level `defun` lowers to
`(setq name (lambda ...))` (`LispMacroExpander.expandCallThroughVariable`). No JVM fallback: an
unboxed free variable is an `IllegalStateException` naming the name. Pins:
`JvmLispCompilerTest#nestedDefunsShareTheEnclosingLetsBindingRatherThanEachTakingACopy`,
`#anInlineLambdaCallBoxesAParameterItsBodyClosesOver` + Wasm twins, ci-spec
`closure-binders-share-one-cell`.

Heads it expands before walking because their atoms are no variables: `prog`/`prog*` (tags) and
`do-symbols`/`do-external-symbols`/`do-all-symbols` (the iteration variable); ci-spec
`integer-tagbody-tag`, `runtime-package-api`.

**Every non-top-level `defun` is a global VARIABLE** and must reach `GlobalVarCollector`
(`collect` walks a definer's initform for one, `(defparameter *f* (defun f ...))`, ci-spec
`a-defun-nested-in-a-defun-body-or-an-initform-is-reachable-by-name`; it sees only top-level
non-defun forms, so a `defun` nested in a `defun` BODY needs
`collectNestedInDefunBodies(program)`, unioned in by both compilers right after `collect`).
`defun` is in `CompileTimeBoundp`'s `DEFERRING` set, so the name is POISONED (no
`(boundp 'name)` fold).

**The global is the function's bound-ness** (all four backends). The variable is nil until the
definition runs (`ReadBeforeStore` leaves nested names out, so no UNBOUND marker). Each backend's
`FunctionFormCompiler.nestedDefun(name, ctx)` names such a function and `emitNestedDefunValue`
reads its GLOBAL (never a lexical of the same spelling) and signals the `undefined-function`
naming it while nil. A direct call is `LispMacroExpander.expandCallThroughFunctionValue`,
`(funcall #'name args...)`, so `#'name`, a quoted designator, `symbol-function`, `fdefinition`
and a setf place (`#'%setf-NAME`, reported `(SETF NAME)`) all reach that read, ahead of the
arguments. A literal `fboundp` reads the global (non-nil -> t), behind the tombstone guard when
the program calls `fmakunbound`. Checked 2026-10-07 (SBCL 2.2.9 / interpreter answered; JVM,
P1, component before): `fboundp` NIL even after the definition ran, a call or place before it
`undefined-function` naming NIL, `#'` / `symbol-function` / `fdefinition` answered NIL, and a
lexical of the same spelling shadowed the function at a call and at `#'` (`Not a function: 5`).
The nested call no longer marks wasm's `runtimeDesignatorDispatch` (its designator is
`#'name`, static). Pinned by `NestedDefunNameFixture`
(`aNestedDefunIsFboundOnceItRunsAndNamedWhenTakenBefore` in the three backend suites).

**A nested defun a RUN-TIME name can reach lives in the function namespace, not the global**
(all four backends, `.todo/e23`). The run-time lookups (a computed `funcall`/`apply`/`fboundp`/
`symbol-function`/`fdefinition`, `_eval`) read `_fenv` / `GLOBAL_FENV` and the registry, never
the global, and `fmakunbound`'s tombstone sits in the namespace where a call through the global
never looks. `compiler/NestedDefunNamespace.heldNames` (both compilers, right before
`NestedDefunRedefinition`) picks the names: every nested defun when the program evaluates data
(`RuntimeNameProducers.anyNameResolvable`), else those a `DesignatorSpellings` spelling of which
the program holds as a value -- a quoted symbol (not the first argument of `fboundp` /
`symbol-function` / `fdefinition` / `funcall` / `apply`, which compile statically; a
`symbol-function` place counts), a package walk's spelling, and beside a symbol builder a
string / keyword / `#:` spelling; a `(setf p)` writer through `p`. Method bodies a `defmethod`
under a `let` defines are excluded: the dispatcher reads their global and tests it for the
method's having been added (the corpus's `clos-defmethod-lambda-list-congruence` failed with
`No applicable method` when they moved). A JVM host and its fragments hold none: the global is
the field a later fragment links (`.kb/jvm-run-time-lowering.md`, "A defn in a body"). The held
names join `Ctx.fenvForwarders`, so `#'name`,
a direct call (`(funcall #'name ...)`), a literal `fboundp` / `symbol-function` / `fdefinition`
and `_eval` read the namespace as for a setf-only symbol-function name
(`.kb/symbol-runtime-api.md`); the definition compiles to `(%set-symbol-function 'name (lambda
...))` (`NestedDefunNamespace.install`, the same lambda, so the uncaught report still names it),
which also replaces a tombstone; the program gets the function namespace
(`writesFunctionNamespace`). Its global stays allocated and unused. `NestedDefunRedefinition`'s
stand-in for a held name is the same installation, a setf-only forwarder of the name is dropped
(installed, it would call itself), and the `defvar` refusal no longer applies. Every other
program compiles as before. Checked 2026-10-07 (SBCL 2.2.9 / interpreter answered; JVM, P1,
component before): `(funcall (intern "F"))` / `symbol-function` signalled `undefined-function`,
a computed `fboundp` answered NIL, after `fmakunbound` a call still ran and `fboundp` stayed NIL
after the next definition, `eval '(f)` was undefined (a trap on wasm), a top-level defun a nested
one redefines was undefined to a computed name, and `(setf (symbol-function 'f) ...)` of a nested
name was invisible to a direct call (which was undefined until the setf). The ci-spec corpus as
one program (it holds `eval`, so every nested defun moves) printed the same 5,890 lines on all
four. Pinned by `NestedDefunNamespaceFixture`
(`aNestedDefunIsReachedByARunTimeNameAndRetiredByFmakunbound` in the three backend suites) and
`NestedDefunNamespaceTest`.

**A name the program assigns with no lexical binding in scope is a global** (all four
backends, 2026-10-04, `.todo/d02`, `.todo/d05`). CL leaves assigning an undeclared variable
undefined; SBCL warns and assigns the global, the interpreter always did, so the compile paths
follow rather than refuse (a refusal would have to change the interpreter too, for no gain).
`GlobalVarCollector.collectFreeAssigned(program)`, the ONE scope-aware owner: per top-level form,
the bare-symbol places of `setq`/`setf`/`psetq`/`psetf`/`multiple-value-setq` in it (a `defun`'s
body), kept when `FreeVarAnalyzer.findFreeVars` finds them free in `(lambda lambda-list . body)`,
or `(lambda () form)` for any other form (nested `defun`s read as lambdas). `collect` stays
scope-blind for `setq`/`setf` (byte identity), so at top level the walk adds only the three other
heads and a `setq` in a definer's initform, which `collect` does not enter. Scope-aware because
nearly every body `setq`, and nearly every top-level `psetq`/`multiple-value-setq` (a `do` loop's,
a `let`'s), assigns a lexical: reading the three heads in `collect` grew the ci-spec program 34 B
on P1. Unioned in LAST, after the specials and `*error-output*`: the walk also finds specials a
local `(declare (special ...))` proclaims (cl-ppcre's), and an earlier union moved their indices.
Before: the store compiled into a local of the enclosing function (the plain-local arm of
`Jvm`/`WasmSetqCompiler`), any other read was refused (`Cannot compile symbol reference`), a
runtime `boundp` answered NIL; a top-level `psetq`/`psetf`/`multiple-value-setq` was refused on
the JVM and both WASM, and a `setq` in a `defvar` initform on both WASM (the JVM had a top-level
free-assignment pass of its own for `setq`/`setf`, now this one). Checked 2026-10-04: examples,
size-report, bench-report and the ci-spec program compile byte-identically on P1,
`--optimize=size`, the component backend and the JVM, build-info strings aside. A literal
`boundp` of such a name reads its variable in a program without the
eval mirror (`.kb/compile-time-boundp.md`, "A probe the fold leaves open"). Pins:
Such a global, like a top-level `setq` one, is unbound until its first store: a read that can
run before it signals (`.kb/dynamic-special-variables.md`, "A read of a global before its first
store"). `GlobalVarCollectorTest`, `FunctionAssignedGlobalFixture` on
`aGlobalAssignedOnlyInsideAFunctionIsAGlobal` and `ProbedUnboundGlobalFixture`'s top-level part
(`LispEvaluatorTest`, `JvmLispCompilerTest`, `WasmLispCompilerIntegrationTest` P1 + component),
ci-spec `a-global-assigned-only-inside-a-function`.

**A nested `defun` REDEFINING a top-level one** goes through
`compiler/NestedDefunRedefinition`, run by both compilers right after `ShadowedBuiltins.process`
(after every pass that can mint a top-level defun, before Pass 1): the top-level definition
becomes `%top-defun$<name>` plus `(setq <name> (function %top-defun$<name>))`, so the name is a
global variable only and the LAST executed assignment wins. Three REFUSALS: the name is also a
top-level `defvar`/`defparameter`/`defconstant` (not for a name the namespace holds, above); it is exported (`rontolisp:jvm-export` /
`rontolisp:wasm-export`); `--dynamic`, whose call sites ask the variable first for exactly
`Ctx.nestedDefunNames` (`GlobalVarCollector.collectAllNestedDefunNames`, copied by
`WasmAsyncEmit.freshCtx`) BEFORE the dynamic branch. Pins: the
`JvmLispCompilerTest#a*DefunNestedInADefunBody*` / `#aTopLevelDefunRedefinedByANestedOne*`
family, Wasm twins, second half of ci-spec `closure-binders-share-one-cell`.

## A redefined defun binds every call to its LAST definition

Call sites resolve through the per-NAME map built in Pass 1, where a later `put` wins -- unlike
the interpreter's sequential redefinition. Only a NON-top-level redefinition, and a name the
program also writes by a literal name (`compiler/RedefinedDefuns`,
`.kb/symbol-runtime-api.md`), is late-bound; a name a write by a run-time name can reach reads a
cell first ("A write through a computed name" there), and its compiled definition is the last one.

- JVM: a class may not hold two methods of one name+descriptor (`ClassFormatError: Duplicate
  method name` at LOAD time), so `JvmLispCompiler` drops non-last duplicates from the defuns
  list before funcId assignment. Pin:
  `JvmLispCompilerTest#compileAndRunARedefinedDefunKeepsTheLastDefinition`.
- WASM emits ALL bodies, so a function index must be reserved from `Ctx.numDefuns` (= defuns
  list size), never from `functions.size()` (the deduplicating name map), or `_start`'s
  top-level-chunk calls land on arbitrary lambdas. Sites: `WasmToplevelEmit.openChunk`,
  `WasmLambdaCompiler`, `WasmAsyncEmit` x2, copied by `freshCtx`. Pin:
  `WasmLispCompilerIntegrationTest#redefinedDefunKeepsTheTopLevelChunkIndicesRight`. The registry
  rows only the last body's id, as the calls bind (a name built at run time answered the FIRST
  definition until 2026-11-05).

## Built-in function wrappers

`BuiltinFunctionWrappers` synthesizes `(setq name (lambda ...))` defuns so `#'+`/`#'car` work as
first-class values -- internal encoding, not a real user definition (Lisp-2).

- The catalog answers on ALL FOUR backends: `lambdaFor(name)` hands the bare `(lambda ...)` to
  `LispEvaluator.resolveFunction` on the first `#'name` / `(symbol-function 'name)` of a
  built-in `Environment` never binds. It runs BEFORE the special-operator guard (e.g. `typep`)
  and cannot recurse.
- Every CL FUNCTION with an operator-position case needs a wrapper; without one the name is
  "undefined" on every backend. `BuiltinFunctionWrapperCatalogTest` walks
  `PackageRegistry.clFunctionNames()` and fails on any name with no function value, the
  standard generics with no built-in definition included (their value is the synthesized
  generic, `.kb/clos.md` "The instance-initialization protocol"). Cross-backend pins:
  `LoweredBuiltinValues` (one program, identical expectation in the three compiler tests),
  ci-spec `lowered-builtin-function-values`.
- A wrapper reaching a GATED runtime must be reference-gated too (gates scan the SOURCE program
  and wrappers are injected after them, so an ungated wrapper yields an `is undefined; compiled
  as a call-time error` warning on EVERY compiled program). In `REFERENCE_GATED_FUNCTIONS`:
  `#'typep` (`%typep-runtime`) and `#'map-into` (string arm `%schar-set-runtime`); the gates
  `LispMacroExpander.needsRuntimeTypep` and `reachesScharSet` see the `(function name)`
  spelling. `#'map` / `#'map-into` force the JVM array gate
  (`JvmLispCompiler.programUsesAnyArrayOp`).
- **Every such gate reads ONE spelling, `(function name)`, because both backends rewrite a
  quoted designator of a wrapped built-in into it first**
  (`FunctionDesignators.normalizeBuiltinDesignators`, right after package resolution in
  `Jvm`/`WasmLispCompiler.compile`). The code generators always treated `'name` in a designator
  position as `#'name` (`FunctionDesignators.normalize`), but only at emission -- after the
  gates -- so `(apply 'concatenate 'string parts)` (postmodern's `escape-sql-expression`) or
  `(apply 'format nil ...)` failed with `Cannot compile: CONCATENATE` whenever nothing else in
  the program spelled `#'concatenate` (2026-09-24, `.todo/954`). Scope: the designator argument
  of the standard operators that call one (`funcall`/`apply`/`multiple-value-call`, the map and
  `every` families, `reduce`, `sort`/`stable-sort`, `maphash`, the `-if`/`-if-not` sequence and
  tree functions), names in `BuiltinFunctionWrappers.names()` or `REFERENCE_GATED_FUNCTIONS`
  only (a standard function cannot be bound locally, CLHS 11.1.2.1.2), not under a local
  `flet`/`labels`/`macrolet` of the name, not in quoted data, not in a `case`-family clause's
  keys. `:key`/`:test` keyword values are NOT rewritten (a plist datum spells the same shape).
  Pins `JvmLispCompilerTest#compileQuotedDesignatorsOfReferenceGatedBuiltins` and
  `WasmLispCompilerIntegrationTest#quotedDesignatorsOfReferenceGatedBuiltins`.
- **A wrapper's arity is the OPERATOR's arity**, not the convenient shape: anything the operator
  decides STATICALLY (argument count, result type, file mode) is fixed while the caller's
  arguments are runtime values. Trap: a narrower wrapper does not signal -- surplus arguments go
  nowhere, wrong on the compile backends, right on the interpreter. Three answers, ascending
  cost: a fold over optionals (`identityFold`/`variadicNonEmpty`, whose two-argument call
  passes both as parameters, [lambda-lists.md](lambda-lists.md)); a `&rest` dispatch onto the
  literal shapes (`openWrapper`, `concatenateWrapper` --
  [concatenate-result-families.md](concatenate-result-families.md)); the wrapper implementing
  the general case (`mapFamilyWrapper`, all six of the map family --
  [map-family.md](map-family.md)). Check the operator's CL lambda list before adding a wrapper.

## A function value prints its registered NAME, one text on all four backends

A FUNCTION value prints `#<function NAME>` when it has a registered name and `#<lambda>` when it
does not. NAME is the RESOLVED registered name: bare for a CL/CL-USER defun (`CAR`), `PKG:` when
the name is exported and reached as such (`LINALG:DOT`), `PKG::` for an internal (`LINALG::%LA-IM2COL`);
a `(defun (setf f) ...)` writer as `%setf-F`, a generic function under its generic's name. Anonymous
closures -- `lambda`, `flet`, `labels`, `coerce`'s, and the interpreter's sentinel funcId -1 -- print
`#<lambda>`. NO identity hash, address or backend-local number may join the text
([emitted-output-determinism.md](emitted-output-determinism.md)); SBCL's `#<FUNCTION FOO>` is the
reference for the SHAPE only.

- **The two compiled tables ride DIFFERENT gates, and the difference is the measurement.** The
  registry answers NAME to funcId for a computed call, so it needs every name a run-time
  designator can carry (`registryFuncIds`; the dispatchers take those plus `valueFuncIds`, together
  `dispatchableFuncIds`). The print table answers funcId to NAME for a value, so it needs only the
  funcIds that MATERIALIZE as a callable value (`valueFuncIds`) -- PLUS, when the program
  boxes a run-time resolution (`LispMacroExpander.usesRuntimeFunctionBox`, `.todo/750`
  fixed 2026-09-09), every dispatchable defun, since no compile-time gate can predict
  WHICH funcId the box carries. Riding the registry's gate unconditionally is wrong
  in both directions at once, and it cost a 36-byte grow on every module in the corpus:
  the conditional keeps a hello-shaped program byte-identical
  while a boxing program pays exactly the dispatchable rows. A computed
  designator that never becomes a VALUE (a bare `(funcall sym ...)` symbol arriving
  at the dispatcher) still needs no print row -- while
  the name-spelled registry rows (`registryFuncIds`) are armed by the wrapper
  catalog's OWN internal `(funcall #'eql ...)` / `(funcall #'identity ...)` expansions, which pin
  EQL and IDENTITY into a `(terpri)` program. `valueFuncIds` holds those two exactly when the
  expansion survives DCE, which is when a value of theirs really can be printed.
- **Interpreter**: `LispLambda` carries a `name` field that `LispEvaluator.evalDefun` fills with the
  resolved registered name; `print()` answers the tag. Built-ins (`LispFunction`) already named
  themselves.
- **JVM**: a static `_funName(I)Ljava/lang/String;` built by `JvmRuntimeBuilder.buildFunNameMethods`
  over a `SortedMap` of the dispatchable defuns (segmented like `_invoke_<arity>`, so `_funName`
  may be a router over `_funName$k`); `_lispToString`/`_lispToDisplayString` emit
  `emitFuncValPrint` (slot-2 local, so both declare maxLocals 3). The method is OMITTED when the map is empty: a program with no
  nameable function value is byte-identical to a build that never knew the feature.
- **JVM** keeps its table on `dispatchableFuncIds` -- every funcId a function object of the run can
  carry: a value, or a registry row (whose name the pool already holds, so its print row is a
  search branch over a string the class carries anyway). A run-time name resolution boxes the resolved funcId as a function value
  (`JvmFunctionFormCompiler.compileSymbolFunction`: `_fenv`, then `_lookup`), so the
  boxed value always finds its row there; `functionp`/`type-of` and the print tag
  follow automatically -- `type-of` answered `FUNCTION` for a boxed value before this
  change ever ran, the same divergence its literal `#'name` twin already carries
  against the interpreter's `T` (pre-existing, not this item's contract, which pins
  `functionp`/printed-text/`funcall`).
- **WASM**: `_fun_name(funcId)` reuses `TYPE_PRINT_I32` and WRITES the whole tag itself via
  `emitWriteString` (so prin1/princ cannot drift and no scratch local is needed), from a
  12-byte-row blob `[number][nameOff][nameLen]`: a row stands at its number where the values are
  numbered last (`.kb/optimize-dead-code-elimination.md`, "The numbers of the function values"), and is
  searched for by funcId at the off level. Placed with
  `appendReaderOwnedBlobUnaligned` -- UNALIGNED on purpose (the reader loads rows with
  plain `i32.load`s, and an alignment pad here would charge a quoted u16/u8 vector's next element
  for the pad it shifts, breaking the per-element cost pin in
  `WasmLispCompilerTest#anElementOfALiteralTableOrAVectorCallCostsItsOwnBytes`). The names are
  interned with plain `addString`, and each joins the droppable ranges DECIDED BY THE BLOB'S READER
  (`.kb/optimize-dead-code-elimination.md`): `_fun_name` is their only reader and reaches them through words inside the blob, a citation
  the constant scan cannot follow, so name, blob and `_fun_name` live and fall together. The tag
  pieces are `StringTable.lambdaStr`/`funcPrefix` (`addBodyString`, shakeable) and the shared `>` of
  `hashTableEnd`. The blob and the function are SKIPPED entirely when the table is empty
  (byte-neutral), and the miss branch falls straight to `#<lambda>`. The rows cover
  `valueFuncIds`, or `dispatchableFuncIds` when the program boxes a run-time
  resolution (`usesRuntimeFunctionBox`, above) -- the one case a funcId the gate did
  not see materialized still reaches the printer; of them a numbered module keeps the values a kept
  function makes.
  Trap, once bitten: the search's `id < key` branch moves HI down and `id > key` moves LO up --
  inverted, CAR hit its row by coincidence at the first mid and everything else silently printed
  `#<lambda>`.
- **Consequence for the acceleration guards**: an exported shim defun and the native kernel
  installed over it print the SAME text, so the `--simd`/`--blas`/`--gpu` dead-flag guards
  discriminate by Java TYPE -- installed kernel `LispFunction`, library defun `LispLambda` --
  while pinning the tag alongside (`.kb/linalg-simd.md`, `.kb/linalg-blas.md`, `.kb/gpu.md`).
- Pins: `LispEvaluatorTest#functionValuesPrintByNameAndAnonymousOnesByTheLambdaTag` and its JVM /
  WASM-P1 / WASM-component twins in `JvmLispCompilerTest` /
  `WasmLispCompilerIntegrationTest#functionValuesPrintTheSameNamedTextTheInterpreterAnswers`/
  `#theComponentPrintsFunctionValuesWithTheSameNames`, plus the ci-spec
  `function-and-stream-values-print-one-text-on-every-backend` case (all four backends, default and
  `--simd`).
