# `eval` in all three backends (interpreter, WASM, JVM)

Runtime tree-walking interpreter over the compiled value representation: `null`=nil, `Long`=int,
`Double`=float, `String`=symbol or `"..."`-prefixed string, `Object[2]`=cons, `Object[]` with
`Integer` head=function value; interpreted closures use sentinel `funcId == -1`. Supported forms and
limitations are identical across WASM/JVM -- README "Compiled `eval` limitations". A
`compile` call the program's own definitions make does not reach it: the macro-time replay
precompiles those definitions (`.kb/clos.md`, "Precompiled definitions"). Nor does a literal
form it cannot run ("Literal forms compiled ahead" below).

## Literal forms compiled ahead (`eval/CompiledAheadForms`, 2026-12-03)

**Invariant: a quoted form handed to `eval` that `_eval` cannot run as the interpreter does, and
every quoted lambda expression handed to `compile`, is compiled with the program; every other
literal form stays `_eval`'s.** "Cannot run": outside its quoted data the form has a definer
`_eval` lacks (`defstruct`, `defclass`, `define-condition`, `defgeneric`, `defmethod`, `defmacro`,
`pprint-logical-block`), a lambda-list keyword in a `lambda`/`defun`/`flet`/`labels` lambda list,
a call of a macro or a setf expander of the program, a symbol macro of the program where no evaluated
form can define one (`CompiledAheadForms.namesSymbolMacro`; it was `unbound`), or such a literal `eval` in turn. User doc:
`doc/*/guides/eval-limitations.md`, "Literal forms compiled ahead".

- **Narrow, not every literal form** (decided 2026-12-03). Compiling every literal form would
  split one environment in two: a symbol macro, a special or a macro a run-time-built form
  defines is `_eval`'s, and a literal form compiled ahead would not see it. A malformed literal
  form (a conformance test's `signals-error`) would cost a refused compile and a rerun instead
  of signalling where it runs, and the 97 ci-spec cases reaching `_eval` through literal forms
  (538 sites) would stop pinning it.
- **Shape** (the walk, `UserMacroExpander`): `(eval 'FORM)` becomes `(|%EVAL--ahead<id>|)`, and
  `(defun |%EVAL--ahead<id>| () FORM)` -- walked in the null lexical environment -- is emitted ahead
  of the top-level form the call stands in (`Session.emit`). `(compile nil 'L)` becomes the call of
  a function answering `(values #'L nil nil)`; `(compile 'name 'L)` becomes `(progn (setf
  (fdefinition 'name) #'L) (values 'name nil nil))`, what the compile runtime does with a function,
  so the program carries neither it nor the compiled `eval`; a computed name keeps `compile`, handed
  `#'L`. The macro-time evaluator defines the function too:
  a compile-time `eval-when` (the suite's `report-and-ignore-errors`) runs the form as `eval`
  would have. Ids nest (`3-1` inside site 3), stable across reruns.
- `(eval (macroexpand-1 'FORM))` is judged as the `eval` of the expansion the walk makes, an internal form folded
  to the native one first (`evalExpansion`): a definer is compiled ahead as it is written.
- Left to `_eval`: a site inside a `macrolet`, `symbol-macrolet` or a macro-shadowing `flet`
  (its local macros are no part of the null lexical environment); a form holding an object, a
  `#S`, a circle or a read-time evaluation; a form naming an operator the compile paths take only
  at the top level (`TOP_LEVEL_ONLY`: `defpackage`, `require`, the ASDF/Quicklisp directives,
  `define-symbol-macro`, `deftype`, the
  setf/compiler-macro/method-combination definers) or a macro definition the walk could not make
  (`MACRO_DEFINERS`: `(eval '(defmacro car (x) x))` signals when it runs).
- **What a site defines is a definition below the top level**: a class or a condition is
  hoisted ([clos.md](clos.md)), a structure too ([defstruct.md](defstruct.md)), a generic or a
  method takes the closure-over-let path, and a `defmacro` or a `define-modify-macro` in a site's
  form is defined for the walk of the forms after it (as the interpreter's `eval` of it serves the
  forms it runs after) and answers its name. One below the top level anywhere else registers at macro time too
  ([defmacro-backquote.md](defmacro-backquote.md), "A `defmacro` below the top level").
- Interpreter-side walks (`LispEvaluator.expandAllInterpreted`: a definition's macrolet
  pre-expansion, method combinations) compile nothing ahead; a program with no candidate keeps
  `UserMacroExpander`'s early return (`spellsCandidate`), so it is byte-identical.
- **A compile failing on a site runs again with it left to `_eval`**
  (`CompiledAheadForms.compiling`, around the front end and the backend in
  `RontoLispCli.compileRecorded`, `JvmSourceCompiler`, `WasmSourceCompiler`). The failure carries
  its site as a SUPPRESSED `macro/CompiledAheadSite` (type and message unchanged), marked by
  `NestedClassDefinitions.split` and `expandTopLevelDefinitions` -- both go on past a site's
  failure and gather every one, so one rerun leaves them all --, `LambdaLists.desugarProgram`'s
  failure hook, both backends' per-defun and per-lambda compile and the JVM's class writer
  (`writtenIn`, wasm `Ctx.lambdaWrittenIn`, or the sites a top-level lambda calls). A function a
  definition hoisted out of a site expands to (a constructor) is the site's by name (`derive`). A
  failing form that is no site's is marked with the sites it calls (`markCalls`): their definitions were hoisted right
  ahead of it (an ANSI test defining a generic and redefining it through `eval` with two required
  parameters, which the static tables refuse). Unmarked: the site among whose forms the failure
  is placed; else, once, every site defining a class, a condition or a structure -- what it adds
  reaches the whole program's tables --; else every site, the program the compile had before. At
  most 8 runs; a rerun prints only the warnings no earlier run printed (`CompileWarnings.reruns`).
  The ANSI `structures` chapter needs two runs (a structure whose initform reads a variable
  around it). A slot name a class allocates is read through one dispatch per name, so the
  classes `objects`' sites define no longer push one test's lambda past the JVM's 64 KB limit
  ([clos.md](clos.md), "`:allocation :class`").
- Residuals: a literal form compiled ahead does not see what a run-time-built form defined in
  `_eval` (a macro, a symbol macro); a class or a structure a site defines exists from the start
  (`find-class` of a class pends until it runs); a site the compiler compiles to a run-time
  error `_eval` did not have is not refused, so it is no rerun.
- **Measured** (2026-12-03, ANSI `ca06bd9`, every chapter, passing names against the parent
  commit): wasm 16,464 -> 17,868 passing tests (1,416 more, 12 fewer), the JVM 16,478 -> 17,882
  (1,413, 9). `structures` 113 -> 996 and `conditions` 218 -> 600 on both, `objects` 444 -> 541
  wasm / 540 JVM, `misc` 692 -> 724 / 690 -> 722, `data-and-control-flow` +11 (`signals-error`
  forms with a keyword in an `flet`), `reader` +1 (`#S` of a structure a site defines). Fewer:
  `misc.277`/`.311`/`.313` (a `go` out of a local function inside an `&optional` default,
  compiled to a run-time error the compiled `eval` did not have); on `objects` what a site
  defines is there from the start, so a method on `class-name` shadowed it for every class (5,
  since fixed) and, on wasm, a slot name a site's class adds sends `slot-value` of another class's
  missing slot to the wrong position (2); `printer`'s `random` tests swing by one or two.
  Re-measured after the lambda-list-default walk, keyword structure and slot names,
  `:initial-offset` and `:include` of a `:type` structure (2026-12-03, passing names against the
  parent commit, none fewer): `structures` 996 -> 1,138 on wasm and the JVM (+142), 1,022 -> 1,167
  interpreted (+145); `misc` 724 -> 728 on both (`misc.176`, `.277`, `.311`, `.313`).
  `objects` after a method on a prelude function became its generic's default, a class-allocated
  slot name's dispatch a call and a named `compile` the write of its definition (2026-12-05,
  names against the parent commit, none fewer): wasm 556 -> 568, the JVM 553 -> 568 (`class-name.1`,
  `class-0201.1`, `class-0202.1`, `slot-unbound.1`/`.2`, `class-redefinition.1`-`.3`,
  `find-class.15`/`.18`/`.20`/`.21`; the JVM also `class-0307.1`, `class-0308.1`,
  `find-class.19`), interpreted 609 -> 610 (`setf-class-name.2`).
- **Size**: `(eval '(defstruct point x (y 2)))` and a use, 431,561 -> 13,797 B JVM / 274,139 ->
  3,948 wasm / 276,116 -> 5,115 component (the program no longer carries the compiled `eval`);
  `(funcall (compile nil '(lambda (&optional (a 7)) a)))`, 616,970 -> 8,366 / 479,254 -> 686 /
  481,860 -> 1,829; `(compile 'f '(lambda (a &optional (b 2)) ...))` and a call (2026-12-05),
  605,038 -> 28,080 / 532,983 -> 10,199 / 535,592 -> 11,434; `(eval '(defclass ...))` and a use,
  431,590 -> 81,516 / 274,097 -> 26,827. A
  program with no site is byte-identical: the 261 example, size-report and bench programs, `.class`
  and `.wasm` (the exit clear of `.kb/multiple-values.md` aside).
- Pinned by ci-spec `literal-forms-handed-to-eval-or-compile-are-compiled-ahead`,
  `JvmSourceCompilerTest.aLiteralFormTheCompilePathsRefuseIsLeftToTheCompiledEval` (and its wasm
  leg: a lambda refused where no position places it).

**`compile` on all four backends (2026-11-04, agrees with SBCL 2.2.9):** `(compile name
[definition])` answers the name or the function plus `nil nil` (`passesMultipleValues` lists it).
`(compile 'name)` keeps the definition and signals what `fdefinition` does; compile-runtime.lisp's
`%compile-check-name` asks `macro-function` first. compile-runtime is injected after the prelude,
so a program NAMING `compile` selects `macro-function` by surface fact (`referencedBySurfaceForm`,
`LibraryDefunPruner.SYNTHESIZED_ENTRIES`, `UserMacroExpander.usesMacroIntrospection`), and one that
only reaches the runtime through a coerce or a registration gets the variant without the test
(`CompileRuntime.forms`), which it cannot call. `RuntimeFunctionNames` counts a `compile` site, a
quoted name included, since its name is computed inside the runtime. A literal `(compile 'name definition)` of a name with a `defun` moves the definition to the
namespace (`compiler/RedefinedDefuns`, `.kb/symbol-runtime-api.md`), so every reference sees the
new one; through a computed name, a reference reads the name's cell for it ("A write through a
computed name" there). A literal
`(compile 'name definition)` of any other name gets the setf-only forwarder of that file, so the
name is no undefined
function to a warning or to `UndefinedWarnings`; every call already worked (2026-11-04, the
`looked up when the call runs` arm). A computed name or `(funcall 'compile ...)` still warns.
Pinned by ci-spec `character-and-compile-of-a-name`,
`RontoLispCliStreamsTest#anUndefinedNameAProgramCanBindAtRunTimeWarnsThatItIsLookedUp`.

## A macro of the program (`eval/MacroRow`, `macro/UserMacroRows`, 2026-12-06)

**Invariant: a form built or read at run time that calls a macro the program defines at its top level expands as the
interpreter's does, on all four backends** -- before, `_eval` answered `undefined-function` (the floor: an unknown
operator never answers nil; measured 2026-12-06 on `(eval (list 'm 1))`, `--dynamic`, and a reference-gated built-in, all
signalling). ci-spec `eval-and-compile-run-the-macros-of-the-program`.

- **Row, not a second macro table.** `UserMacroExpander.Session` keeps each top-level `defmacro`, the one a
  `define-modify-macro` expands to among them (`recordMacroDefinition`,
  the program's own forms only, no `implementationPrefix`) and hands `EvalReferences.process` a `UserMacroRows`;
  `MacroRow.definition` writes `(defun |%M--row| (args env) ...)`: `&whole` bound to `(cons 'name args)`,
  `&environment` to nil, the rest of the lambda list a `destructuring-bind` over `args`, the body in `(block name ...)`.
  A leading docstring and declarations are dropped. The row's body is expanded lazily (`row`), only for a selected
  macro: expanding it runs other macros and `gensym`, so a program that carries none stays byte-identical.
- **Dispatch.** The rows join `%eval-expansion` ahead of the built-in macros', so a user macro shadowing one wins. The names
  are compared as the macro-function table spells them (`CL-USER::M`). **The dispatch and the rows stand at the END of the
  program** (`Selection.macroDispatch`, `UserMacroRows.trailing`): a macro in a package the program makes needs that
  package to exist where the quoted name is resolved, and `requalifyShadowedClNames` spells the generated names for the
  package the program ends in. Everything else of the table stays at the head.
- **Selection** (`EvalReferences.macroRows`): a macro whose name the program's own quoted data spells (anywhere in it:
  ``(eval (list 'm 1))``, ``(eval `(m ,x))``, `(mapcar #'eval '((m 1)))`; read in the package its form stands in, so a
  bare `m` under `(in-package :app)` is `APP::M`, `quotedNames`), every macro defined outside a spliced system when
  the forms are read at run time (`readForms`), and, to a fixpoint, those the selected rows spell; what a row quotes
  selects built-in rows as any quoted data does. A spliced library's quoted names select nothing: a library macro its own
  `eval` builds is not carried. **Trap: the `macro-function` table the macro pass appends quotes every macro's name**
  (`emitMacroFunctionTable`), so `Scan` takes no symbol from that defun (`definesMacroTable`); without that rule a
  program naming `macro-function` carried every library macro and 10 example programs grew. A deferred ASDF component
  (`SplicedComponentGroups`) is at system depth 0, so its macros count as the program's for `readForms`.
- **Measured** (2026-12-06): 7 macros (`&whole`, `&key`, a helper call) cost +5,949 B JVM / +5,780 wasm / +5,797
  component; the ci-spec corpus as one program (every program macro carried, `readForms`) 16,559,628 -> 16,700,585 B wasm;
  the 246 example programs compile to byte-identical `.class` files and `.wasm` with the same logs (180 compile, the rest
  need a download and fail alike). ANSI JVM, passing counts against the checked-in `results/jvm.md` (same suite
  revision): `cons` 1,626 -> 1,794, `arrays` 1,265 -> 1,332.
- **Trap: what a `define-modify-macro` expands to is `CL-USER::%MODIFY` in the code of another package**, no name of
  `cl`'s: `EvalReferences.standardName` counts it as the operator, or the program carries no row of it. A name of
  `PackageRegistry.CL_INTERNALS` would read bare everywhere.
- **Corpus contract** (`UndefinedWarnings.forbid`): the ci-spec program compiles with no undefined-function warning, and
  one a source-spelled variable excuses is only the variable's. So a ci-spec case never calls directly a function
  only an `eval` defines (`(uem-t1)` warned): it calls it by name (`(mapcar #'funcall '(uem-t1 ...))`). The row's
  parameter names (`%EVAL-USER-ARGS`, `%EVAL-USER-ENV`) are implementation names (`ImplementationNames`).
- **One in the scope of a top-level binding form is no row**: its function closes over what the form binds, so the
  definition stays where it stood, binding forms and all, as one below the top level does
  (`UserMacroExpander.runTimeDefinition`; next section) -- only where a form can name the macro, else the form is consumed
  whole. One a macro built with nothing around it is a row (`CompiledAheadForms.topLevelMacro`). **Trap: the written
  function comes ahead of a row**, so a top-level definition behind one the program writes is written as well
  (`CompiledAheadForms.writesMacro`). Two rows of one name are the last one from the start.
- **A spliced library's macro** (2027-01-02) is carried when a library top-level form the peephole
  prune leaves (`LibraryDefunPruner.pruneAhead`) evaluates or compiles quoted data that spells its
  name (`EvalReferences.libraryQuotedNames`, `Scan(true)` symbols), as fiveam's `register-test`
  builds `(named-lambda ...)` and cl-markup's `markup*` builds a `markup` call. A program whose
  code calls `macroexpand`/`macroexpand-1` on a computed form (`Scan.runtimeMacroexpand`) carries
  every built-in macro row, the core operators `_eval` has arms for (`%EVAL-MX-ROW-*` in
  `eval-macros.lisp` via `EvalMacroRows.macroexpandOperators`, out of `ROW_OPERATORS`), and every
  library macro any remaining system form's quoted data spells; a pruner
  `find-symbol`/`intern` of a computed name and a literal package keeps the third-party
  definitions of that package (`PackageWalks.computedLookup`, not ASDF/UIOP/rontolisp). The
  prelude's `macroexpand`/`macroexpand-1` answer from `%EVAL-EXPANSION` when the program carries it
  (`EXPANSION_SOURCES`, `EXPANSION_WRITES_SOURCES`): a row's expansion is `(values form t)`, one
  that returns the form unchanged still signals. Pinned by `LibraryMacroEvalE2eTest`;
  `compileAndRunMacroexpandOfAComputedArgument` / `compileMacroexpandOfAComputedArgument` pin the
  row answers. **Trap: `macroRows(program, macros, places)` runs on the unpruned program ahead of
  the tree-shaker**, where a dead library function's `macroexpand` call (ironclad's
  `trivial-macroexpand-all` in a clack graph) or a dead macro body's `eval` is still present; it
  asks `libraryQuotedNames` with the program's own flag alone, or every quoted name of every dead
  library form becomes a row whose references the pruner keeps live (alexandria's
  `destructuring-case` rows kept `EXPAND-DESTRUCTURING-CASE`, +5,190 B wasm / +4,314 B JVM for
  clack-hello, 2027-01-02). The live program's `process` still takes the library's flag for
  djula's arnesi walker.
- **Not carried** (calling one signals `undefined-function`): what a top-level
  `(setf (macro-function 'm) ...)` wrote, which the macro pass consumes, and a library macro no
  live library form's quoted data spells. `&environment` is nil.

## A macro defined when the program runs (`%eval-run-time-macro`, 2026-12-24)

**Invariant: a macro function written at run time expands the calls in the forms evaluated after it, on all four
backends, until `fmakunbound` or a `(setf symbol-function)` of the name.** One table, `%macro-function-writes%` (name to
function, nil once unbound), for every writer: a run-time `(setf macro-function)`, an eval'd `defmacro` /
`define-modify-macro` (rows), either below the top level. ci-spec `eval-and-compile-run-the-macros-of-the-program`,
`setf-macro-function-at-run-time`; measured on the ANSI suite, JVM passing names: `eval-and-compile` 243 -> 276
(interpreter 262), `data-and-control-flow` 1,313 -> 1,319.

- **`_eval` asks it after the form's own macros and functions, before `_fenv` and the registry** (`%eval-run-time-macro
  (op form env)`, `%eval-expansion`'s protocol: the form itself for no macro). The program's compile-time macros keep
  their place on the miss path, so a macro written over one wins, and a function of the name loses to a macro written
  over it. Kept as the interpreter has it: a `defun` evaluated after the macro leaves the macro (CL replaces it).
- **A `defmacro` or a `define-modify-macro` below the top level** (`CompiledAheadForms.defineNestedMacro`) is
  `(progn (%set-macro-function 'name #'(lambda (form env) ...)) 'name)` where `EvalReferences.EvaluatedNames` says an
  evaluated form can name the macro (data spells it, or the program reads forms), else its quoted name as before. The
  function closes over the bindings around it; one the walk or a compile cannot make is left out as a site is.
- **`macro-function`, `macroexpand` and `macroexpand-1` read the table in such a program only**: the prelude's
  `MACRO_WRITES_SOURCES` variant (`Variant`) of `%macro-fn` and the two. There the function of a macro only the compile
  knew is a forwarder, a fresh one per ask as the interpreter's: handed a form of another name (what an alias calls it
  with) it answers the form under its own name, which `_eval` expands.
- **`fmakunbound` / `%set-symbol-function` call `%unbind-macro`** where the program defines it (it lives in the
  `%set-macro-function` entry: an entry of its own would grow every baked package table). A literal `fboundp` of a name
  nothing defines asks the table; a computed one asks `%operator-function` behind a tombstone too.
- **A place that is a macro call** (`%eval-macro-place (place value env)`, CLHS 5.1.2.7): `_store` asks for its expansion
  between the place rows and the `(setf name)` functions, a local macro first; the rows that read and store a place
  (`incf`, `rotatef` ...) are handed it expanded (`%eval-expand-places`), so its subforms evaluate once. Carried where data
  spells a storing operator and the program has a macro a form can name, or stores in a `(the type place)`, whose row
  answers the place (`the` among `EvalMacroRows.Stores.operators`: spelled alone it grew `hello-ningle`, whose systems
  spell it, by 765 B). Before, `(eval '(setf (m x) 1))` assigned nothing.
- **Cost**: a program that uses none of it is byte-identical (59 programs that evaluate forms, JVM and wasm). One whose
  forms are read at run time carries the rows and the writers: 939,948 -> 948,358 B wasm (+0.9%; gzip -9 255,461 ->
  257,774), JVM +1.2%.

## Shape

Interpreter: a `LispFunction` registered in `LispEvaluator`'s constructor (avoids a circular dep).
WASM (`WasmEvalRuntimeBuilder`/`WasmEvalCompiler`) and JVM (`JvmEvalRuntimeBuilder`/
`JvmEvalCompiler`) mirror each other: `_lookup`/`_env_lookup`/`_eval`/`_apply`/`_store` + a
persistent top-level env (`GLOBAL_ENV` wasm global / `_genv` JVM field), with
`setq`/`setf` delegating to `_store`. Emitted only when `programUsesEval`; WASM keeps
stubs to hold fixed function indices, JVM needs none.

**An arm of wasm's `_eval` or `_store` ends in an exit they share, not in a return of its own** (2026-12-28): nil, a form
evaluated in the tail (`return_call`, no stack), a sequence, the application, the form itself, the malformed report; in
`_store` the binding of a symbol (its only arm), the form that stores, no place. What they ask of the macro table they call by
index (`EvalHooks`; `HOOK_PARAMS` states the counts), so no name of `EvalMacroRows.ENTRIES` has a registry row on wasm. A
program that only asks for the mirror gets the store of a variable and a lookup that takes every name for a symbol: only an
evaluated form can bind anything else (`_set_symbol_function`, `_fmakunbound` and `progv` check). Bodies in B, `hello-ningle`:
`_eval` 2,666 -> 1,655, `_store` 1,181 -> 599; `(print (eval (read)))` 3,698 -> 2,267 and 1,481 -> 756.

**A cons place in an evaluated `setf` signals as the interpreter does** (2026-12-29; ci-spec
`eval-store-in-a-cons-place-signals-what-it-walks`; SBCL 2.2.9 has the same condition and datum, its own report text and
`UNSIGNED-BYTE` for `nthcdr`'s index). `_store`'s own arms, no place rows, handle `car`, `cdr`, `nth`, `first`..`tenth`
and `c[ad]+r`: the walk calls `_nthcdr` and the inner compositions call `_car`/`_cdr` (on wasm their checked bodies
report `NTHCDR`/`CAR`/`CDR` type-errors; the JVM names the same reports), and the store checks its target for a cons and
reports `RPLACA`/`RPLACD`'s `CONS` type-error (`_type_err_list` under the operator table rows, which EH mode interns
beside the arms; `_teRaw`/`_opTypeErr` on the JVM), trapping outside EH mode. The arms come only where a form can store in
one: `%EVAL-STORE-ARMS-POSITION` (`nth`, `first`..`tenth`, and any selected `%EVAL-LOOP` row) and
`%EVAL-STORE-ARMS-COMPOSITION` (`car`, `cdr`, `rest`, `c[ad]+r`), selected from the places a form stores in
(`storesAnywhere` or an unknown place selects both); both are `EvalMacroRows.ENTRIES`. Size against the place-row
variant, wasm raw / gzip -9: `(print (eval (read)))` 679,414 / 235,610 -> 678,219 / 235,180 and at `--optimize=size`
336,644 / 179,042 -> 336,498 / 178,793; `eval-store-in-a-cons-place-signals-what-it-walks` 250,673 / 84,793 -> 249,775 /
84,630; `eval-setf-car-cdr` 156,197 / 49,335 -> 155,933 / 49,293; `eval-defun-then-call` -555 and
`eval-expands-the-built-in-macros` -841; `hello-ningle` 532,476 / 266,603 -> 532,465 / 266,606; `hello-clack`,
`httpbin-worker`, `spring-di` the same bytes. Larger: `eval-and-compile-run-the-macros-of-the-program` +561,
`eval-runs-the-keyword-clauses-of-loop` +252, and four small cases +9..+17 (the marker functions).

With the lookup of a `(setf name)` function and the arms of `list` and `+ - * /` gone (below), raw / gzip -9:

| program | before | after |
| --- | --- | --- |
| hello-ningle | 583,648 / 286,131 | 560,123 / 277,006 |
| hello-clack | 150,111 / 83,000 | 150,092 / 83,000 |
| httpbin-clack | 155,581 / 86,109 | 155,573 / 86,147 |
| httpbin, spring-di | no evaluator | the same bytes |
| P1, `(print (eval (read)))` | 682,026 / 235,756 | 678,562 / 234,788 |
| the same with `--optimize=size` | 341,134 / 180,551 | 338,293 / 179,679 |
| P1, eight evaluated assignments | 687,676 / 238,046 | 683,785 / 236,808 |
| the same with `--optimize=size` | 344,267 / 182,404 | 341,036 / 180,722 |

Of the 215 ci-spec programs that evaluate, read or load, 134 are smaller at `--optimize` and none larger; at
`--optimize=size` 132 are smaller and two, which only ask for the mirror, larger by 2 and 19 B: 14 B less code, and the
addresses of their packed data moved ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "The encoder").

## What a form that is no call answers, and what no binding answers

**Invariant: `_eval` agrees with the interpreter and SBCL 2.2.9 on the three below (2026-11-05, ci-spec
`eval-signals-an-unbound-variable-and-an-undefined-function`, `eval-answers-a-value-that-is-no-form`).**

- **Anything but a symbol and a cons is its own value.** The arms enumerated the self-evaluating
  representations, so each one added later fell through: `(eval (vector 1 2))` was NIL on the JVM and a
  cast-failure trap on wasm, as were a character, a hash table, a stream and an instance. `_eval` asks
  the one question now: wasm `ref.test cons`, the JVM `consp`'s shape (`JvmOperandTypeRuntime.ConsShape`:
  an `Object[2]`, no `BigInteger[]`, no `Integer` or `String[]` head).
- **`t` and a keyword are their own value; any other symbol no binding holds signals `unbound-variable`**
  naming it: `_symbol_value`'s text and class, on wasm through the same `UnboundVariableReport` (a trap
  outside EH mode). The JVM's one case-flipped retry stays and reports the original spelling.
  Before, it answered the symbol, so `(eval '(+ 1 x))` reported `+: The value X is not of type NUMBER`.
- **An operator no namespace answers signals `undefined-function`** before evaluating an argument, through
  `_apply`'s symbol probe (on wasm the spread dispatcher's), the path fmakunbound's tombstone already took;
  so does `#'name` and
  `symbol-function` of one, and of a retired one. Before, each answered NIL, which is why
  `(eval '(typep 1 'integer))` was NIL. The directives a file a runtime `load` reads may start with
  (`in-package`, `defpackage`, `declaim`) are rows like any macro, with no arm of `_eval`.
- **What the corpus relied on (measured 2026-11-05, before signalling).** Baseline jar against the change:
  every ci-spec case that can reach `_eval`, alone on JVM and P1 and the component; the library E2E classes
  whose sources call `eval` (Alexandria, clsql, cl-who, esrap, ironclad, iterate, trivia, contextl). The
  only readers of the old answer were standard variables a form read at run time named, which no gate had
  seeded (`(eval (read-from-string "pi"))` answered PI), and the operators below. Both are `EvalReferences`.

## The built-in macros (`macro/eval-macros.lisp`, `macro/EvalMacroRows`)

**Invariant: a built-in macro answers through `_eval` what it answers compiled, on all four backends, without an
arm per macro** (2026-11-05, ci-spec `eval-expands-the-built-in-macros`, agrees with SBCL 2.2.9 but for the text of an
`ecase` and of a `return-from` no block encloses). `_eval` asks the table where it would report an undefined function:

- `eval-macros.lisp` holds one `%eval-row-NAME (args env)` per operator, answering the form it expands to, and
  `EvalMacroRows` generates `%eval-expansion (op form env)`, a `%symbol-is` chain the compilers search
  (`NameDispatch`), answering the form itself for a name no row holds. The JVM's `_eval` calls it through
  `_lookup`/`_apply` (no bounce or signature to know about), wasm's by its index, and evaluates the answer in the form's
  environment. What the runtime calls so is in `EvalMacroRows.ENTRIES`: on the JVM a name missing there has no row and is an
  undefined function. A form re-expands every
  time it runs. `%eval-place-NAME (args value)` is the same for `_store`, reached where no place arm matched, and
  `dotimes` is a row: its arm is gone from both backends.
- **The subforms of a stored place run once each, ahead of the value** (CLHS 5.1.1.1). `_store` is handed a value, so
  where the order can show `_eval`'s `setf` evaluates what `%eval-ordered-store (form env)` answers instead, the arguments
  bound around each store (`%eval-with-places`); `psetf` binds each value behind the arguments of its place. Carried where
  the data holds such a store (`EvalMacroRows.storesOutOfOrder`), a `setf` apart from what it stores or text naming one,
  and for a form read at run time. A symbol macro's place expands through `%eval-symbol-macro-place` before the
  ordering test (`%eval-ordered-pairs-env`, gated on the `symbol-macrolet`/`define-symbol-macro` rows) and an
  updating row's place through `%eval-expand-places-sm` (`EvalMacroRows.expansion`, `PSETF` and `PSETQ` included; other rows
  unchanged, so a program spelling no symbol macro stays byte-identical), or both through `%eval-stores-through` and
  `%eval-expand-places-through` where a place inside another can stand for a third or an expander can define one: the
  expansion's arguments run once, ahead
  of the value, under `setf`, `setq`, `incf` and `psetf`, as the interpreter has them. Cost: `(print (eval
  (read)))` 679,041 / 235,431 -> 679,779 / 235,578 wasm raw / gzip -9; a program whose data spells
  `symbol-macrolet` +1.6 to +4.4 KB. ci-spec `eval-binds-macros-in-its-environment`. A
  place's `default` runs for its effect (`%eval-past-default`).
- **A row expands to closures, not to arms.** `(block b . body)` is `(%eval-catch tag (lambda () . body))`, so what
  an arm cannot do in bytecode is an ordinary Lisp helper over the compiled operator: `%eval-handler-case`,
  `%eval-unwind-protect`, `%eval-values-of`. Temporaries are fixed names (`%eval-cursor`): an inner one shadows the
  outer only where no outer read happens, and no form of the program names them, so nothing advances `gensym` but the
  five values of a place (`%eval-temporary`), in a program with a setf expander.
- **A row reads the lexical environment.** An `env` entry is an ordinary `(name . value)` cons. `(block name)` and
  `(tagbody tags)` are bound to `%eval-exit`, and `return-from`/`go` walk `env` for the innermost that serves them:
  their identity is the catch tag, so a nested closure still finds its block. `flet`/`labels` bind the alist
  `%eval-functions`, which the operator path and `#'name` look a name up in first (only where a row exists). `_eval`'s
  `defun` takes its lambda expression from `%eval-defun-lambda`, which makes the function's block, where the data spells
  `defun` and `return-from`.
- **Package directives** (`defpackage`, `in-package`) are ordinary rows: carried where the program's data spells them
  and by every program evaluating a form it reads, a runtime `load` included. They reach the run-time package table,
  whose price is nearly all `defpackage`'s: `(print (eval (read)))` on P1, raw / `gzip -9`, 669,144 / 232,183 with
  neither, 687,217 / 237,662 with `defpackage`, 687,553 / 237,842 with both (2026-12-28). `.kb/packages.md`, "Run-time
  packages on the compile paths". Each row judges its own arguments, not the dispatch: a form held as text is not judged
  ("Argument counts"), and `(eval (read-from-string "(in-package)"))` was a `package-error` naming NIL (ci-spec
  `eval-names-what-the-text-the-program-holds-spells`).
- **A helper's quoted symbol brings the row of what it names, compared with or not** (the next bullet). `%eval-counted`
  compared an operator with `'defpackage`, so every program judging argument counts had the run-time packages:
  ci-spec `eval-defun-then-call` 316,697 / 115,043 -> 180,547 / 58,706 without. What differs per operator is generated
  into the dispatch (`EvalMacroRows.countedArguments`), and `%eval-find-exit` compares kinds without naming one.
  `EvalReferencesTest#theArgumentsOfAFormAreCountedOnlyWhereOneCanHaveAWrongCount`.
- **Selection.** `EvalReferences` counts the rows a program's data spells; a quoted symbol in a selected row brings
  that row (`EvalMacroRows.walk`), and the gated operators it quotes (`typep`) go through the one reference pass.
  `%eval-soft-*` definitions are not followed for quoted data, so `(dolist (x l) x)` carries no `block` and stays out of
  wasm EH mode, which `catch` forces; it blocks only a body spelling `return`, whose row the program then has. `compile`
  and `coerce` count as evaluating for selection only: they say nothing about a form read at run time, but a
  `read-from-string` of a literal beside a `compile` names what the literal spells as spelled data like an `eval`
  (`EvalReferences.readForms`; ci-spec `character-and-compile-of-a-name`), so `(compile nil (read-from-string
  "(lambda () (dolist (x l) x))"))` carries the `dolist` row. `LibraryDefunPruner`
  roots the table when `eval`, `compile` or `coerce` is live, so a library's dead `eval` does not keep it.
- **`formatter`** is a row over the compiled helper `%eval-formatter`: `_eval`'s `lambda` takes no lambda-list
  keyword, so the `&rest` function cannot be built in `_eval`. ci-spec `eval-of-a-formatter`.
- **Specials** (agrees with SBCL 2.2.9 on every binding form, 2026-12-25; ci-spec
  `eval-binds-specials-by-name-and-answers-its-own-values`). An eval'd `defvar`/`defparameter`/`defconstant` goes through
  `boundp` and `set`, which answer a compiled special without a value, where `%global-access` throws. A name is special in
  an eval'd form if it is in `%eval-specials%` (the run-time `defvar`s), if a declaration of the form says so, or by
  `%eval-compiled-special-p`, a name test the compilers generate over the final `specialVars` less the names only a local
  declaration of compiled code names (`SpecialVarCollector.withoutLocallyDeclared`): with those in it, a parameter was
  dynamic because some other function declared its name (ANSI `macrolet.43`).
  - `_eval`'s `let` asks `%eval-special-let`, which rewrites one with a special into `%eval-progv` over a closure (a
    compiled `progv` binds a name in no arm in the mirror) and gives each special name the lexical value `:%eval-special`:
    `_envLookup` ends at that mark and answers no binding, so the name reads dynamically past an outer lexical binding of it.
    `_eval`'s `lambda` closes over what `%eval-special-lambda` answers, a `let` of the special parameters around the body,
    which serves `defun`, local functions and `handler-case` clauses; every other row binds through `let`.
  - **Trap: the thunk's body is `(cond (t ...))`**, which hides the declarations from the thunk's own `lambda`; with them in
    sight it asked for the same `let` without end.
  - A row that wraps its form's body (`while`, `tagbody`, `block`) leaves the declarations inside the wrapper, where no form
    of a program has one, and `%eval-soft-declarations` looks there. `%eval-scoped-NAME` stands in for the row of `let*`,
    `locally`, `dolist` and `symbol-macrolet` where the `let` hook is carried.
  - The hooks exist only where data can bind a special: a `defvar` or `declaim` row, or a form of the data that binds
    (`EvalReferences.LET_BINDERS`, `LAMBDA_BINDERS`) an earmuffed name, one the code proclaims or one a `(special ...)` of
    the data names. A form built of its pieces binds the names at their places, `(list 'let (list (list '*x* v)) '(f))` as a
    backquote reads (`Scan.builtBinding`), and any name the program's data spells where one is computed or the operator
    stands elsewhere (`(append '(let) ...)`); a spliced system's does not count. A program that starts to carry them grows
    by 21 KB of wasm, the dynamic-binding machinery among it; one that reads forms has them.
  `declaim`'s row (`%eval-proclaim-specials`) registers a `special` proclamation's names and answers nil; any other
  specifier is ignored (ANSI `declaim.11`; ci-spec `eval-expands-the-built-in-macros`).
- **Values** (`.kb/multiple-values.md`). The channel is what a consumer reads of an eval'd form, so `_eval` empties it on
  entry, after a call's arguments, and on every arm that answers one value after evaluating something else (`if` with
  no else, `when`/`unless` of an empty body, `cond`, an `and`/`or` stopping before its last form, `while`,
  `setq`/`setf`, `+`, a `c[ad]+r`), and `_apply` before a closure's body:
  `(multiple-value-list (eval '(progn (values 1 2) 3)))` answered `(3 2)`. A call or a tail form publishes for itself.
  Only where the program runs forms through eval. Residue: an eval'd `with-output-to-string` onto a given string answers
  one value.
- `setq` and `setf` are one arm: `(setf a 1 b 2)` assigned the first pair and dropped the rest. `let` takes `(x)` and a bare
  `x`, which threw and trapped. A `throw` and a `return-from` carry their value's values as a list (`%eval-throw-values`).
- **`loop`'s keyword clauses** (2026-11-05, ci-spec `eval-runs-the-keyword-clauses-of-loop`, agrees with SBCL 2.2.9 where
  the compiled loop does) are `LoopExpander` ported to the file's `%eval-loop-*`: same parse, same clause order and
  divergences (`.kb/loop-iteration-heads.md`), the refusals its text, so a change to one is a change to both. Hidden variables
  are places of one list, `(nth k %eval-loop)`: `make-symbol` collapses same-named symbols on the JVM (`_envLookup` compares
  strings), and a fixed name per clause has no bound. `across` reads with `elt`, so a loop does not open the `aref` gate. A
  package walk stays out of every other loop: `%eval-soft-loop-symbols` names its helpers as data, and `EvalReferences`
  spells the walk for a word (`EvalMacroRows.loopWordWalk`) behind `being the` in the data, or quoted alone beside a `being`
  quoted alone, as `(list 'loop ...)` spells it. **Trap: `symbol` is a type too**: the word alone brought the package table to a
  program with an eval'd loop and a `(check-type x symbol)`, 49.7 KB of its 383,880 B of wasm. **Trap: the default `*package*` stands in the walks, not in what the parser builds**: a mention, quoted
  or not, makes every loop-evaluating program's printer ask the current package (`printsUnderAPackage`). **Trap: a name the
  table binds counts as spelled**, so one the prelude is selected by brings its definition into every program with the row: a
  parameter named `read` carried the reader (`(eval '(loop ... being the hash-keys ...))`, 478,584 -> 311,920 raw wasm bytes
  without it, 2026-12-24).
- **Macros a form binds** (2026-11-05, ci-spec `eval-binds-macros-in-its-environment`, agrees with SBCL 2.2.9). Three arms on
  each of `_eval` and `_store`, present only with their row (`EvalHooks`, `carries`), none costing a program without one:
  - `macrolet` binds the alist `%eval-macros` beside `%eval-functions`; the operator path asks it first, applies the expander to
    the whole form and evaluates the answer in the form's environment. The expander is a closure over `destructuring-bind`,
    the one place a run-time lambda list has keywords. `flet`/`labels` take a name they bind out of the alist, which is what
    makes the first-asked order right. Lite: `&environment` is nil.
  - `symbol-macrolet` is a `let` whose values are `(%eval-symbol-macro . expansion)`, so shadowing is the alist's. A read of a
    lexical binding tests for the mark and evaluates the expansion where the read stands (`(symbol-macrolet ((a x)) (let ((x 3))
    a))` is 3); `_store` hands the expansion to itself, a place like any other.
  - `define-symbol-macro` keeps the alist `%eval-symbol-macros%`, consulted where no variable answers. **Trap: read it through the
    mirror, as both arms do.** A compiled read of the global from `_store`'s path signals: every global's first mirrored store
    comes there, before this defvar ran (`(eval (read-from-string "1"))` died on `%EVAL-SYMBOL-MACROS% is unbound`).
    **Trap: `set` writes the value cell, whatever macro the name is.** `%set-mirror` gives the name a binding before it calls
    `_store`, which would take it for the macro: global-vars' stands for `(symbol-value 'name)`, and the store came back to
    itself without end (ci-spec `define-symbol-macro-read-and-write`).
    The program's own definitions: "A place of the program" below.
  - `with-slots`/`with-accessors` evaluate the instance into `%eval-instance` and expand a second row, `%eval-instance-macros`,
    which reads it from `env` and quotes the VALUE into each variable's form: a variable is expanded at its reference, where a
    nested form's `%eval-instance` would answer.
- **A local function or macro named `nil`** (2026-12-24, ANSI `flet.49`/`.50`, `labels.24`/`.25`, `macrolet.16`; ci-spec
  `eval-expands-the-built-in-macros`): `_envLookup` / `_env_lookup` compare symbols and pass over a nil key, so the rows
  key it `%eval-nil` (`%eval-local-key`), and `_eval` reads `(nil ...)` and `#'nil` under that key where a row of `flet`,
  `labels` or `macrolet` is carried (+394 to +461 B of wasm there; no other program moves). A miss is the undefined
  function NIL it was.
- **A destructured value that is no list** (`%eval-required`, `%eval-no-more`, same day): an atom where a parameter is due
  is `car`'s type-error, and one where the lambda list has `nil` counts as no element, the interpreter's `program-error`
  (ANSI `destructuring-bind.error.10`).
- **`(setf name)` functions:** `%eval-setf-form` (`LispMacroExpander.evalSetfRuntime`) answers the call of the function
  `%eval-setf-name` finds, and `_store` asks it after the place rows, so
  `with-accessors` and any eval'd `(setf (accessor x) v)` of a `defclass` accessor or a `(defun (setf f) ...)` assign.
  The finder is a lookup (2026-12-28): `%setf-NAME`, the symbol the function is stored under, where that is `fboundp`. An arm
  for each `(setf name)` function was what made each a value; with the lookup the registry row does, and
  `WasmLispCompiler.nameProducers` keeps that wherever a name can come out of data. `hello-ningle` lost none of its 255:
  the 61 values gone were the segments, bodies of methods the compiler names (`%setf-PKG:%NAME--mN`, which no
  form can ask for) and what those alone reached. On wasm a module that makes no symbol at run time (`usesIntern` false,
  `_intern` a stub that answers its address) keeps the arms (`segmentedNameDispatch`), each the quoted symbol, asked for
  with `fboundp` where a definition below the top level makes the function or the program writes or retires it
  (`RedefinedDefuns`); its programs are small. On the JVM one chain of arms was 159 bytes an arm, past the 64 KB limit
  over dexador's 451 (2026-11-06). Pinned by
  `JvmLispCompilerTest#anEvaldSetfFindsItsSetfFunctionByTheSymbolThatNamesIt`.
  An eval'd `(defun (setf name) ...)` binds `%setf-name` (both `defun` arms; wasm's
  `emitSetfFunctionSymbol` is `%setf-function-symbol`'s build), the symbol a computed `fdefinition` /
  `fboundp` of the list probes. Until 2026-11-07 it bound the list, which no lookup compares:
  `(fdefinition (list 'setf n))` signalled undefined-function on the JVM, P1 and the component (typo's
  `ensure-fdefinition`; ci-spec `eval-defun-then-call`).
  In a wasm module that makes no symbol, the arm compares the place with the names `evaluatedSetfFunctions` gives (those
  the program holds as values, whose `%setf-NAME` its code or a table names) and binds that symbol; a function no code
  names is bound to nothing. Through the stub the function was under a symbol no lookup has, so the program's code did not
  find it (2026-12-30: 44 of 224 programs wrong on P1 and on the component, now none; ci-spec standalone
  `a-setf-function-an-evaluated-defun-makes-is-the-one-the-code-names`). To intern there instead is +1,249 B raw at
  `--optimize=size` (80,829 -> 82,078), +2,748 B at the default level; the rows are -99 B in a program that evaluates forms
  and names no such function, -51 to -53 B in one that names one. **Trap:** a program that builds the list
  (`` `(setf ,name) ``), evaluates a store in a place it defines no function for, or evaluates one beside `fmakunbound`
  interns: a test of this holds none of them.
- **A place nothing stores in is the undefined function `(setf name)`, and `#'(setf f)` is a function** (2026-12-27, agrees
  with SBCL 2.2.9; ANSI `fdefinition.5`; ci-spec `eval-expands-the-built-in-macros`). Before, an eval'd store in one
  assigned nothing in silence, and `(eval '#'(setf f))` was a null dereference on the JVM and a trap on wasm. The finder
  ends in `%eval-no-setf`, which signals. A structure accessor's writer is
  generated only when asked for (`referencedStructWriterDefuns`): with `%eval-no-setf` in the program, by the accessors its
  data and its strings spell. `%eval-function-named` answers the `function` of anything but a symbol: `nil` is undefined, a
  number a `program-error`. Each is carried only where a form can need it (`EvalMacroRows.Needs.storedPlaces`,
  `storesAnywhere`, `definesSetf`, `namesFunctions`): an operator the program's own definitions give a writer asks for none,
  but where a `defun` below the top level makes the function again or a `fmakunbound` can retire it, one of another quoted
  name not counted (`EvalReferences.removeWritten`; counted, it was +2,046 B in a program that had been right):
  an eval'd store in one answered its value and stored nothing, on the JVM and wasm, or signalled `%setf-NAME` undefined
  (2026-12-30; ci-spec standalone `an-evaluated-store-calls-the-setf-function-a-run-defines-again`; such a program is
  +50 B to +1.5 KB at the size level).
  `storesAnywhere` is a storing operator apart from its place, as `(list 'incf place)` and the template of a macro spell it:
  it can store in every place the data spells, a `(the type place)` too (`EvalReferencesTest#aPlaceIsAMacroCallOnlyWhereAFormCanStoreInOne`).
  Counted for `setf` alone, `(eval (list 'incf '(ldb (byte 4 4) w)))` was `undefined-function`, or stored nothing where the
  program had a macro.
  - **What stores without a storing operator in front of the place** (`EvalMacroRows.Stores`, 2027-01-01; the same test,
    ci-spec standalone `eval-stores-in-the-place-a-restart-names` and `eval-reaches-what-a-macro-expands-to`). Not counted,
    each was a store lost in silence or an undefined `(setf fill-pointer)`: the place of `check-type`, `assert`, `ccase`
    and `ctypecase` in a program of restarts (the lost store failed the test again, for ever); the expansion of a symbol
    macro or an accessor's name that is assigned, a `setq` too; any place where the operator stored in is a macro of the
    data; a form in the tail of a list, `(cdr '(:add setf (car x) 5))`.
  - A `(the type place)`, a macro call or a symbol macro inside `getf`, `ldb`, `mask-field` or `values` is expanded where it
    stands (`%eval-stores-through`, 2027-01-01), carried where the data has one (`Stores.inner`): +674 B raw / +362 gzip -9 in
    `(eval (list 'setf '(getf (the list *l*) :z) 6))`, which was `The variable LIST is unbound`.
  - **Trap: `fboundp` or `fdefinition` of a variable in a library definition** makes `RuntimeFunctionNames` give every
    `%setf-` function a registry row and generate every structure writer. The finder spells
    `(fboundp (%setf-function-symbol op))`, whose value `RuntimeFunctionNames.SYMBOL_VALUED` knows for a symbol; no
    operator is named so (`OperatorFunctions.namesNoOperator`), so it brings no function for the operators either.
  - **A local `(setf NAME)` function** (`flet`/`labels` of the form, 2026-12-28, agrees with SBCL 2.2.9; ci-spec
    `eval-expands-the-built-in-macros`): the rows key it in `%eval-functions` by `%setf-NAME` (`%eval-local-key`, the
    symbol an eval'd `defun` binds), and `%eval-local-setf-form` (`_store`) and `%eval-function-named-in` (`function`)
    look there first; a local reader alone stores through the global function. Carried only where the data binds one
    (`EvalMacroRows.Needs.localSetf`, also readers of forms): the five Workers and `eval-defun-then-call` are
    byte-identical, `(print (eval (read)))` 687,552 -> 688,311 raw / 237,837 -> 238,120 `gzip -9`.
- **The places of other places** (2026-12-27, same case): `values`, `ldb`, `mask-field`, `subseq`, `(apply #'aref ...)`,
  `fill-pointer`, `find-class`, `compiler-macro-function`, `class-name`, `documentation` and an array of any rank are place
  rows carried only where a form stores in one (`EvalMacroRows.STORED_PLACES`): spelling `subseq` is no reason. A place whose
  arguments hold a place, or a function that is none, is taken apart by the `NESTED_STAND_INS` of `%eval-once-place`, and
  an `aref` of a rank other than 1 and 2 stored by `RANK_STAND_INS`; both replace a definition under its name, so a
  program without them keeps its bytes. A `(values ...)` place is asked of `%eval-ordered-store` ahead of the arm, which
  drops all but the first value.
- Cost of these two and of the judged shapes ("Argument counts"), wasm raw / gzip -9 (2026-12-27): a program that reads a
  form of unseen text 678,591 -> 684,669 / 237,067 -> 238,813, `eval-expands-the-built-in-macros` as it was 456,056 ->
  458,602 / 168,217 -> 169,645; 53 of 57 ci-spec programs that evaluate forms are the same bytes, and no Worker is larger
  (`hello-clack` 340,914, `httpbin-clack` 343,959, `hello-ningle` 711,159, `httpbin` 72,593, `hello` 1,527).
- **A setf expander an eval'd form defines** (2026-12-25, agrees with SBCL 2.2.9; ANSI `defsetf.7a`,
  `define-setf-expander.6`/`.7`; ci-spec `eval-expands-the-built-in-macros`). `%eval-setf-expanders%` maps the accessor
  to a function answering the form that stores a value form in a place, the arguments bound ahead of the value.
  `%eval-ordered-store` asks it for each place of a `setf` that no local function or macro of the name shadows, ahead of
  the place's macro expansion; the other storing rows expand to a `setf`. `CompiledAheadForms.writtenAccessors` leaves a
  literal form that uses such an accessor to `_eval`. `%eval-setf-expanders%` maps the accessor to the raw expander
  (a function of `(place env)` answering the five values; `defsetf` expands to one). `%eval-place-values` answers the five
  values of any place, one that goes back through another around the other's. The updating rows (`%eval-step-place`,
  `%eval-row-%modify`, `push`, `pop`, `pushnew`, `remf`, `rotatef`, `shiftf`) build on `%eval-update-place` /
  `%eval-update-places`, and `psetf` is a row of its own: where a form can store through an expander
  `EvalMacroRows.EXPANDER_STAND_INS` puts versions over the five values under those names, so no other program carries
  them. ci-spec
  `eval-expands-the-built-in-macros`. Cost, for a program carrying either row: one that reads forms 784,456 -> 788,919 B wasm raw,
  234,697 -> 235,666 gzip -9 (JVM +7.9 KB of 1.58 MB); the five Workers are the same bytes.
- **A place of the program** (2027-01-01, agrees with SBCL 2.2.9; ci-spec
  `a-symbol-macro-naming-a-user-setf-place-writes-through-its-expander`, `user-setf-expander-and-defsetf`;
  `EvalReferencesTest#aMacroOfTheProgramIsCarriedWhenAFormSpellsItOrIsReadAtRunTime`). The program's `define-symbol-macro`,
  `defsetf` and `define-setf-expander` serve the forms it evaluates, under the condition its macros do: the data names the
  place, or a form is read at run time. Before, a store in one was lost or `The function (SETF DA) is undefined`.
  - The macro walk consumes each definition and, where the compile asks for the rows, leaves `(%place-definition n)` in its
    position. `EvalReferences.placed`, right after the walk, puts the run-time registration there
    (`%eval-define-symbol-macro`, `%eval-define-setf-expander`) or nothing. **The question is asked of the EXPANDED program**:
    a macro puts names into quoted data. One place's expansion or expander can name another, so it is asked to a fixpoint, and
    a registration's forms are walked only then, in the package of the mark: a program that evaluates nothing of the kind is the
    same bytes. `--no-gc` loses its marks there too.
  - Below the top level (a `let`, a function) a definition becomes the registration where it stands, by the name alone
    (`EvaluatedNames.canName`): what it closes over is there.
  - The expander is a closure as a carried macro's is (`MacroRow.setfExpander`: `&whole`, `&environment`, patterns).
    `get-setf-expansion` is `%eval-setf-expansion` in a program one of whose expanders calls it
    (`LispPreludeLibrary.Variant.expandsPlaces`).
  - **`(%eval-where FLAG then else)`** in `eval-macros.lisp` is one of its two forms in a program's table
    (`EvalMacroRows.Table`): a shared helper takes an arm for a few programs without a copy of it.
  - Measured over 1,280 generated forms of such places (place x operator x compiled, in a literal and in a run-time form):
    the JVM and P1 answered 1,833 of 3,840 otherwise than SBCL, now 280, 4 of them in a run-time form (a `rotatef` over a local
    function's place reads in another order), and the interpreter 1,416, now 414: the stores of an unchanged list
    ([argument-evaluation-order.md](argument-evaluation-order.md)).
  - Cost, wasm at `--optimize=size`, raw / gzip -9: a run-time `setf` of a symbol macro of the program 80,832 / 41,964 ->
    81,339 / 42,220; of a `defsetf` place 80,986 / 42,082 -> 84,808 / 43,815; `(print (eval (read)))` 313,355 / 169,444 ->
    313,870 / 169,809, with one of each in the program 314,373 / 170,186. A literal `(eval '(setf gs 9))` is compiled ahead:
    77,944 / 40,208 -> 1,037 / 692. The size-report rows and the 221 compiles of the examples at
    that level: the same bytes.
  - **Trap: a parameter of a row named like a prelude entry brings the entry.** `read` of the updating rows' builder brought the
    reader: `(eval (list 'incf '*x*))` was 126,211 / 63,273 and is 79,337 / 40,881. Name it otherwise (`access`, `storing`).
- **Restarts** (2026-11-05, ci-spec `eval-establishes-restarts`, agrees with SBCL 2.2.9 but for printing a restart object:
  on every backend it prints the record, SBCL its report). `%eval-restart-case` pushes the records the compile-time
  expansion writes, names computed, through an empty `restart-bind`: its save and restore, and what opens restart mode.
  Where the program or a row uses the restart system, `EvalMacroRows.select` takes `%eval-correctable-NAME` for the row
  of `ccase`, `ctypecase`, `check-type` and `assert` (2026-12-24: 378,269 -> 381,104 B wasm, gzip 98,596 -> 99,391, for
  an eval'd `ccase` under `handler-bind`).
- **Left out:** `pprint-logical-block` and the definers; the doc page lists them.
- **The interpreter's `eval` answers what `_eval` does** (2026-11-05, `LispEvaluator.evalDatum`; SBCL 2.2.9's answers). The
  form's tail is a tail (`spillEscapingMvProducers`): `(multiple-value-list (eval '(gethash 1 h)))` was `(5)`. And an `eval-when`
  met while it runs, which is at no top level, runs only for `:execute` or `eval` (`expandEvalWhen`, `%eval-row-eval-when`), while
  a file it loads has top-level forms again ([declarations-type-checks.md](declarations-type-checks.md), "An eval-when's position").
- **A form's call of a value producer gets both values** (same day): `designatedValueProducers` answers all of them where
  `runsFormsAtRunTime`, since the form's call reaches the wrapper. `(eval '(read-line s))` was `("hi")` for `("hi" T)` on the
  compile paths, and `read-from-string`, `intern` and `array-displacement` the same. It pays only in a program with the channel.

## What a form can reach (`compiler/EvalReferences`)

The registry answers the catalog wrappers and the program's own functions; the reference-gated wrappers
(`BuiltinFunctionWrappers.REFERENCE_GATED_FUNCTIONS`, `COMPLEX_GATED_FUNCTIONS`: `typep`, `subtypep`,
`coerce`, `aref`, `format`, `error`, `sqrt` ...) and the standard variables exist only where the program
names them, and a form's data names nothing to a gate. Rather than teach each gate about eval, the pass
adds at the program's head what every gate already counts, as forms that run nothing: `(function op)` and a
quoted list of variable names. It runs right after user-macro expansion, before any splice, because a
wrapper's body reaches the prelude (placed after the pruner, `#'format` called an undefined `%print-cased`).

- A program whose forms are its own data references the operators that data spells (gated operators, rows, its
  macros). Pinned standalone by ci-spec `eval-reaches-a-gated-operator-its-forms-spell`: the corpus program reads
  forms, so it would not show it.
- **Every symbol of the program's data spells one, wherever it stands, and every cell heads a call** (`Scan.datum`,
  as `FunctionDesignators` counts the data of a computed call): an element, the end of a pair, the tail of a list
  (`(cdr '(:add push 1 l))`), what a vector or a structure holds, in a `quote` or evaluating to itself. The head of a
  list alone was the rule while `push` and `pop` were arms; as rows, 22 of 65 shapes of such a program answered `The
  function PUSH is undefined` (`incf` always had). Two things keep that rule:
  - **A form handed to `eval` as it stands**: nothing takes it apart, so a symbol heading no list is a variable or a
    `loop`'s word (`do`). The arguments of an operator that is not `cl`'s are data all the same: a macro
    (`macrolet`, one defined when the program runs) can call what it is handed.
  - **A spliced system's data.** With every position, the list a macro helper of alexandria searches (`'(error
    cerror)`) put `#'cerror` in every program loading clack. Residual: a macro a library's own `eval` takes out of
    another position is not carried.
  Cost: a program whose data spells nothing more is byte-identical (the 1,431 ci-spec cases one by one, the clack,
  ningle and postgres examples). `eval` inside a list or a vector of the data evaluates where the program calls a
  computed designator (`turnsDataIntoCalls`). A `coerce` evaluates only where its type can be `function`.
- **`(%setf 'accessor argument... value)` in the data is scanned as the `setf` it folds to** (`Scan.namedStore`): the
  place rows and the stores' gates look for `setf`, and without it a place no other form named stored nothing.
- **What `uiop` evaluates counts as what `eval` does** (`evaluatesByUiop`): the library is spliced behind the pass,
  which sees the program's call alone. `eval-input`, `eval-thunk`, `standard-eval-thunk`, `load-from-string`, `load*`:
  a literal text or a quoted form is the program's data, a `lambda` or `#'` is called, anything else reads.
  `ensure-function`, `call-function(s)`: a computed designator is mostly a name, so it runs the program's data only.
  `find-symbol*` and `intern*` of a literal or a keyword name it, of anything else any name.
- `make-hash-table` is one of them although its wrapper comes with any hash operator: the wrapper makes
  the table a form's `:test` asks for (`eql` with none) only beside the helper its reference selects
  (`.kb/hash-tables.md`, "The four tests").
- A program that can evaluate what it reads or builds at run time (`load`, or `eval` beside `read`,
  `read-from-string` or a `RuntimeNameProducers` symbol builder) references all of them, `compile` and
  `find-class`, and names in quoted data every standard variable (`PackageRegistry.standardVariableNames`) and every
  standard function the prelude defines (`LispPreludeLibrary.standardFunctions`) but those of
  `NOT_REFERENCED_FOR_READ_FORMS`; an ASDF system's forms do not count for this, so a library's feature probe does not
  grow every program using it. Pinned standalone by `eval-reaches-every-standard-name-from-a-form-read-at-run-time`.
  The printer's `CurrentPackageScan` takes `*package*` among them for a package made current.
- **Text the program holds is its data, not such a form** (`Scan.held`, 2026-12-24). A `(read-from-string "literal")`
  in code position with no keyword argument names the tokens of the literal, and an `intern`, `find-symbol` or
  `make-symbol` of a literal that name (`RuntimeNameProducers.anySymbolBuilderOfUnseenName`); where every reader and
  builder of the program's own forms is one of those, the names count as spelled data: rows, gated operators, the
  macros of the program (by member name, any package), and a quoted list at the head of what no other gate would
  see (library functions, standard variables, condition classes), `NOT_REFERENCED_FOR_READ_FORMS` included when
  spelled. A token is cut at whitespace, parentheses, quotes, comma and semicolon, upper-cased (every readtable
  case folds a standard name to it), and counted whole, without its package, and after a `#` and its character.
  **What keeps the program a reader of anything**: `read`, `load`, the operator as a value or in quoted data, a
  computed string, a keyword argument (`:start` cuts a token), a backslash outside `#\` or a `|` in the text, a
  `~/` (a control string names a function), a held name that reads, builds or walks a package
  (`TAKES_UNSEEN_TEXT`, a `loop` beside a symbols word), and any mention of a function that changes how text is
  cut (`CHANGES_SYNTAX`). Trap: a constant text holding `read-from-string` (a nested read) is one of them, so the
  pin of this path names none. How its symbols print is the printer's to find (`.kb/pretty-printer.md`, "A name a
  string literal spells"). Pinned by `EvalReferencesTest#aFormReadFromTextTheProgramHoldsNamesWhatTheTextSpells`
  and standalone `eval-names-what-the-text-the-program-holds-spells`.
- **`compile` and `find-class` have no wrapper a gate holds**: the reference is what injects their runtime, so the
  program's own data spelling one references it beside its own `eval` (`INJECTED_BY_REFERENCE`; a spliced system's
  data does not); before,
  `(eval '(find-class 'integer))` was an undefined function. The situations of a quoted `eval-when` are no call
  (`(compile load eval)` referenced `#'compile`, and `#'load` keeps every library definition).
- **What `Scan` counts as evaluating and reading** (2026-12-24, `EvalReferencesTest`): a quoted `eval` standing
  alone is the function a `funcall` or a `symbol-function` is handed, so it evaluates as a call does (before,
  `(funcall 'eval '(incf x))` carried no row, and `push` and `pop` are rows); `read-preserving-whitespace` and
  `read-delimited-list` read as `read` does (`READERS`), and so does one standing in quoted data
  (`(eval '(eval (read-from-string s)))`: `Scan.list` sets `reads`). `eval` reached by a string beside a
  reader (`(funcall (intern "EVAL") (read))`) counts as evaluating: `stringNamed` holding `EVAL` sets
  `evaluates`, so `readForms` turns on like a direct `eval` (2026-12-30; ci-spec
  `eval-runs-what-a-quoted-reader-or-a-string-named-eval-reads`).
- **An argument tail needs a reference too** (`BuiltinFunctionWrappers.WIDENED_BY_REFERENCE`: `make-array`,
  `write-to-string`, `read-from-string`, `read-line`): the value of each takes what follows its first argument only
  beside a helper `(function op)` selects, so a quoted call passing more references it (`Scan.widened`), and read forms
  reference all four. Without it `(eval '(make-array 3 :element-type 'bit))` answers a general vector.
- **A computed call reaches the same names with no `eval`** (`(funcall (cdr (assoc k *ops*)) ...)`), and
  the same references are owed. In front of the splices `FunctionDesignators.referenceForSplices` names
  what a helper completes: `make-hash-table` and `format` (to a fill-pointer string) in any program that
  `turnsDataIntoCalls`, the four widened ones only where such a call can pass a second argument. Behind
  them `dataCalledNames` names the gated wrappers and the producers of a second value (`gethash`,
  `intern`, ...). Data is what a `quote` holds and a self-evaluating vector or structure: list elements,
  a dotted end, vector elements, slots (`LispTrees.anyDatumNode`). Each was wrong alone before: the
  arguments behind the first dropped, an `equal` table, a trap in `sqrt`, `mapcar` answering nil on WASM.
  Pinned standalone by ci-spec `a-built-in-only-quoted-data-names-answers-a-call`.
- A stream operator a form names dispatches to a Gray instance: `GrayStreamsLibrary` reads the same data
  (`.kb/gray-streams.md`, "Function values").
- **Read forms name any condition class**: the marker `%read-condition-names` has `%make-condition-runtime` hold every
  class, one construction each, and `%error-runtime` / `%signal-runtime` construct through it what they have no arm for
  (`runtimeSignalDefuns`, `constructs`); `warn` has the three classes it takes among its own arms.
- A program that can turn a string into a name (`RuntimeNameProducers`: a data evaluator or a symbol
  builder) references the GATED built-ins its strings spell (`EvalReferences.STRING_NAMED`: the operators
  above plus the hash-table and array groups): a string literal that is the name as `intern` takes it,
  case-exact, and each token, case folded, of a literal `read-from-string`'s text. Ungated built-ins need
  nothing: the registry probes read string spellings (`DesignatorSpellings`). Case-exact because the
  early splices (`sockets.lisp`'s `"peek-char"` operation names) count as user forms: case folded, a
  clack component gained `#'peek-char` and four more read wrappers, +4.4 KB. A lowercase name read through
  a variable (`(read-from-string s)`) is not seen. Pinned by `EvalReferencesTest` and ci-spec standalone
  `a-gated-built-in-answers-a-name-a-string-spells`.
- Left out: the `rontolisp:` natives, which refuse the compile on the backends without them; `sleep` (on
  `--component` it switches the whole module to async mode) and `load` (`LibraryDefunPruner` bails on a
  surviving one, keeping every library definition) unless the program names them -- for `load` a call in its
  code is enough, since the pruner has bailed there (`Scan.namesLoad`); and `--no-gc`, which has
  no `_eval`.
- **Cost of reading forms** (2026-12-24, ci-spec `eval-and-symbol-value-read-the-binding`, wasm raw / gzip -9): 924,571 /
  255,184 -> 1,075,378 / 285,085, of it the argument tails +33.8 KB raw, the condition classes +15.1, the library
  functions +97.9, `compile` and `find-class` +4.0. The classes as arms of all three signal operators would be +51.5.
  Naming the rest of the library too would make 1,581,655 / 370,629; what is left out, each group alone: CLOS protocol
  +158 KB, calendar time +70, whole bit arrays +70, readtables +51, streams of streams +44, pathnames +39, changing a
  package +32, files +21, logical pathnames +20, pretty printer +10. A program that evaluates only its own data is
  byte-identical.
- **What a reader of anything carries, re-measured 2026-12-24** (wasm raw, at `377296086`;
  `a-run-time-read-interns-in-the-current-package`, 1,081,009 B, each lever off alone): the library functions -93,594, the argument tails -15,008, the condition
  classes -12,809, `compile` and `find-class` -3,915, the four together -128,493; the gated operators and the
  standard variables too -300,081 (780,928 left: `_eval`, every row, the reader, the printer). The library
  functions on `eval-and-symbol-value-read-the-binding` (code 848,766 -> 944,495): 242 function bodies 87,788 B and
  10,555 B in bodies that were there, of it the dispatch rows about 48 B a name (`_dispatch_spread` +6,122,
  `_dispatch_0`..`_4` +4,749). Largest bodies: `merge` 4,664, `boole` 3,763, `mismatch` 3,498, `read` 3,354 and
  `read-preserving-whitespace` 3,296 (one body twice), `rationalize` 3,416, `%parse-integer-runtime` 2,754,
  `%describe-object-default` 2,416, `type-of` 2,352, `integer-decode-float` 2,115, `float-sign` 1,886, the ten
  string comparisons 5,768 (579 each, each its own keyword parse), `nunion`/`nintersection`/`nset-difference` 2,303.
  No smaller table was made: the rows are a tenth of it, and no body shares enough to pay a prelude change.
- **Held text, measured 2026-12-24** (wasm raw / gzip -9, 57 ci-spec and example programs that carry `_eval`, the round's
  changes against `500744fea`): four of the six readers of anything hold all their text and are 57 to 76% smaller,
  `eval-and-symbol-value-read-the-binding` 985,993 / 258,578 -> 240,281 / 60,384 (JVM 1,484,286 -> 406,734 and three
  `Part` classes gone), `upcase-reader-mode-folds-runtime-read` 996,164 / 257,494 -> 235,832 / 61,365,
  `eval-signals-an-unbound-variable-and-an-undefined-function` 994,218 -> 426,111,
  `a-defun-the-program-replaces-by-name-answers-the-new-definition` 991,305 -> 403,881; the two that read a computed
  string or load a file carry what they did but for the rows below (+923 B). Same output on the four backends.
- Cost, measured 2026-11-05 on `(print (eval '(+ 1 2)))` (422,425 B JVM / 276,481 B P1) with one more name:
  `typep` +34 KB / +42 KB, `coerce` +42 / +49, `subtypep` +133 / +95, `aref` +131 / +113, `format` +105 / +81.
  A program that names none of them is unchanged.

## Gating

- **WASM has an `apply` tier below the full runtime** (`LispMacroExpander.needsApplyRuntime`, a wrapper
  of `APPLY_USING_FUNCTIONS` taken as `#'name`, or -- decided after Pass 2, `WasmDesignatorFlow.running`
  -- a compiled `_apply` call in a body the top level, the host or a name the registry answers reaches:
  the wrapper of a `mapcar` in quoted data, one `intern` builds, one a fold calls directly). A
  literal top-level target compiles to a direct call (`Wasm/JvmApplyCompiler`); a computed
  designator, literal `lambda`, `multiple-value-call`, an apply of a `flet`/`labels` name or an
  unknown literal target sets `usesApplyRuntime` (`buildApplyBody(usesEval)` without the
  `$fenv`/closure arms, the spread dispatcher, the `_lookup` registry).
  `eval`/`load`/`--dynamic`/`boundp`/`symbol-value`/`set`/`fboundp`/`fmakunbound`/
  `(setf (symbol-value ...))`/`(setf (symbol-function ...))` force the full runtime.
  `set`, `symbol-value` and `fboundp` count only where taken as a function -- called, `#'`,
  quoted, a place written (`compiler/FunctionNameUses`, on both backends): until 2026-11-20
  (k45) any mention did, so `eval/uri.lisp`'s parameter `set` put 54 KB of `_eval`,
  `_apply` and the spread dispatcher in every wasm program reaching `java.net.URI`.
- **JVM apply tier** (2026-09-19, `.todo/894`; before it, any `apply`/`multiple-value-call`
  forced the whole eval runtime): `usesApplyRuntime` = `usesEval` ||
  `needsApplyRuntime(program, applyGateWrappers)` (the WASM scan; a literal target naming a compiled
  function is a direct call in `JvmApplyCompiler`) || a reachable applying wrapper ||
  `GROUP_APPLY` forced. It emits `_apply` (`buildApply(ec, withEval=false)`: no `_fenv` arm, no
  interpreted-closure arm), the spread dispatcher `_invoke_v`, `_notFn`/`_arityChk` and `_lookup` --
  not `_eval`/`_store`/`_envLookup`, the `_genv`/`_fenv` fields, or a dispatcher per arity.
  `gateGroupFor("_apply")` is `GROUP_APPLY`, so a mispredicted apply site costs a re-run with the
  tier, never the interpreter. `(defun ap (f l) (apply f l))`: 48,251 -> 24,099 B of class.
- **Applying wrappers.** `BuiltinFunctionWrappers.APPLY_USING_FUNCTIONS` is injected exactly when
  the program can reach one (`referencesFunctionDesignator`, position-blind on purpose; a name
  read or built at run time), and that reference is what brings the tier in. **A computed
  funcall/apply target counts only beside a symbol constant spelling one of the names**
  (`BuiltinFunctionWrappers.spellsSymbolConstant`: quoted data at any depth, or `#'`): the registry
  answers only names the program loads as values. "Computed target" is
  `FunctionDesignators.turnsDataIntoCalls`: a designator any operator calls (`mapcar`, `sort`, a `:key`
  or `:test`), not only `funcall`'s. Counting every computed target put the eval
  runtime into every higher-order function -- even `(defun app (f x) (funcall f x))`
  -- and into every program carrying `%stream-target`, whose synonym arm funcalls a closure.
  **Trap: inject those bodies unconditionally and the class calls an undeclared `_apply`**; the
  post-compile self-check (`gateGroupFor`/`GateUnderpredicted`, `.kb/adjustable-arrays.md`) then
  forces the group on eval-free programs -- a far larger mirror than they need, once one
  top-level global makes the
  mirror real, when the group was still `GROUP_EVAL`. `GateUnderpredicted` stays as a backstop;
  the ARRAY gate had the same problem. Pinned by `JvmLispCompilerTest.
  aComputedFuncallTargetCarriesNoApplyOrEvalRuntime`,
  `aComputedTargetBesideAQuotedWrapperNameStillReachesTheWrapper`,
  `aRuntimeApplyGetsTheApplyTierNotTheInterpreter`,
  `anApplyOfALiteralCompiledTargetNeedsNoApplyRuntime`.
- **Name-registry gate.** JVM: `_lookup` when
  `usesEval || usesRuntimeFunctionDesignator || !indirectCallArities.isEmpty()` -- effectively always
  true, since injected wrapper bodies take the designator as a PARAMETER (measured:
  `(print (+ 1 2))` dispatches `__every_pred`, `__reduce_gfn` and a dozen more). Narrowing it wants
  demand-driven wrapper injection or the WASM scheme. WASM cannot afford an always-true clause
  (wit-import module bytes are pinned), so **both halves are recorded during EMISSION, not scanned
  off the source** (`(every f l)` becomes a Pass 2 `do` over `(funcall #pred elem)` that a source
  scan misses): whether a symbol can ARRIVE at a call is `WasmDesignatorFlow`'s
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A name keeps a wasm
  function only while a symbol can arrive at a call"), over the injected runtime too; whether a name
  can ANSWER is `Ctx.userSpelledLiterals` + `nameResolvable`, which leaves the injected runtime out
  (`Ctx.injectedRuntimeBody`, `Ctx.injectedRuntimeLambdas` carrying the mark into lambdas those
  bodies build).
- **A literal `boundp` never reaches the gate**: `compiler/CompileTimeBoundp` folds `(boundp 'name)`
  on both compile paths and in the CLI/playground before the tree-shaker; only `(boundp (intern ...))`
  opens it (`.kb/compile-time-boundp.md`). Nor does a literal probe of a tracked global
  (`.kb/dynamic-special-variables.md`, "Bound-ness of a special without a value"): the `boundp` arm is
  `LispMacroExpander.boundpReachesMirror` over the tracked set read before injection.

## Argument counts

**Invariant: a wrong argument count inside a compiled `eval` is the interpreter's `program-error`,
with its text, on both backends** (2026-09-26). Pinned by ci-spec
`eval-wrong-arity-signals-program-error`,
`eval-reports-a-wrong-argument-count-as-the-interpreter-does`,
`eval-checks-the-count-of-the-operators-it-used-to-inline`, `LispEvaluatorTest.theListAccessorsFuncallAndReduceReportAWrongArgumentCount`.

- **A registered function gets EVERY argument form evaluated** and `_apply` hands the list to the
  spread dispatcher, whose case guard (`_arityChk` / `_arity_chk`) judges the count and names the
  operator ([error-handling.md](error-handling.md), "A wrong argument COUNT"). The registry's
  arity used to be the number of forms `_eval` evaluated, padding with nil and dropping the
  surplus: `(car 1 2)` raised a type-error on `1`, `(cons 1)` answered `(1)`.
- **`= < > <= >= /=` have no arm of their own** (2026-09-27; removed `comparisonChain` /
  `emitComparisonChain`, `WasmEvalRuntimeBuilder.COMPARISON_OPERATORS`). The arm evaluated every
  argument and tested adjacent pairs (every pair for `/=`) through the wrapper's two-argument call.
  It was needed while the wrappers took `(a b &rest r)`: the registry path (the first bullet)
  would have reported their count instead of the interpreter's `(< 1 3 2)` => `T`. They take
  `(a &optional b &rest r)` since 2026-09-26 ([error-handling.md](error-handling.md), "A built-in's
  function VALUE"), so the registry path answers every count the chain used to: `a` is still a
  required parameter, so `(<)` reports `< expects at least 1 argument, got 0` through the same
  `_arityChk`/`_arity_chk` the registry's spread dispatcher always used, naming the operator from
  the wrapper's own arity metadata -- no separate shape or funcId tracking needed.
  `SELF_COUNTED_OPERATORS` is now just `eval`, which no wrapper backs. The change shrinks an
  eval-using program slightly on the JVM and wasm; a program without `eval` is
  unchanged.
- **`symbol-function` has no arm of its own** (2026-12-24): a form spelling it brings the reference-gated
  wrapper. The arm answered `(symbol-function 'car nil)` and nil for `(symbol-function 5)`, and
  `(symbol-function)` was a null dereference on the JVM and a trap on wasm. Each of 29 programs with
  `_eval` is 15 to 117 B of wasm smaller without it.
- **`push` and `pop` are rows over `%eval-with-places`** (2026-12-24, ci-spec `eval-expands-the-built-in-macros`),
  and `UPDATING_OPERATORS` hands them a macro place expanded. The arms evaluated the place's subforms once to
  read and again in `_store`: `(push 1 (aref v (setq i (+ i 1))))` stored one element further, and a `pop` of a
  place holding no list was nil. **The item of `push` and `pushnew` is bound around the place's arguments** (CLHS
  5.1.1.1: item first). Cost: a program with `_eval` that spells neither is 139 to 236 B of wasm smaller (21 of
  57, and the two clack Workers: `hello-clack` 533,024 -> 532,795, gzip 229,937 -> 229,895), one spelling `push`
  alone 209,213 -> 210,792 (gzip 51,980 -> 52,415; JVM 387,132 -> 390,257): the row, the place helpers and a
  dispatch it had none of; a reader of anything +434 B (both rows).
- **A macro or special form of a wrong count, and a store in no place** (`(push 1)`, `(pop)`, `(let)`, `(push 1 2)`) are
  the interpreter's `program-error`, no argument evaluated. `macro/MacroCallShapes` is the one table: the interpreter reads
  it (`wrongCountCall`), so do a compiled call (`BuiltinCallArity.wrongCountSignal`) and the generated dispatch, where
  each row takes its arguments through `%eval-counted` / `%eval-paired`; `_eval`'s own arms and a store in no place go
  to `%eval-malformed`. `quote`, `if` and `return` keep dropping a surplus, as on every backend. Carried only where
  a form of the program's data is malformed, one is built with a wrong count (`(list 'push x)`), or a form is read at run
  time (`EvalReferences.Scan.malformed`). The text of a literal `read-from-string` is read for its forms
  (`EvalMacroRows.heldForms`), and each is judged as one of the data -- also where a keyword argument or an
  escape keeps the text from being held (`holdTokens`; 2026-12-30, ci-spec `character-and-compile-of-a-name`). **Of a form the program's code builds only the count is
  judged** (`judgeBuilt`): its pieces are variables of that code, and `(list 'lambda args body)` would mark every macro
  writer. `(list 'setf x)` is the name of a function.
  - **So is a form of the right count with a place, a binding, a clause, a name, a lambda list, a declaration or a definition
    that is none** (2026-12-29, same case: `(pop 5)`, `(dolist (x) 1)`, `(cond ())`, `(let ((:k 1)) 1)`, `(block 5 1)`,
    `(lambda (x . y) x)`, `(flet ((5 () 1)) 1)`, `(eval-when 5 1)`, `(with-slots (5) x 1)`, `(with-output-to-string (s nil
    :none 1) 1)`). `MacroCallShapes.Pieces` says what each operator's are: the interpreter asks
    it where it expands the form or where an arm failed on it (`rawEvaluationFailure`), a row through the predicate of the
    kind (`%eval-shaped`), and the arms of `let`, `cond`, `setq`, `setf`, `lambda` and `defun` through one of
    `LispNames.EVAL_BINDINGS_P` ... `EVAL_DEFINED_NAME` before they evaluate a piece.
  - **Class**: a `program-error`, but
    - a `simple-error` for the name of a global definition (`Malformed name: X`), an entry of `with-slots` or
      `with-accessors`, the pieces of a `defsetf`, and nil or t among the symbols of a `progv`;
    - a `type-error` of `LIST` whose datum is the tail for dotted `case` keys, a dotted `declare` or `declaim` specifier, the
      slots or accessors and the places of an `assert`; one of `STRING` for a `formatter`.

    That is SBCL 2.2.9's, except for `cond`, `restart-case`, `restart-bind`, `define-symbol-macro`, a `handler-case` clause of
    two variables and a macro lambda list that is no list: they answer as their malformed neighbours do. A dotted list needs no
    test in `_eval`, which meets the tail (`MAPCAR: The value 2 is not of type LIST`), so it marks no program (`Problem.met`);
    the places of an `assert` it does not take apart and a `formatter`'s operand do.
  - A lambda list is variables, with lists past a keyword whose parameters have a default; a macro's holds patterns (nil among
    them, `(&optional () b)`) and can end in a variable. Not judged deeper: `_eval`'s `lambda` parses no keyword (documented),
    so `(lambda (&optional (5 1)) 1)` and `(lambda (&rest) 1)` are functions compiled, a `program-error` interpreted. Nor
    are a surplus init form (`(let ((x 1 2)) x)`), a situation `eval-when` does not know, and a `go` or `return-from` to nowhere
    (a `simple-error` everywhere).
  - **What names a function**: `_eval`'s `function` and `%eval-setf-name` take `(setf nil)` and `(setf t)` as names, undefined
    unless a local function binds them (`%eval-local-key`), and a string as none. The lookup of a name reads a string as it does
    a symbol (one type on both backends), so where it misses it asks `%eval-function-named` which it was.
  - Of 692 malformed forms, 43 differ among the backends (2026-12-29; a `:no-error` clause of more variables than values was
    the 44th to 2027-01-01): 32 definers `_eval` does not have and 11 keywords in the lambda list of its `lambda`.
  - Size of the names, lambda lists and declarations, wasm raw / gzip -9 (2026-12-29): `(print (eval (read)))` 676,349 /
    234,943 -> 677,457 / 234,928, ci-spec `eval-defun-then-call` 177,666 / 58,083 -> 176,896 / 57,801; the Workers and
    spring-di are the same bytes. `%eval-shaped` takes the predicate's answer: handing it the predicate (`#'`) costs more.
    Of the slots, options, situations, handlers and `defsetf`s: 677,457 / 234,928 -> 678,683 / 235,375, the case 176,881 /
    57,800, the rest again the same. **A `member` of unknown types is 113 B inline**, `find` a call: the options' predicate is 272
    -> 133 B by it.
  - **In code the user-macro walk replaces it by its signal** (`UserMacroExpander.malformedForm`, ahead of every pass that
    walks a form by its shape), so `(defun f () (when))` compiles with a warning and `f` signals, as in SBCL; a top-level
    `(defvar 5 1)` too, and a definition the walk evaluates or folds, wherever it stands (`(defmacro m (5) 1)`, `(defsetf 5 6)`;
    `malformedDefinition`, ahead of the replay of the ones below the top level). The walk
    runs in a program that holds one, code or data. A `function` of a wrong count or of no name and a `(setf x)` are the
    compilers' (`BuiltinCallArity.wrongCountSignal`): the walk meets the type specifier and the function name spelled so.
  - **Trap: a `%program-error` of a literal string in a library definition is a compile-time warning**
    (`compiled as a call-time program-error`) in every program carrying it: the text goes through a variable.
  - Cost of this and of the stores in order ("The built-in macros"), wasm raw / gzip -9 (2026-12-25): the five Workers
    and spring-di are the same bytes, and so are 245 of 249 artifacts of the ci-spec programs that evaluate forms. One
    that reads a form of unseen text: 781,802 -> 784,460 / 233,701 -> 234,695 (JVM +8.6 KB of 1.57 MB); a miscounted
    form in the data +1,414 B, a store whose order shows +2,515, one through a `the` +1,409, a `psetf` of places +769.
- **A dotted list evaluated as a form is a `type-error` of `LIST` whose datum is the tail, nothing evaluated**, reported as
  `Improper list in call position: FORM` (2026-12-28, the same ci-spec case, `LispEvaluatorTest.evalImproperCallFormSignalsError`).
  One class for every operator: SBCL 2.2.9 signals it for 194 of 265 such forms, and for 64 the `program-error` of the lambda
  list of its own macro (`(push . 1)`, `(return 1 . 2)`). Two exceptions: a package directive ([packages.md](packages.md)), and a
  macro of the program's, a `macrolet`'s or a run-time one, which takes a dotted call its lambda list matches (CLHS 3.4.4), in
  compiled code too.
  - `_eval` asks for the tail of a cons form before any arm (`%eval-tail`) and evaluates what `%eval-dotted` answers. Where a
    macro can take the form, the rows of the built-ins stand behind `(if (%eval-tail form) form ...)`: no row and no arm
    sees a dotted form.
  - Gate (`EvalReferences.Scan.holdsDotted`): a form is read at run time, or a dotted list of the data has a head that is an
    operator or a built-in function, or stands in a form evaluated where it stands and no form binds its head (a
    destructuring pattern), or calls a function or macro of the program's; `(cons 'f 1)` is one. No other program holds the
    test or the functions.
  - A dotted place signals the same condition, but the compiled report names what met the tail (`CDR: The value 1 is not of
    type LIST`): `storesOutOfOrder` answers true for one, so the rewriting for the ordered store signals and `_eval` holds no
    test of places.
  - In code the compilers refuse one with that text, a `quote`, a function body and a `setf` place among them
    (`JvmLispCompilerTest.compileImproperCallFormFails`). **Trap: `LispCons.rebuiltList` makes a proper list of a dotted
    original**, so a pass that walks a form by its elements leaves a dotted one as it is
    (`CrossLambdaExitLowering.transformSpecial`, `PackageResolver.resolveCaseKeys`): `(block nil 1 . 2)` compiled without its
    tail.
  - Size, raw / gzip -9: `(print (eval (read)))` 687,564 / 237,940 -> 687,553 / 238,097, ci-spec `eval-defun-then-call` 180,547
    / 58,706 -> 180,464 / 58,638; the Workers and spring-di are the same bytes. **Trap: `eq` of two values of unknown type is
    74 B inline where numbers and characters are boxed; `(and (consp a) (eq a b))` is a `ref.eq`.** `(cdr (last x))` is 100 B, a
    function calling itself on the cdr 26.
  - **A dotted call its macro's lambda list does not match is a `program-error`**: a macro takes the tail with `&rest` or a
    dotted lambda list, past its required parameters (`MacroRow.tailAfter`, `UserMacroRows.tailAfter`, `%eval-spread` around
    the arguments of a user row).
- **`apply` is a catalog wrapper** (`BuiltinFunctionWrappers.applyWrapper`, `(f a &rest r)`), so
  `eval` reaches it through the registry like any name and the report says `APPLY expects at least
  2 arguments`; it also made `#'apply` compile. It refuses a last argument that is no proper list
  with the interpreter's `APPLY: last argument must be a list`. `apply` was unknown inside `eval`
  before, which is why `(eval '(apply #'car '(1 2)))` answered nil.
- **An interpreted closure checks its count only without a lambda-list keyword** in its list: the
  runtime `lambda` binds such a list positionally (documented), so its parameter count is no
  count a call must match. The check is `_arityChk(argList, 2 * params)` in `_apply`'s closure
  arm; on wasm `_arity_chk` is in every module with `eval`, trapping where no `program-error`
  is thrown ([error-handling.md](error-handling.md), "Outside the report gate").
- **Every catalog wrapper takes its call position's keywords** (2026-09-26). `find` / `find-if` /
  `find-if-not`, `sort` and `make-list` were fixed-arity (`FIND expects 2 arguments, got 4` through
  `funcall` and inside `eval`); pinned by ci-spec `builtin-function-values-take-their-keywords`.
  - `find` family: a keyword-less call is the plain scan; a keyword call hands the keywords to the
    `position` wrapper of its kind and answers `(elt seq i)` -- one copy of the general keyword
    scan instead of three inlined arms in every program naming `#'find`.
  - `sort`: `(sort seq (if kw (lambda (x y) (funcall pred (funcall k x) (funcall k y))) pred))` --
    one sort site, and the shared merge sort is stable ([sort.md](sort.md)), so it answers the
    permutation of the call position's `stable-sort` decoration without inlining that expansion.
    The interpreter's `#'sort` routes a keyword call to its `stable-sort`.
  - `make-list`: `(make-list n :initial-element (getf kw :initial-element))`.
  - A trap found on the way: `expandSortWithKey` expanded `stable-sort` with arrays assumed, so the
    wrapper's keyword arm opened the JVM array runtime in EVERY program; it takes the backend's
    array gate now.
  - Cost (same method as below): the keyword arms add to an eval-using program, the `position`
    wrapper now travels with a `#'find` value, and the `apply` properness check
    ([error-handling.md](error-handling.md))
    adds to a `&rest`-forwarding `(apply #'list x r)` under `handler-case`.
    `(print (+ 1 2))` is unchanged.
- **Size** (2026-09-26): the `eval` arms add a little to an eval-using program, more under
  `handler-case`. A program without `eval` is unchanged.
- **The inline operators** (2026-09-26). An `_eval` arm handles only the call shape it is written
  for and hands any other to the generic application, whose registered wrapper reports the count
  naming the operator: `funcall` with no argument. **`list` and `+ - * /` have no arm** (2026-12-28; the wrappers
  take any count): the arithmetic arm answered `A` for `(+ 'a)`, whose type the wrapper checks, and called
  `_invoke_1` and `_invoke_2`, which with the rest of `_invoke_0` ... `_invoke_7` every evaluating class carried. Nothing in
  the JVM's evaluator calls a dispatcher of a fixed arity now, so a class has those its own calls ask for:
  `(print (eval (read)))` 1,471,475 -> 1,396,678 B of classes, 500 setf functions 541,445 -> 488,723.
  `mapcar`/`mapc`, `reduce`, `first` ... `tenth`, `rest` and `nth` have
  NO arm any more: the arms walked one list only (`(mapcar #'+ '(1 2) '(10 20))` answered
  `(1 2)`), took a `:from-end` for the initial value, dropped a surplus argument, and threw a
  NullPointerException on `(first nil)` / `(reduce #'+ nil)` (a trap on wasm). What that needed:
  - a `reduce` catalog wrapper (`BuiltinFunctionWrappers.reduceWrapper`, `(f seq &rest kw)` fed
    back into `expandReduce`), which also made `#'reduce` compile at all; the interpreter's own
    `REDUCE` function value evaluates a keyword call through the same expansion;
  - on the JVM, the `funcall` wrapper kept under `usesEval` (`wrapperExcludes` dropped it unless
    the program spelled `#'funcall`, so `(eval '(funcall))` answered nil);
  - `eval` counts itself -- `_arityChk` / `_arity_chk` with an operator no callee carries
    ([error-handling.md](error-handling.md), "Inside a compiled `eval`").
  The interpreter's `first` ... `tenth`, `rest` and `nth` expand only a call of their own shape
  (`LispEvaluator`, `properLength`), so any other count reaches the Java built-in and reports
  (`FIRST expects 1 argument, got 2`); the expansion used to drop the surplus, and `(nth 1)`
  indexed past the form. `(funcall)` is a `program-error` there too.
- **Every parameter count answers** (2026-09-26). The JVM `_lookup` filtered out functions of more
  than `MAX_CALLABLE_ARITY` (7) parameters -- a leftover of the per-arity `_apply`; `_apply` hands
  every list to the spread dispatcher now -- so `(eval '(f a1 ... a8))` answered nil and
  `(funcall 'f ...)` was an undefined function. On wasm a defun past 10 parameters is a rest-list
  defun that counts itself ([wasm-callable-arity.md](wasm-callable-arity.md)).
- **Size of the above** (2026-09-26, same method): `(print (eval '(+ 1 2)))` 319,302 -> 323,589 JVM,
  247,775 -> 250,901 wasm; under `handler-case` 428,184 -> 432,840 / 359,713 -> 364,156 -- the
  reduce wrapper's keyword expansion is most of it. `(print (+ 1 2))` unchanged (6,023 / 348); an
  11-parameter defun called directly, wasm 1,426 -> 2,284; `(print (mapcar #'- '(1 2)))` 23,931 ->
  24,118 JVM, 9,673 -> 2,880 wasm.

## Global mirroring

When `usesEval`, a `setq`/`defvar`/`defparameter`/`defconstant` of a name with a
global backing store (`compiler/GlobalVarCollector`) also calls
`_store(name, value, genv)` (`Jvm/WasmSetqCompiler.mirrorGlobal`). The other direction exists
since 2026-10-04 (`.todo/c89`): in a program that runs forms through eval, the runtime's
`setq`/`setf` (a row's too: `push`, `pop`, `incf`) of a variable no eval'd binding holds also store through the shared
accessor `%global-access` into the compiled global, and its variable lookup answers a SPECIAL
from the variable before trying the mirror (`.kb/dynamic-special-variables.md`, "One home"), so
the mirror is the value of the non-special globals and the `boundp` witness (but of a special
declared without a value, whose variable answers), never a special's value. Before, the mirror was write-through one-way: an eval'd `setq` stayed invisible to
compiled code, and a special read through eval answered the mirror's stale value. Since b78
(2026-10-02) the store mirrors WHEREVER it stands -- a defun/lambda body included --
so a runtime `boundp`/`symbol-value` sees what the body assigned; before, only a
top-level store mirrored and a probe of a lambda-assigned global read stale
forever. Only a name with a global backing store is mirrored
(`compiler/GlobalVarCollector`). A top-level LEXICAL is not: CL's `eval` resolves against the null
lexical environment, and expander temporaries (`__loop_acc0`, the `while` cursor, `__nrev_*`) are
symbols in no package. `mirrorsGlobal(name, ctx)` is a NAME test, not a scope test, because
`GlobalVarCollector` is deliberately scope-blind -- and a captured cell is never
mirrored: the value a closure body stores through it is lexical, not the global
default. `_store` is an `_envLookup` (linear alist walk), so
mirroring a loop variable costs one walk per assignment per iteration (7.1x JVM / 3.0x wasm-GC on
`loop ... sum` to 10^8; measured on a top-level loop, where only the mirror has
ever run -- a function body assigning a global in an eval-using program pays the
same per call since b78).

**The compiler's own channels are never mirrored** (`GlobalVarCollector.mirrorsIntoEval`,
asked by both `mirrorsGlobal`s): `%mv-spill` and the `%handler-clusters%` /
`%restart-clusters%` stacks. No eval'd form reads them (the runtime has no `values` /
`handler-bind` / `restart-case`; it calls compiled code, which reads the globals), and
`%mv-spill` is written by nearly every function return (`.kb/multiple-values.md`), so since
b78 every call of an eval-using program walked the whole alist, and on the ci-spec program
`_env_lookup` dominated the P1 leg's samples. Fixed 2026-10-05: the package walk no longer
scales with the mirrored globals, eval-using programs run several times faster on P1 and the
component and somewhat faster on the JVM.
Size: an eval-using program shrinks and no example output
grew; everything else in size-report, bench-report and examples is byte-identical (P1,
`--optimize=size`, component, JVM). Pinned by the mirror's own instruction, a call of
`_store`: `aTopLevelLexicalIsNotMirroredIntoTheEvalGlobalEnv` in `JvmLispCompilerTest` (a
defun answering `(values 1 2)` calls none, one assigning a global calls one) and
`WasmLispCompilerTest` (functions answering several values add no `_store` to the module;
the decision is codegen's, so P1 and the component share it). The wall-clock ratio pins it
replaced (`aPackageWalkCostsTheSameHoweverManyGlobalsEvalSees`) were removed 2026-10-23.
A user global assigned in a loop still pays the walk.

## Tests

- ci-spec `eval-and-compile-run-the-macros-of-the-program` (a `&whole`/`&key`/`&body` macro, a helper call, a loop of
  `eval`'d `deftest`s, a package-qualified macro, `compile`, `read-from-string`; macros defined at run time, macro places),
  `EvalReferencesTest`, `UserMacroExpanderTest#aDefmacroBelowTheTopLevelRunsOnlyWhereAnEvaluatedFormCanNameItsMacro`.
- `JvmLispCompilerTest.aProgramThatNeverMentionsEvalCarriesNoEvalRuntime`,
  `namingOneOfTheApplyingWrappersBringsTheEvalRuntimeBack`
- `WasmLispCompilerTest.onlyAnUnreadableDesignatorPullsInTheNameRegistry`,
  `WasmLispCompilerIntegrationTest.aComputedSymbolDesignatorResolvesForEveryOperatorThatCallsIt`
  (+ `--component` twin)
- `Jvm/WasmLispCompilerTest.aTopLevelLexicalIsNotMirroredIntoTheEvalGlobalEnv`
- `aSpecialReadByNameAnswersTheActiveBinding` on `LispEvaluatorTest` / `JvmLispCompilerTest` /
  `WasmLispCompilerIntegrationTest` (`SpecialReadByNameFixture`) and ci-spec
  `eval-and-symbol-value-read-the-binding` -- eval reads a special's binding, an eval'd `setq`
  reaches compiled code. **Only the front end gives a program its rows** (`EvalReferences`, in
  `CompileFrontend.expand`): in forms handed to a backend as read, a macro an eval'd form calls
  is an undefined function.
- `JvmLispCompilerTest.compileAndRunBoundpSeesAnAssignmentMadeInsideALambda`,
  `WasmLispCompilerIntegrationTest.boundpSeesAnAssignmentMadeInsideALambda` (+ `--component`
  twin), the `symbol-runtime-api` ci-spec case -- a runtime `boundp` of a
  lambda-assigned global answers what the body stored (b78).
