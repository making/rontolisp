# Hot-path method size: HotSpot's HugeMethodLimit

**Invariant: no method that runs per evaluated form, or per indirect call, may exceed 8000
bytecodes.** `-XX:+DontCompileHugeMethods` is a HotSpot default and refuses to JIT any method past
`HugeMethodLimit`; it then runs interpreted for the process lifetime. **Nothing reports it** --
it shows only as a program several times slower than it should be. Rank the emitter's output with
`-Drontolisp.jvm.debug-method-sizes=true`. **Split rather than raise a constant.** Three ways to
cross it: a sequence WE EMIT PER SITE; a LIBRARY'S OWN function; a DISPATCH TABLE, which grows
with how much the program loads (the cliff comes from adding a LIBRARY, not editing the method).

## Interpreter
`LispEvaluator.evalCons`'s ~200-case `switch (sym.name())` outgrew the limit. Split
into `evalCons` + `evalConsRareOperator`, the latter answering a private `UNHANDLED` sentinel for
operators it does not claim (also the deliberate fall-throughs `read`, the `floor` family with a
divisor, `reduce`, `sort`). The tail-call loop (`.kb/interpreter-tail-calls.md`) grew `evalCons`
back toward the cliff, and by 2026-10-04 the arms no loop body runs had moved out of it
(`.kb/interpreter-tail-calls.md`, "The operator table is three methods"). The compiled
bodies' hook in its `call:` loop took it from 6,200 to 6,426 bytes (2026-11-06,
[interpreter-compiled-bodies.md](interpreter-compiled-bodies.md)).

## The Clojure lowering's value table
`ClojureLowering.valueOf` (a builtin named as a value, one string `switch` over every name with a
value form) crossed the limit at `8e37e4a0b`. The state verbs (atom, ref, agent, `ex-*`, struct,
thread bindings) and the filter verbs moved into `ClojureStateLowering.valueOf` and
`ClojureFilterLowering.valueOf`, chained from its `default` ahead of the core-macro check, the
precedence an explicit arm had: 5,618 + 1,408 + 909 bytes (2026-10-24). A new value arm goes
into the slice its call lowering lives in, not the hub.

## Dispatch tables (`_invoke_<arity>`, `_lookup`)
- `JvmRuntimeBuilder.buildDispatchMethods` emits one dispatcher per call arity; a variadic
  function matches every arity at or above its required count, so tables grow fast.
- `DISPATCH_SEGMENT_BUDGET` and `LOOKUP_SEGMENT_BUDGET` (`JvmEvalRuntimeBuilder`) are **6000**
  (set against the 64 KB class-file limit rather than the cliff); cases are id-sorted
  and split into segments under it -- the change worth the most.
- Within a segment a **binary search tree** over sorted funcIds (`emitDispatchTree`) replaces the
  linear chain; past one segment `_invoke_<arity>` becomes a router bisecting segment boundaries
  and tail-calling `_invoke_<arity>$<k>` (`emitSegmentRouter`).
- The value tails' copy `_vtcd<arity>` exists only beside a one-segment `_invoke_<arity>`, so it
  is under the budget by construction ([jvm-tail-bounce.md](jvm-tail-bounce.md)).
- A smaller cliff sits at C2's `FreqInlineSize` (325 bytes): a hot call site inlines a callee
  only under it, and a small program's dispatcher is often near it. The search-tree id and the
  funcval keep one-byte slots for that reason
  ([jvm-tail-bounce.md](jvm-tail-bounce.md), "the count as an argument"). A third is
  `InlineSmallCode` (2,500 B of machine code): a callee C2 compiled first and larger is not
  inlined whatever its bytecodes ([jvm-int-fusion.md](jvm-int-fusion.md), "What C2 still
  leaves").
- A `tableswitch`/`lookupswitch` is not used: the byte emitters would have had to measure a
  variable-length instruction whose padding depends on its absolute position. Since `MethodCode`
  stores records and the writer lays the code out, that obstacle is gone
  ([jvm-method-size-limits.md](jvm-method-size-limits.md), "Emission on `java.lang.classfile`"); a switch is untried.
- `_funName` (funcId -> name, behind `#<function NAME>`) uses the same partition, tree and
  router (`buildFunNameMethods`); it was one linear chain. A lookup is logarithmic.

## The body splitter (`_k$N` tail continuations)
`JvmBodyOutliner` drives every defun and lambda body from a QUEUE, so the whole TAIL SPINE (its
own forms plus the body of every trailing `let`/`progn`) is one flat sequence with a split point
between any two items. Past `CODE_BUDGET` (**6000**) the rest moves into a fresh
`private static _k$N`; the caller loads the live locals, `invokestatic`s it, and its value IS the
enclosing method's value.

- A split is taken only where every remaining item is in the method's TAIL. A CAPTURED variable
  travels as its `Object[1]` cell; an unboxed local (`.kb/jvm-int-fusion.md`) crosses boxed
  (`_ubRead`).
- Gates (scopes naming a position in THIS frame): non-empty operand stack, `blockTargets`,
  `unwindScopes` -- except a special `let`'s restore-only region, the one scope a spine body sits
  inside: its exception range covers the continuation CALL and no continuation can leave it
  lexically (`.kb/dynamic-special-variables.md`) -- `tagbodyScopes`, `spillScopes`, or a live set
  past `MAX_CONTINUATION_PARAMS` (**200**, under the JVM's 255 argument slots).
- A statement that never returns leaves no value, so its `PopValue` is the queue's first item with an
  empty stack: no split there (`readyToSplit`), or the continuation pops what is not there and the class
  fails verification (caveman2's body; `JvmLispCompilerTest#aFunctionBodyPastTheMethodSizeBudgetSplitsIntoTailContinuations`).
- **Nothing is spliced or reordered**, so a body under budget is byte-identical to the nested-loop
  emission this replaced. No split point inside **a branch**: a tail `cond` chain is ONE item.

## The branch cut (`compiler/AstOutliner`)
An oversized evaluated sub-form is rewritten, before `CrossLambdaExitLowering`, into
`(let ((__outlined_N (lambda () F))) (funcall __outlined_N))`; closure conversion, exit lowering
(`%nlx-throw`) and the backend then finish the job. It lives in `compiler/` because the WASM
chunker can adopt it.

- **A `let`-bound lambda, NOT `flet`**: `flet` gives its local a CL-mandated `block`, a
  `block`-wrapped body is ONE item, and `JvmBodyOutliner` would find nothing to cut inside.
- **The two splitters compose**: this cuts a BRANCH and cannot cut a run of statements;
  `JvmBodyOutliner` the reverse. A sequence buried in a branch arm is reachable by neither until
  the arm becomes a method. So a top-level `let`/`let*`/`progn` that nothing inside can be cut out
  of is made one piece whole (`Cutter.cutTopLevel`, 2026-11-06), and its run is the piece's tail
  spine: coalton's environment updates, one statement per definition in one `let`, stopped the
  library's JVM compile at `method _top$501: method code exceeds the JVM's 65535-byte limit:
  214749`. Pins `AstOutlinerTest#aTopLevelFormOfSmallPartsIsLeftWholeUnlessItIsARunOfStatements`,
  `JvmLispCompilerTest#aTopLevelFormOrAnInitializerPastTheMethodSizeLimitIsCut` (a 6000-statement
  `let`).
- **The budget is measured, not predicted**.
  `JvmLispCompiler.compile` reports an oversized defun through a `MethodTooLarge` signal and
  re-runs with that function's measured bytes-per-node ratio applied to a 6000-byte target; still
  over comes back at two thirds, down to a **2000-byte floor**. Rides the `GateUnderpredicted`
  retry loop, so a program with no oversized method is byte-identical.
- **A retry is asked for only when it compiles different forms** (`AstOutliner.Result.nextBudget`):
  each attempt is a whole compile -- expansion ~1.5-2.4 s, Pass 1-2 ~3-5 s on mito -- and the
  emitted size is a function of the forms. So the attempt that measures a function over the
  limit tries the next targets on the AST and asks for the first whose cut differs from the one
  it compiled; none, no retry. mito's `MitoE2eTest` probe confirmed the retry loop stops once no
  further cut differs, output byte-identical. `%condition-report-str` cut to the SAME two
  pieces at every target, which the old loop spent several attempts
  re-learning -- until the flat-`cond` cut below. **Only a DEFUN is
  reported** (a lambda's `_lambda_<funcId>` cannot be pointed back at a form), and
  `lack/util:find-package-or-load` answers `pieces=0` -- no branch to cut, stays marginally over.
- **The cuts are settled before the next whole attempt** (`JvmLispCompiler.settled`): the
  functions an attempt measured over the limit, and no others, are cut and compiled again in
  that attempt's contexts until each fits or has nothing left to cut, then the top level once.
  A retry a target was a whole compile per target: the Spring Boot tests of
  `examples/java/spring-boot-test` took 6, now 2; spring-di 3, now 2. **Invariant: the size
  settling measures is the one the next attempt would**, so the class files are what the
  attempts one by one gave. Where it might not be, that function's settling stops and the
  attempts go on as before: a program of fewer than 128 functions (`NARROW_NUMBERS`: a pushed
  number of one byte grows with what the pieces add), an exit across a lambda in a program that
  had none, a tail group that fits only by one of its two layouts, a name defined twice.
  `--progress=details` says a retry (`code too large for a method: again, ...`),
  `-Drontolisp.debug.outline=true` each size settled. Measured in
  [jvm-export.md](jvm-export.md), "The plugin's `test` goal". Pin
  `JvmLispCompilerTest#aFlatCondPastTheMethodSizeBudgetSplitsItsClauseList` (the retry's lines).
- **A flat `cond` has its clause LIST cut** (`Cutter.splitClauses`): once the clauses big enough
  to move (`MIN_CUT_NODES`) have moved, a `cond` still over budget becomes
  `(cond c1 .. ck (t <piece: (cond ck+1 .. cn)>))` -- the longest prefix that fits, the rest a
  piece cut the same way in turn; exact, the no-match nil included, and a clause is never split.
  The generated dispatches (`%condition-report-str`, `%cds-*`, `%typep-compound-runtime`) are
  this shape. On the example corpus only the
  clack/postgres/postmodern stacks and `jose-demo` change their `.class`, none their `.wasm`. Pin
  `JvmLispCompilerTest#aFlatCondPastTheMethodSizeBudgetSplitsItsClauseList`.
- **A flat `list` call has its argument list cut the same way** (`Cutter.splitArguments`,
  2026-11-06): `(list a1 .. ak ak+1 .. an)` is `(list* a1 .. ak <piece: (list ak+1 .. an)>)`,
  same order, a fresh list (`list*` compiles as one loop, `.kb/argument-evaluation-order.md`).
  `Cutter.cut` keys its replacements by `Child` identity: the record's hash walks the child's
  form, and a 50,000-argument `list` is one child. Only an argument that would fill half a run moves on its own first, so
  small arguments go a run per piece, not a closure each. The generated tables are this shape:
  `%gf-static-methods`' list of a generic's methods and a dispatcher's run-time entries, hundreds
  of 20-60-node arguments (fset's `compare`, 426 methods: a 77 KB lambda before).
- **A piece has a whole method's budget, wherever it was cut out** (`Cutter.methodBudget`,
  2026-12-31), and a nest is cut in place only while half a method is left. A chain of `if`s, each
  in the else arm of the one before, is so cut into runs of half a method. With what was left where
  it was cut out, each arm was a closure inside the one before: the chains of `%string`, `%equals`
  and `%hash` in the Spring Boot tests (1,764 arms the first) were 4,196 closures and are 46. The
  tests' run on the JVM, three in turn at load 54-95, the same output: 36-44 s, 110-118 CPU s, 1.5
  GB -> 15-19, 56-62, 1.1; their compile as long as before, the classes 74.16 -> 74.14 MB; spring-di
  the same output in the same time, 10.72 -> 10.70 MB. Pin
  `AstOutlinerTest#aFlatCondOrListOrAChainOfIfsIsCutIntoAChainOfRuns`.
  - **What is left over 8,000 bytes there costs the run nothing**: the three hold their
    `%obj-which`, a binary search of up to 1,764 runs of ranks that is one form (24, 20 and 20 KB,
    interpreted). With `-XX:-DontCompileHugeMethods` the tests' run is 13.2-14.0 s and 58-60 CPU s
    against 12.3-18.4 and 54-64, three in turn (load 47-70), so no table was made of it.
- **A `let`/`let*` binding's value is a cut position** (2026-11-06; only the body was): a piece
  called where the binding stands sees what the value would, the outer scope and, under `let*`,
  the bindings before it. A big binding value had nothing to cut, so the piece wrapping its `let`
  came out past the 64 KB cap, a lambda the retry cannot name (`method _lambda_N: method code
  exceeds the JVM's 65535-byte limit`): a protocol dispatcher's arm binds its run-time entries.
  Pin `AstOutlinerTest` (both shapes).
- Two pre-existing backend bugs this shape can hit: a captured `let` variable assigned inline in a
  sibling arm compiles to a raw store (WRONG ANSWER), and a method past 255 local slots emits a
  truncated index.

## Tail groups
A tail group's member method holds the code of every member it reaches
([jvm-self-tail-calls.md](jvm-self-tail-calls.md), "Mutual tail calls"), so it is laid out
that way only when the result stays within the limit, measured on the compiled bodies; past
it every member keeps its own method and its tail calls stay calls (`JvmTailGroup.finish`).

## The sequences we emit per site
One method per class, built on first use; the JIT inlines the static call.

- **`_hbGuard`** (`JvmHandlerCaseCompiler.guardLandingPad`): every `handler-bind` wrapped its body
  in a ~500-bytecode `%hb-guard` landing pad. It is `(Throwable)Throwable` and the site is
  `invokestatic; athrow`. Under RESTART MODE `restart-case` expands through `handler-bind`.
- **`_hcSynth`** (`JvmHandlerCaseCompiler.conditionSynthesizer`): the ~440-bytecode synthesis of a
  condition-less throw's instance, which every `handler-case` / `ignore-errors` landing emitted
  inline; `(Throwable)Object`, called by the landings and `_hbGuard` (`.kb/error-handling.md`, "A
  built-in error carries its CONDITION CLASS").
- **Type predicates** (`JvmEmitHelper.emitSharedCall`): `_pAtom`, `_pConsp`, `_pListp`, `_pStringp`
  (~90 bytecodes each), `_pEq`, `_pEql` (~45); a site is four bytes. The GENERATED dispatches
  (`%typep-runtime`, `%error-runtime`, `%mmi-*`) are 40-57-clause
  `cond`s of these -- all of them went under the cliff at once.
- **`_ql$N`** (`JvmQuoteCompiler`): a quoted list costs ~15 bytecodes a cell. Past
  `2 * QUOTE_CHUNK_BUDGET` the spine is cut into `QUOTE_CHUNK_BUDGET` (**2000**) estimated-byte
  chunks, each a `(Object)Object` builder taking the tail so far. Construction moves, it is not
  memoized.

Not covered: `Jvm/WasmExprCompiler.compileCons` (19-20 KB) and the two `compile` methods (10 KB)
run once per AST node at COMPILE time and stay over.

## Tests
- `HugeMethodTest`: every method of the main classes under 8,000 bytes but its run-once list
  (per-compile and class-initializer methods); a dispatcher crossing it is sliced, never listed.
- `LispEvaluatorHotMethodSizeTest`; `JvmLibraryMethodSizeTest` (ironclad compile, plus a
  clack/ningle case via `JvmSourceCompiler` gated on `RONTOLISP_NINGLE_E2E=1`). **Neither case
  allows a method by name**; only `_top$0` / `_top$1` / `<clinit>` are over.
- `JvmLispCompilerTest.aFunctionNameTablePastTheMethodSizeBudgetIsSegmented` (1000 nameable
  function values).
- `JvmLispCompilerTest.aBranchArmPastTheMethodSizeBudgetBecomesItsOwnMethod`,
  `.aFunctionBodyPastTheMethodSizeBudgetSplitsIntoTailContinuations`,
  `.aSplitFunctionBodyCarriesItsUnboxedLocalsAcross`,
  `.aGroupPastTheMethodSizeLimitKeepsAMethodPerMember`.
