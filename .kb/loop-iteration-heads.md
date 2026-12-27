# `loop` iteration heads: what is assigned BEFORE vs AFTER the termination test

Shared expansion `LispMacroExpander.LoopExpander` (interpreter + all three compile dispatchers),
so everything here moves on all four backends at once. A loop a compiled `eval` runs is the same
parser ported to Lisp (`%eval-loop-*` in `macro/eval-macros.lisp`, `.kb/eval-runtime.md`): a change to
the clause order or a clause moves there too, and ci-spec `eval-runs-the-keyword-clauses-of-loop`
pins it. `head-k` =
`(if (not (or <clause k's end tests>)) (progn <clause k's assignments> t) nil)`, ANDed in SOURCE
order inside the `while`; a terminating clause short-circuits, so no later clause's assignments
run. Cursors step at the END of the body; heads only test them.

**A `for`/`with` variable's simple type** is `of-type TYPE`, `t`, `nil` or one of the standard type
symbols SBCL's loop universe takes (`LoopExpander.LOOP_SIMPLE_TYPES`, the same list in
`%eval-loop-skip-type`: `short-float`, `vector`, `hash-table` ...; `unsigned-byte` is no simple type
there either). CLHS 6.1.1.7 names `fixnum` and `float` only, and until 2026-11-07 that was all both
parsers took: petalisp's test suite (`for u short-float = ...`, a macro's expansion) stopped every
compile path at `loop: incomplete for clause`, while the interpreter, expanding it only when called,
loaded it. Pins: ci-spec `loop-macro-type-spec` and `eval-runs-the-keyword-clauses-of-loop`.
**The type-spec is not enforced as a declaration, a numeric `for`'s too**: as the variable's
declaration it is false in code other implementations run (`.kb/wasm-counted-loops.md`, "A counter
stepped beside the counted one": ironclad's `copy-to-buffer`), and a false declaration is a trap on
wasm. It DOES pick the zero value of a `with` variable with no init (or literal `= nil`) and of a
`sum`/`count` accumulator (`scalarZero`, mirrored by `%eval-loop-scalar-zero`; SBCL 2.2.9 probes
2026-12-27): integer kinds 0, float kinds 0.0 (rontolisp has one float), strings "", vectors #(),
bit vectors #*, characters #\x, other types nil; a destructuring type spec pairs structurally with
the pattern and a non-list one broadcasts. Type handling changes an expansion only when a type spec
is written.

**Invariant: an assignment nobody is supposed to observe must not happen.** Element variables
(`for x in`, destructuring `in`/`on ... by`, `for x across`) are assigned in the head AFTER their
own end test passed (`ForPiece.headSyncs`), never at end of body. A loop variable is ONE binding
stepped in place: at exit it holds the last element, which is what a body closure, `finally` and a
later clause's head see. Do NOT make it a fresh binding per iteration — `dolist` binds freshly,
`loop` steps one; both match SBCL.

- **Implicit list accumulators**: a loop whose tokens write a dotted list -- an improper cons
  literal anywhere (a quoted input list included) or a `cons`/`list*` call (`containsDottedConstruction`
  / `%eval-loop-dotted-construction-p`, `forwardLists`) -- grows EVERY implicit list accumulator
  forward through `nconc` (`append` copies its value with `copy-list`, `collect` nconcs a
  one-element list, `nconc` nconcs the value as is), so the dotted tail survives (SBCL 2.2.9:
  last dotted tail kept, a dotted earlier value's tail dropped by the next `nconc`; mixing
  `collect` with them stays in order; `append` copies, `nconc` shares). Any other loop keeps
  the reverse-cons + `nreverse` epilogue byte-identical: lack's append loops in hello-ningle
  grew with the tail cursor (+30 raw / +83 gzip) and with unconditional `nconc` (+53 gzip,
  raw -14) on 2026-12-27, so the switch is gated on the dotted source. A dotted list made
  outside the loop and passed through a variable is still reversed by the old path. `%eval-loop-*`
  mirrors the switch (`:forward`). Pins: ci-spec `loop-accumulators`,
  `eval-runs-the-keyword-clauses-of-loop`, `LispEvaluatorTest#evalLoopAccumulators`.
- Clauses that legitimately end at nil keep the end-of-body assignment (`ForPiece.postSteps`):
  `for c on LIST` without destructuring, `for k being the hash-key/hash-value` (a pattern there or in
  `using` is head-synced instead and keeps the last entry's parts, as on SBCL), and
  `for s being the [external-|present-]symbols of P` -- since 2026-10-31 a snapshot of what
  `do-symbols` / `do-external-symbols` (`%do-symbols-list`) or `with-package-iterator`'s
  `:internal :external` (`%package-iterator-entries`) enumerate, of `*package*` with no `of`/`in`
  (CLHS 6.1.2.1.7); it iterated nothing before.
  The compile paths splice those prelude helpers on `loopIteratesPackageSymbols`, whose
  `loopPackageWalks` reads the clause's words as the expansion does -- `:being :each :symbol` is the
  same clause, in an evaluated `loop` too (`EvalReferences.loopWords`). On the compile
  paths a package's INTERNAL symbols are not in the baked universe, so `present-symbols` (and
  `symbols`) miss them there, as `do-symbols` does. ci-spec
  `package-walks-list-the-car-cdr-compositions`, `loop-being-symbols` (properties only: what
  `cl-user` holds depends on what the program read before -- on SBCL the reader interns every
  symbol there). Until 2026-11-01 the compiled `%package-iterator-entries` tested `cl-user`'s
  inherited names by `find-symbol`'s PRIMARY value, so cl's `NIL` came back `:internal` --
  `cl-user`'s present symbols were `(NIL)`; it reads the status now.
- `for VAR = INIT [then STEP]` is a `bodyPrefix` record, assigned in the head.
- `parseRepeat` places its head at its OWN position in clause order, like `for`. **Trap**: from
  the trailing `endTests` bucket instead, a later clause runs one extra time on the exhausting pass.
- A `while`/`until` before any body clause is a head at its own position too:
  `(loop while s for x = (pop s) collect x)` tests before popping, `(1 2 3)` (SBCL; cl-markup's
  `map-group-if` relies on it). CLHS calls it nonconforming. Same trap as `repeat`: a bucket ANDed
  after every head pops the last element and drops it.
- Divergence: the outer `let*` binds an element variable to its first element (`guardedElt`), not
  nil, so a later clause's setup form can reference it; SBCL binds nil. Ours is the lenient superset.
- `parseForNumeric` splices literal step/limit in place (`isSelfEvaluatingNumber`), binding gensyms
  only for computed ones — that is what lets the wasm fused paths see the constant.
- `for VAR from A to B [by S]` = literal-bound `let*` + `while` against a literal + body ending in
  `(setq VAR (+ VAR S))`; `WasmCountedLoopCompiler` proves that sandwich into an unboxed `i64`
  counter (`.kb/wasm-counted-loops.md`); a computed limit's gensym is counted too where its
  binding directly follows the variable's (`compileOverBoundLimit`). **Trap**: moving the step
  out of the `while` body, re-hiding a literal behind a gensym, binding anything between the
  variable and its limit, or a second assignment silently stops it firing — never wrong, just
  slow; re-measure `counted-numeric-for` when touching `parseForNumeric`.

## The anaphoric `it`
`it` is a conditional's test value only as the WHOLE form of a `return` or accumulation clause
(CLHS 6.1.6), and only in the FIRST selectable clause after `when`/`if`/`unless`; an `and`-joined
later clause and the `else` branch see the lexical variable `it` (SBCL 2.2.9: `when x collect it
and collect it` is `(A Z B Z)` under `(let ((it 'z)) ...)`, `when x collect it else collect it`
is `(A Z)`); in a `do` form or a subform it is the variable `it` too. Both expanders resolve it
while parsing the clause: the Java `LoopExpander.clauseForm(anaphoric)` against a stack of
per-conditional stand-ins (the outer test is popped before `else`), and `eval-macros.lisp`'s
`%eval-loop-clause-form` against `:its` with the same first-clause-only flag. A conditional binds
its test variable only when a clause named it, so a loop without `it` expands as before. Pinned by
`LispEvaluatorTest#evalLoopAnaphoricItOutsideClUser`,
`WasmLispCompilerIntegrationTest#loopExtendedClausesCompileAndRun`, ci-spec
`loop-anaphoric-it-outside-cl-user`, `loop-anaphoric-it-and-loop-finish` and
`eval-runs-the-keyword-clauses-of-loop`.

## Refusals at expansion
**A variable bound twice in one loop is a `program-error` at expansion** (CLHS 6.1.1; SBCL
2.2.9 "Duplicated variable X", "in INTO clause" for `into`): `LoopExpander.loopVars` holds
every user-visible name bound by `for` (`in`/`on`/`across`/numeric/`=`/`being`, the `using`
companion included), `with` and `into`; a repeat throws `IllegalArgumentException`, which the
interpreter answers as a `program-error` (bare or through `macroexpand`) and the compile paths
refuse when compiling. Accumulating into the same `into` variable twice is one binding, not a
duplicate. A repeat inside one destructuring pattern is refused for `for` and `with` alike;
SBCL accepts `with (x . x)` (probed 2026-12-27). A valid loop expands byte-identically.
Pins: `LispEvaluatorTest#evalLoopDuplicateVariableIsProgramError`; ANSI `iteration` loop.2.14/.15,
.3.14/.15, .4.6-.8, .5.error.1-.4, .6.error.1-.5, .8.error.1/.2, .9.10/.11/.27/.28/.37/.38,
.10.9/.10/.37/.38/.57/.58/.85/.86.
**`always`/`never`/`thereis` beside an accumulation without `into`** is refused the same way in
either clause order (SBCL 2.2.9: "not permitted with anonymous collectors"); with `into` they
run (normal completion answers t for `always`/`never`, nil for `thereis`; an early exit answers
the exit value and skips `finally`). `LispEvaluatorTest#evalLoopThereisAlwaysNever`.

## Tests
`LispEvaluatorTest#evalLoopVariableKeepsLastValueAfterTermination`,
`#evalLoopRepeatAndWhileAreClauseOrdered`, `#evalLoopSequentialDriverStepping`; ci-spec
`loop-variable-after-termination`. Expectations were measured against SBCL 2.6.5 — measure new
forms there too.

## `(loop-finish)` (SBCL 2.6.5, all four backends agree)
**Invariant: `(loop-finish)` is a `return-from` of a gensym block (`LoopExpander.finishBlock`,
`%eval-loop-finish` in the port) wrapping `initially` + the `while`; the epilogue (accumulator
finish, `finally`, result) runs after it.** A bare `return` (the old inline epilogue) was captured
by any nil block around the call: `(block nil (loop-finish))` and `prog` returned the
`nreverse`d accumulator from that block and kept iterating (`(2 3 4 5)` for SBCL's `(1 2)`), and
`dolist`/`dotimes`/`do`/`lambda` were skipped, leaving an undefined function. The substitution
now descends everywhere but `quote` and a nested `loop` (which has its own). The block is made
only when a `(loop-finish)` is found, so a loop without one expands as before (40 loop-heavy
ci-spec programs byte-identical on JVM/wasm/component, 2026-12-06); a loop with a direct one is
smaller (8276 -> 8115 bytes wasm: the epilogue is no longer copied per call site). Positional
`while`/`until` keep the inline epilogue.

- **Trap: the compile paths expand `loop` inside the backends, after `CrossLambdaExitLowering`.**
  A `(loop-finish)` in a closure is no `return-from` yet when that pass runs, so the exit stayed
  inside the lambda (`(1 2 3 4 5)`, no warning). The pass now reads such a loop through its
  expansion (`LispMacroExpander.finishesLoopFromClosure`), as it does `pprint-logical-block`.
- `(loop-finish)` in `finally` is undefined behavior in SBCL and is left alone.
- Pins: ci-spec `loop-anaphoric-it-and-loop-finish` (positions, nil blocks, closures, nested
  loops, `initially`, `always`), `eval-runs-the-keyword-clauses-of-loop`;
  `LispEvaluatorTest#evalLoopFinish`; `WasmLispCompilerIntegrationTest#loopExtendedClausesCompileAndRun`.
