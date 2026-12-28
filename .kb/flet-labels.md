# `flet` / `labels` (local functions)

`LispMacroExpander.expandFletLabels` (CL_MACROS; no per-backend codegen). `flet` -> `let` of
lambdas; `labels` = letrec -- bind to nil, then `setq` each lambda, so
`FreeVarAnalyzer.findCapturedVars` boxes the vars and mutual recursion works on all four backends.

- `rewriteLocalCalls` (Lisp-2): only call position `(f ...)` -> `(funcall var ...)` and `#'f` ->
  `var`; a bare `f` stays a variable. Shape-awareness mirrors `UserMacroExpander.expandAll`.
  Nested definitions shadow: flet defs walked with the outer map, labels defs with the shadowed one.
- `loop` clauses are walked, but a list after `for`/`as`/`with`/`and`/`using`/`of-type`/`into`
  is data (`LispSymbol.isLoopDataKeyword`, shared with `UserMacroExpander`'s walk), so a
  destructuring pattern whose head names a local function or a macro stays a pattern (since
  2026-10-31; parenscript's `for (var p) = ...` beside its `(defmacro var ...)` compiled
  `var` as `defparameter`). ci-spec `loop-parallel-and-destructuring`.
- **Ordering trap: the improper-list test runs BEFORE the non-symbol-head test.** That branch
  rebuilds from `cons.toList()` and DROPS an improper tail. An improper list is never a call form.
- **A local no surviving reference names is dropped, binding and all** -- unconditional, every
  backend, reachability computed on the REWRITTEN forms. Needed because the labels lowering
  constructs every closure up front (`ConstantCaseArmPruner`, `.kb/library-defun-pruning.md`).
  Changes emitted bytes at every level.
- **Unique names** `__<op><counter>_<name>` (static `FLET_COUNTER`): fixed names miscompile a JVM
  let-init lambda capturing a same-named outer variable. Counter values differ between throwaway
  and compile expansions, so renumbering in a diff is not a behavior change; variation between JVM
  RUNS of one jar IS (`.kb/emitted-output-determinism.md`). Hence no ci-spec macroexpand case.
- Lambda lists desugared in the expansion via `LambdaLists.expand`. Duplicate def names and
  `PackageRegistry.specialOperatorNames()` are `IllegalArgumentException`; shadowing `list` is not.
- **`nil`, `t` and a keyword name local functions** (CLHS 11.1.2.1.2.1; ANSI `flet.45`-`.48`,
  `labels.22`/`.23`): `localFunctionKey` keys `LispNil`/`LispTrue` by their print names, a call head
  `(nil)`/`(t)` is rewritten like a symbol's, and `blockName` takes `t` on both sides. **Trap: a
  `cond` clause is no call** -- `rewriteLocalCalls` walks each clause's elements, so `(cond (t ...))`
  under an flet of `t` keeps its clause (before, any clause headed by a local's name became a
  `funcall`). Other clause-shaped operators (`handler-case`, `do`'s end clause) still read a clause
  headed by a local's name as a call.
- **`macrolet` of `nil` / `t`** (ANSI `macrolet.15`): `UserMacroExpander.macroletName` keys them
  `NIL` / `T` (the compile walk and the interpreter's `evalMacrolet`), and `constantHeadedMacroCall`
  reads a call `(nil ...)` as that macro's when one is active. A `case` clause `(t ...)` stays a
  clause. Pin: ci-spec `flet-and-labels-local-functions`.
- Wiring: `expandBuiltinMacro` + evaluator + Jvm/WasmExprCompiler + `NoGcWasmCompiler.expandMacro`
  + `FreeVarAnalyzer` (both walks) + a `UserMacroExpander.expandAll` case.
- **A `(setf place)` local** (`localFunctionKey`) is keyed `%setf-PLACE`, its block named `PLACE`. The compiled
  `eval`'s rows key one in `%eval-functions` the same way ([eval-runtime.md](eval-runtime.md)).
  `rewriteStore` turns a `(setf (place args) v)` naming it into `setfFunctionCall` with the
  writer's variable, so the order is the global one's. A place whose head is only a local READER keeps
  its head: it writes through the global `(setf place)`, as SBCL's does. Consumers: eclector's
  `set-standard-syntax-types`, pngload's `decode.lisp`. Pin: ci-spec `flet-and-labels-local-functions`.
  - **Behind the walk the call is a `funcall`, which no `setf` stores into, so the walk itself expands
    what stores into a local place** (`isLocalPlace`): a modify macro, a place around one (`getf`, `ldb`,
    `mask-field`, `the`, `values`), `(apply #'place ...)`, a `symbol-macrolet` or a `with-accessors`
    that names one.
  - **The place of `check-type`, `assert`, `ccase` or `ctypecase`**, which are expanded behind the walk: it
    leaves the store beside the place, `(%place (funcall f x) (lambda (value) store))`, where the place is marked,
    `(%place (f x))` (`rewriteStoredPlace`; [user-setf-places.md](user-setf-places.md)).
    `compiler/CorrectablePlaces` marks it in the program text, in restart mode, before any `flet` is
    expanded: `FreeVarAnalyzer` expands one on its own and does not know the mode. The interpreter marks
    the form it is about to expand in either mode, since the body may load the restart runtime and the
    expansion is memoized. A local reader alone has the restart too, and its store calls the global
    `(setf name)`, undefined or not, as in SBCL 2.2.9. Pin: ci-spec `correctable-operators-store-value-restart`.
  - A program without such a place keeps its bytes (2026-12-28: hello-clack, httpbin, hello-ningle, spring-di and
    the ci-spec corpus without the pinning case).
- **A list of variables headed by a local's name is no call** either: `multiple-value-bind`,
  `multiple-value-setq`, `with-slots`, `with-accessors`.
- **A call only a macro's expansion spells is rewritten too, on every backend.** The compile
  path expands user macros first. The interpreter's `flet`/`labels` arm does the same walk
  (`preExpandLocalMacros`) when the tree heads a form with a user macro, `macrolet` or an accessor
  that has a setf expander ([user-setf-places.md](user-setf-places.md)), and memoizes the expansion
  per site in `userMacroExpansions` (`expandedPerSite`, as `symbol-macrolet`), so the walk costs once
  and not per entry, which is why a recursive `flet` keeps the stack it had
  (`treeHasHead` stays iterative: cl-mustache). Until 2026-11-05 only a tree naming a `macrolet` was
  walked, and `(flet ((f ...)) (call-it f))` was `F is undefined` on the interpreter alone
  (fast-http's `skip-while`, eclector's `token-state-machine`). A macro in a dead branch of the
  body now expands at entry, as on the compile path; one defined by the body itself still expands
  when reached. Pin: ci-spec `flet-and-labels-local-functions`, `LispEvaluatorTest#evalFletBasic`.
- **A local function shadows a macro of its name in the walk too** (`LispEvaluator.shadowedMacros`,
  `UserMacroExpander.isMacroInWalk`; a compiler macro likewise): the body, and for `labels` the
  definitions, keep the call for the rewrite, an inner `macrolet` of the name shadows back, and a macro
  body runs without the set, in the null lexical environment. Without it `expandAll` expanded the
  macro: `(defmacro m ...) (flet ((m ...)) (m 1))` called the macro on JVM and both WASM until
  2026-11-05, and the interpreter's new walk would have joined them.
- **A declaration heading a `labels` body does not reach the functions** (CLHS): where a scope has to
  hold it (`SpecialDeclarations.hoisted`), the body is a `let` of its own behind the assignments.
  Pin: `SpecialBindingScopeFixture`.
- The block of a local function: [do-return-block.md](do-return-block.md), "A function's own block".
- `macrolet`/`symbol-macrolet` unimplemented (`.todo/034-local-function-definition.md`).
- **wasm-GC fusion rides this lowering**: `WasmLetCompiler` registers a `__FLET*` binding whose
  init lambda has plain params and a closed integer-tree body, substituted at
  `(funcall __FLETn_f ...)` sites (`.kb/wasm-int-fusion.md`). `labels` bindings never register.

## Tests
`LispMacroExpanderTest.labelsDropsALocalNoSurvivingReferenceNames`,
`.labelsKeepsALocalReferencedOnlyAsAValue`, `.aSelfRecursiveLabelsLocalNothingElseNamesIsDropped`,
`.fletDropsAnUnreferencedLocal`.
