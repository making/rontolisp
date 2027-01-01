# `symbol-macrolet` — one shared shadow-aware substitution, all four backends

`LispMacroExpander.expandSymbolMacrolet` lowers `(symbol-macrolet ((name expansion)...) body...)`
into a `progn` with every FREE reference replaced -- one walk (`substituteSymbolMacros`) shared by
the interpreter, the JVM and both WASM backends. **Do NOT add per-backend symbol-macro handling.**
Consumers: trivia `match`, dbi `driver.lisp`, mito `core/type.lisp`.

- **Shadow-aware**: every binder removes its names for its scope. `with-slots`/`with-accessors` run
  the same walk when they expand ([clos.md](clos.md)).
- **Data positions kept verbatim**: quote, declares, `#'name`, call heads, `case`/`typecase` keys,
  `go` tags, `block` names, `tagbody` atom tags, type tails, `eval-when` situations,
  `macrolet` definitions (closed over apart, below). `typecase` is walked structurally. Of a `defclass`,
  `define-condition`, `defstruct` or `defgeneric` the forms it evaluates are walked, and of an expander's
  definition (`defmacro`, `defsetf`, `deftype`, ...) its defaults and body
  ([defmacro-backquote.md](defmacro-backquote.md), "An expander sees every scope").
- **A spec list is no call**: `print-unreadable-object`'s `(object stream ...)` and the lock macros'
  `(mutex)` are expressions element by element, the head included -- a call's walk keeps a head, so
  `(with-slots (inner) w (print-unreadable-object (inner s) ...))` left `inner` unsubstituted. The
  macro-expansion walk (`UserMacroExpander.expandAllLocated`) reads the same shapes from `CallSiteWalk`,
  with the `(var form...)` ones (`with-open-file`, `do-symbols`, `with-hash-table-iterator`,
  `with-simple-restart`, `pprint-logical-block` ...), `with-slots`/`with-accessors` entries, `the`'s
  type and `handler-case`/`handler-bind` clauses as data: walked as calls, a variable named like a
  macro or a compiler macro expanded there (petalisp's `(print-unreadable-object (range stream))`,
  `range` having a compiler macro, became `(make-range 0 stream 1)`, 2026-11-07). Pin: ci-spec
  `macrolet-compiler-macro-restart-case`.
- **A local macro's definition sees the symbol macros around the `macrolet`** (CLHS):
  `UserMacroExpander.seeingSymbolMacros` wraps its body and its parameters' defaults in a
  `symbol-macrolet` of the names in the walk's scope, where it mentions one, or a macro of the program,
  whose expansion may; a parameter, one of a nested pattern too, shadows its name.
- `(setq name v)` whose substituted target is a cons becomes `setf`. `loop` and `prog`/`prog*` are
  expanded one step first (`expandLoop`/`expandProg`). Declarations directly in the body are
  DROPPED, but for what a scope has to hold (`SpecialDeclarations.hoisted`), which heads a `let`
  around the body; at top level (`expandTopLevelSymbolMacrolet`) it stays the `progn` the flattening
  splices.
- **User macros must expand BEFORE substitution**, and the walk has no macro table: every path runs
  `UserMacroExpander.expandAll` first. The interpreter's arm (`LispEvaluator.expandSymbolMacrolet`,
  from `rareOperatorExpansion`, out of `evalCons`'s hot table, `LispEvaluatorHotMethodSizeTest`) does
  it once per call site, in the memo of `expandUserMacro`, in the package the code was read in.
  A macrolet in the body so expands before the walk (a local macro's `'s` used to stay unbound).
  `with-slots`/`with-accessors` take the same arm (`expandSlotVariables`), so a macro in the body sees
  the slot name, not the substituted `(slot-value ...)`.
- **At top level the body's forms are top-level forms** (CLHS 3.2.3.1, 2026-11-05): the compile path
  substitutes in `UserMacroExpander`'s walk, so a definition in the body is a top-level definition and a
  macro in a later form reaches it; the interpreter runs the expansion through `evalAtTopLevel`
  ([declarations-type-checks.md](declarations-type-checks.md), "An eval-when's position").
- **No pass behind the macro walk sees a `symbol-macrolet`** (2027-01-01): `UserMacroExpander.emitted`
  leaves none (`LispMacroExpander.substituteSymbolMacrolets`), and `withoutSymbolMacrolets` is the first
  thing a backend does with a resolved program. Every scan of what a form assigns goes by the name in
  the place (`AssignedVariables`, `GlobalVarCollector`, `CompileTimeBoundp`, `TerminalDesignators`,
  `mayAssign`, ...), and a symbol macro is another name of its variable: `(let ((x 1)) (symbol-macrolet
  ((s x)) (setq s 2.5)) x)` left `x` a raw `i64` (a trap, or a stale operand), `boundp` of a global
  stored only so folded to NIL, a rebound `*terminal-io*` was missed (JVM too). **A new scan needs no
  arm for it; one that runs ahead of the walk substitutes first** (`UserMacroExpander.assignedNames`).
  17,052 generated functions (assignment form x spelling x initial value x how the variable is read):
  SBCL's answers on the JVM, P1 and the component, at every level. The size-report rows and the examples:
  the same bytes.
- Wiring: evaluator case, `rewriteLocalCalls`, `expandBuiltinMacro`. The arms in
  `Jvm/WasmExprCompiler`, `FreeVarAnalyzer` and `JvmTailGroup` see a malformed one alone.
- **A name that is a constant, a keyword or special, or that the body declares special, is a
  `program-error`** (CLHS), a `with-slots`/`with-accessors` variable too
  (`UserMacroExpander.refusedSymbolMacro`, for the interpreter's arm as well). A compiled `eval` asks it
  only where data can bind a special (`%eval-scoped-symbol-macrolet`). Trap: the walk is activated by
  what a program spells, so a slot variable of such a name activates it too (`bindsSlotToGlobal`); without
  a macro of its own the program used to read the slot. Not refused: a `define-symbol-macro` of such a
  name (SBCL refuses it).

## `macroexpand` through `&environment`

A macro reads a symbol macro with `(macroexpand 'name env)`; the answer is the object the binding
holds, because the idiom writes into it (3bz `state-machine`, `deflate.lisp:67`: `.current-state`
is never referenced, only stored into by one macro and read by a later one).

- `expandAll`'s scope: `LispEvaluator.symbolMacroScope()`, a thread-local table of what is in
  scope at the form it walks (the global table when it has not narrowed or extended it). The
  `SYMBOL_MACROLET` case extends it with the raw binding objects, for the binding forms too (SBCL
  expands them at the reference, `((s 2) (u (mx s)))` reads 2). `expandBinderOfSymbolMacroName`
  narrows it only for a form binding a name in it, so a program with no symbol macro takes the
  ordinary walk: same binders and scoping as `substituteSymbolMacros`, which rewrites instead.
- `&environment` is not a `let` around the body any more: `UserMacro.environment()`, bound by
  `expandMacroCall` (`environmentAt`). Nil when no symbol macro exists anywhere; otherwise a
  `LispJavaObject` over `SymbolMacroEnvironment`, which every other reader ignores. A macro body
  runs with no walk scope, the null lexical environment; `macroexpand`/`macro-function`'s expander
  given an environment hand it on to the macro they call.
- The null environment holds the globals only (SBCL's `(macroexpand 's)` under a local `s` is `S`).
  An interpreted call reached while running has no walk: `environmentAt(site)` drops the globals
  its `Environment` binds lexically.
- A macro with `&environment` under a walk scope skips both per-call-site memos (`expandsPerScope`):
  one cons a macro spliced twice is two scopes.
- `(macroexpand 'sym env)` is not folded when `env` is computed: `expandAll` walks the body of a
  helper a macro calls before the macro-time evaluator sees it. It stays a call, and the prelude
  defun answers the symbol at run time.
- Lite: `macrolet` macros stay a dynamic table, visible through a nil environment too; a
  `with-slots`/`with-accessors` name is not in the table (they expand after `expandAll` has walked
  past them); `get-setf-expansion` reads only the symbol macros of the environment; `JavaDeclarations`' pre-pass
  over a `java:` program expands macros with a nil environment.

## `define-symbol-macro` (global)

- Interpreter: `LispEvaluator.globalSymbolMacros` (written by `DEFINE-SYMBOL-MACRO` in
  `evalConsRareOperator`); `evalSymbolRef` consults it only after `env.lookupOrNull` is empty,
  `evalSetq` rewrites to `(setf expansion value)`. `symbol-value` does not see the name. A form that writes a place
  naming one is walked first (`withPlacesExpanded`, once per site; `setfExpansion` for `setf`; `expandForConsumer` for a
  multiple-value consumer): the operator's own expansion takes the name for a variable and ran the subforms behind it two or
  three times. In a
  `symbol-macrolet`, `with-slots` or `with-accessors` body it is replaced before the lexical names are
  (`withoutGlobalSymbolMacros`): its expansion may name one, which no environment holds.
- Compile paths: `UserMacroExpander.harvestSymbolMacros` runs per top-level form after `expandAll`,
  registers and REMOVES definitions reachable through `progn`/`eval-when`; `Session.emitted`
  substitutes each form emitted after that. Activated by `usesDefineSymbolMacro`. A form a compiled
  `eval` runs is data to all of this: a literal one that names a symbol macro is compiled ahead, and for a form
  known at run time the definition is handed to `_eval`'s own table
  ([eval-runtime.md](eval-runtime.md), "A place of the program").
- **The table holds RESOLVED names**, and the pass emits an untouched form in its original spelling.
  A form mentioning a symbol macro therefore emits its resolved spelling: until 2026-11-04 the
  substitution ran over the original one at the end of the pass, so a bare `SM` under
  `(in-package P)` missed `P::SM` and every binding's `(cffi:defcvar errno :int)` refused to compile
  (mmap's `check-posix`). The substitution comes before `requalifyShadowedClNames`: an expansion read
  in one package may land in a form of another that shadows a CL name in it.
- A definition's data stays verbatim, its expressions do not (2026-11-05, fset's `increment-atomic-series`
  in a `:initform`, `Cannot compile symbol`): a `defclass` or `define-condition` slot's `:initform`, a
  `:default-initargs` value, a `:report` that is a cons, and a `defstruct` slot's default.
  `CallSiteWalk` reads a `define-condition`'s slot list as `defclass`'s, so a slot
  named like a macro is no call (fset's `(map :initarg :map)`).
- The walk knows a form that holds an expression where a call's head would be: `assert`'s places, datum and
  arguments and `check-type`'s string (sento's `(assert ... (format t "~a" (name act:*self*)))`, `Cannot
  compile symbol`), a `with-lock-held`/`with-mutex` spec (lparallel's lock slot, `#:LOCK530 is unbound`).
- A non-top-level definition is refused with `must be a top-level form`
  (`nestedDefineSymbolMacro`); the interpreter just registers it. One that repeats the definition in
  force is its name instead (`withoutRepeatedSymbolMacros`): global-vars defines the symbol macro at top
  level, for the compiler, and again inside the `unless` that gives the variable its value. A
  `case`/`ecase`/`ccase` key
  spelling the name is data, not a definition (serapeum's `internal-definitions.lisp:411`, which
  stopped the compile paths until 2026-11-07).
- **Trap**: `expandAll`'s `SETF` case must expand a user setf place FIRST and walk the expansion, or
  a COMPILER MACRO on the accessor renames the place and the accessor-keyed
  `define-setf-expander` misses it (cffi's `mem-ref`). Consumer: `cffi:defcvar` (`.kb/cffi.md`).

## An expansion that is a user setf place (i97, 2026-11-07)
A setf expander of an operator comes before its macro (CLHS 5.1.2.7), so a symbol macro whose
expansion is a call of an operator with a user setf expander is that expander's place. Expanding the
binding first, as the walk did for every binding, made it the macro's expansion -- for anaphora's
`slet`, `(symbol-macrolet ((it (internal-symbol-macrolet ...))) (setf it ...))`, a `setf` of a
`symbol-macrolet` form (`setf does not support place: SYMBOL-MACROLET`, generic-cl's list
iterators, on all four). Now `expandAll`'s `SYMBOL_MACROLET` case leaves such bindings as written
(`bindsUserSetfPlace`), walks the body, substitutes there and walks what the body became, so the
`SETF` case meets the place; every other `symbol-macrolet` is substituted when its form is emitted.
The interpreter's arm takes the walk's answer as it is when the walk substituted.
`LispEvaluator.expandUserMacroPlaces` (the interpreter's `setf` of a macro place) stops at an
operator with a user setf expander for the same reason: `(setf (m ...) v)` itself failed there.
The forms that write such a place: [user-setf-places.md](user-setf-places.md).
ci-spec `a-symbol-macro-naming-a-user-setf-place-writes-through-its-expander`.

## Tests
`LispEvaluatorTest#evalSymbolMacrolet*`,
`#evalDefineSymbolMacroReadsAndWritesThroughTheExpansion`,
`JvmLispCompilerTest#compileAndRunSymbolMacrolet*` / `#compileAndRunDefineSymbolMacro`
(+ `…EmittedByUserMacro`), `WasmLispCompilerIntegrationTest#symbolMacroletForms` /
`#defineSymbolMacroForms`, `CffiSystemTest#defcvarReadsAndWritesARealCGlobal`, ci-spec
`symbol-macrolet-substitution-and-setf`, `define-symbol-macro-read-and-write`,
`macroexpand-environment-symbol-macros`, standalone `a-store-through-a-symbol-macro-is-one-of-its-variable`
(and `UserMacroExpanderTest#macroCallsInsideDefunBodiesAreExpanded`: none is left).
