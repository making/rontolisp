# Adding a primitive: built-in function, macro, special form

The per-surface checklists `CLAUDE.md` refers to. Each step is load-bearing; the traps
in the built-in function list (step 3 and step 4) are the ones that compile clean and
fail silently at the call site.

## Adding a Built-in Function

1. `LispNames` constant + `PackageRegistry.CL_SYMBOLS` entry (else it is misclassified as a
   user symbol). An internal name (`%..`) goes into `CL_INTERNALS` where a lowering ahead of name
   resolution emits it, else into `ImplementationNames`: a `CL_INTERNALS` name reads bare in every
   package, so none has a symbol of its own by it unless it defines one (`.kb/packages.md`, "A package
   defining a name of `cl`'s implementation").
2. `Environment.createGlobal()`: `env.define("name", new LispFunction(...))` -> `LispEvaluatorTest`
3. `Jvm<Name>Compiler` + a case in `JvmExprCompiler.compileCons()` -> `JvmLispCompilerTest`.
   **A `rontolisp:`-package name does NOT go through that switch** -- it never reaches a
   `cl:` symbol there, since `compileConsLocated` dispatches every `rontolisp:` member
   through a SEPARATE qualified-name if-chain first (keyed on
   `PackageRegistry.splitQualified(sym.name())`; every existing `rontolisp:` primitive,
   e.g. `version`/`tcp-connect`/`bfloat16-bits`, is a case there). Adding a `rontolisp:`
   name's case to the `compileCons()` switch instead compiles clean and then silently
   falls through to "undefined function" at the call site -- it never gets a chance to
   match, since the qualified if-chain already returned.
4. `Wasm<Name>Compiler` + a case in `WasmExprCompiler.compileCons()` -> `WasmLispCompilerIntegrationTest`
   (`WasmEmitHelper.castI31GetS()` to unbox, `ref.i31` to re-box). The same split as
   step 3 applies here: `WasmExprCompiler.compileConsLocated` has its own
   `PackageRegistry.splitQualified`-keyed if-chain for `rontolisp:` members, separate
   from the `cl:`-symbol switch. On both backends that switch is sliced across
   `compileOperator1..5`: one switch over every operator had grown each `compileConsLocated`
   past HotSpot's 8,000-byte `HugeMethodLimit`, so it ran interpreted on every
   cons. Add a case to any slice with room; `HugeMethodTest`
   fails when one crosses the limit, and the answer is another slice, never an allow-list
   entry. A case that binds a variable, calls a function value or calls a compiled function by
   index tells `WasmDesignatorFlow` (`.kb/optimize-dead-code-elimination.md`, "A name keeps a wasm
   function only while a symbol can arrive at a call").
5. `BuiltinFunctionWrappers.WRAPPER_DEFS` entry so it works as a first-class value -- or, for a
   built-in the interpreter binds as a Java `LispFunction` and the compilers lower in call
   position, a `NativeCallShapes` row plus a `NATIVE_VALUE_FUNCTIONS` entry, which derives the
   value from the row (`.kb/lisp2-namespaces.md`, "A native built-in's function value").
   `StandardFunctionValueCompileTest` fails for a `cl` function with neither. One that answers
   several values says so twice: `LispFunction.passesValues` and
   `LispMacroExpander.passesMultipleValues` (`LispPreludeLibraryTest` compares them). A kernel
   lowered in place of a library's defun clears the channel itself (`settleKernelCall`;
   `.kb/multiple-values.md`, "A tail settles the channel").
6. A case in `src/test/resources/ci-spec.yaml` if it deserves end-to-end coverage.
7. Docs: a per-operator page under `reference/{functions,macros,special-forms}/` (H1 = name,
   signature, one runnable ```lisp example with a `; => value`), a `_catalog.yaml` entry, and
   a row in that package's function page (`reference/functions/<package>.md` -- `cl.md` for
   the standard package; see the category's `index_page` in `_catalog.yaml`).
8. If its trailing arguments are a BODY, an `am.ik.rontolisp.format.IndentRules` entry --
   without one `rontolisp format` lays the body out as a function call (`.kb/formatter.md`).
9. A built-in the Java library's lowering or a macro's expansion calls: `StartupBuiltins.SAME`,
   only when it reads its arguments and the heap and nothing of its host and answers on the
   interpreter what a `--no-wasi` module answers. Left out, a start-up that calls it is run by
   its module, not where it is compiled (`.kb/startup-image.md`, "The run") -- larger, never
   wrong. An internal one (`%..`) or one `java.lisp` names that is not `SAME`'s goes into
   `src/test/resources/startup-barred-builtins.txt`: `StartupImageTest` asks for one of the two.
   What it answers goes into `StartupFold`'s `BOOLEAN_RESULTS` or `DATA_RESULTS`: an operator the
   fold does not know hands out its arguments.

## Adding a Scheme builtin

A `SchemeBuiltins` entry (or constant, or a keyword in `SchemeLowering`) needs a reference
page in both trees: `doc/<lang>/scheme/reference/<slug>.md`, a `_catalog.yaml` entry under
the category of the R7RS library that really exports it, and a row in that library's table
page whose example the page checks with `; =>`. `SchemeReferenceTest` fails until all
three exist (`.kb/scheme-frontend.md`, "The reference").

## Adding a Prelude Function (pure Lisp over existing primitives)

When the operator is expressible in Lisp over primitives every backend already has
(`decode-float`, and `.todo/037` Slice C's `logcount`/`rationalize`/`integer-decode-float`),
a `LispPreludeLibrary.SOURCES` defun replaces steps 2-5 above entirely: one implementation
runs on the interpreter, the JVM and WASM-GC, is first-class for free (it IS a defun), and
`values` in its tail gives multiple values through the syntactic tier
(`.kb/multiple-values.md`) on every backend that carries them. The remaining checklist:
`LispNames` constant + `PackageRegistry.CL_FUNCTIONS` entry (a name that gains an
implementation moves OUT of `CL_EXPORTED_ONLY`, keeping the 978 externals pinned by
`PackageRegistryTest`), a `ci-spec.yaml` case, and the step-7 docs. No `Environment` entry,
no per-backend compiler, no wrapper entry.
- The prelude defun goes through the same compile pipeline, so a call it contains that a
  backend refuses (e.g. `rational` on `--no-gc`) refuses the caller too -- by reachability,
  only when called. What the scalar backend CAN share gets a `LispMacroExpander`
  lowering + a `NoGcWasmCompiler.expandMacro` case instead (Slice A pattern); what it
  cannot (multiple values, ratios) is refused there by omission or by an explicit case
  beside `RATIONAL`, like `rational` itself.
- On `--no-gc` a lowering goes through `NoGcWasmCompiler.expandMacro`, which expands a call
  once for every walk; one called past it needs fixed temporary names
  (`.kb/no-gc-scalar-wasm.md`).

## Adding a Macro

Macros expand into existing primitives at the AST level; `LispMacroExpander` is shared by the
evaluator and both compilers, so no per-compiler class is needed.

1. `LispMacroExpander.expand<Name>(LispCons)`, plus `LispNames` / `PackageRegistry.CL_SYMBOLS`.
2. `LispEvaluator` case answering the expansion (`builtinMacroExpansion(cons,
   LispMacroExpander::expand<Name>)`): in `rareOperatorExpansion`, or in `evalCons`'s own
   switch only when a loop body plausibly runs it (`.kb/interpreter-tail-calls.md`, "The
   operator table is three methods").
3. `Jvm`/`WasmExprCompiler` case -> `compileExpr(LispMacroExpander.expand<Name>(cons), ...)`.
   **Trap: the multiple-value passes read the tree ahead of the backends**, so a macro that passes its
   form's values on needs an arm in `LispMacroExpander.settleTail`, or is expanded ahead of every pass:
   `step` by the walk of the program's own macros, and where a program has none, which that walk leaves
   alone, by `LispMacroExpander.expandSteps`.
4. To pass it to `map`/`reduce`/`funcall`: register as a `LispFunction` in `Environment` AND
   add a `BuiltinFunctionWrappers` entry. Both -- omitting `Environment` causes
   `The function X is undefined` in interpreter / native-image mode.
5. A compiled `eval` knows it through a row of `eval-macros.lisp`, not through the expander
   (`.kb/eval-runtime.md`, "The built-in macros"); without one it signals `undefined-function`.

## Adding a Special Form

`LispEvaluator.evalConsRareOperator()` case (arguments arrive unevaluated; `evalCons` only for
a hot or tail-transparent form), plus
`Jvm/Wasm<Form>Compiler` wired into `Jvm/WasmExprCompiler.compileCons()`.

## Adding a spelling to a pass

A pass that rewrites an operator, or a question whether the program uses one, stands behind a
guard of the names its walk matches (`macro/SymbolCensus`). **Trap: a spelling added to the walk
and not to the guard is never met, silently**: it goes into both
([startup-image.md](startup-image.md), "The backend's read-only scans on threads").
