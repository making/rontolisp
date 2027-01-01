# `do`/`return` and the `%block` non-local exit boundary

`do` is a macro (`LispMacroExpander.expandDo`) expanding to a `let`/`while` loop.
`do`/`dolist`/`dotimes` wrap their expansion in the internal `%block`
(`LispNames.BLOCK_INTERNAL`, `CL_INTERNALS`); `return` (`LispNames.RETURN`) exits to the
**nearest** enclosing `%block`. The runtime `_eval` interpreters know none of these forms.

## The loop an expansion runs for itself has no nil block

A form of the program inside one -- an argument in a binding, a literal `:test` or `:key`
lambda in the body -- may hold a `(return)`, which is the program's (SBCL). So an expansion
writes `LispMacroExpander.scanLoop`; one that answers from inside writes `exitingScanLoop`,
left by `exitScan`: a block named `LispNames.SCAN_BLOCK`, in lower case, which no program
spells. Never `expandDo`, `dolist`, `dotimes` or `makeReturn` around a form of the program;
where only the expansion's own variables stand inside (`LambdaLists.runtimeDefun`, the
runtime text templates) they may stay.

- A nil block took the exit silently: the call answered the value, `(list :in (member (return
  7) l))` was `(:in 7)`. A literal lambda was wrong on the interpreter alone, which expands
  first: `CrossLambdaExitLowering` had tied the exit to the program's block before that.
- `LambdaLists.containsReturnFrom` does not count a scan's exit: the wrapper lambdas holding a
  pre-expanded scan would each take an `%fn-block`.
- **wasm: a construct that compiles a form of the program inside a raw `if` or `block` counts
  it in `Ctx.wasmCtrlDepth`.** `compileRowMajorAset` did not, and the `br` of a `(return)` in
  its subscript or value left one label too few: no validation error, the value where the
  store's was.
- The interpreter's `do-symbols` family installs the nil block around its package form and
  its result form too, as the expansion does.
- Sizes against the nil block (2026-12-25, raw): at `--optimize=size` hello-clack -62,
  hello-ningle -152, spring-di -14, and of 128 ci-spec programs 27 smaller and none larger;
  at the default level +4 B where a dispatch on the sequence's kind stands around the scan
  (hello-clack +92 of 1,128,230): its cursor takes the list's own local then, which left
  `WasmFrameParams` no store to hand the arms; it hands them what each loads first now
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A value a frame takes").
- Pinned by ci-spec `named-block-return-from`: `nbrf-leaves` puts a `(return)` for each
  argument of 29 calls in turn. An operator whose expansion loops is one call more there.

## Plain `return`
Interpreter: `BlockReturnSignal` (stack-trace-free) at the scope `evalBlock` established.
JVM (`JvmBlockCompiler`/`JvmReturnCompiler`, `Ctx.blockTargets`): store-then-`goto`, reaching
the exit with the stack the block was *entered* with (`BlockTarget.entryStack`) — the verifier
requires it, so a `return` mid-expression **discards** the abandoned expression's operands
(`JvmReturnCompiler.emitStackUnwind`, `.kb/error-handling.md`). WASM
(`WasmBlockCompiler`/`WasmReturnCompiler`): `br` at
`Ctx.wasmCtrlDepth - marker` (bumped only by `if` +1, `while` +2), which discards excess
operands for free.

**A branch's label is a LEB128 u32** (one byte below 128, two below 16,384), written by
`writeUnsignedLeb128` after the opcode on every wasm backend, `--no-gc`'s included.
`WasmWriter.write(Object...)` writes an `Integer` as its low byte, so `write(Instruction.BR,
depth)` was right below 128 only: an exit crossing 128 open labels or more left a byte the
decoder read with the next instruction as one LEB (`WasmCodeModel: unterminated block`, a
branch past the stack, a carried-locals claim off; `--no-gc` wrote a module wasmtime refuses).
An async resume reaches 128 sooner -- each statement holding an await adds its guard's
`block` -- so a CGLIB `FastClass`'s `invoke`, 47 cases in a `try`, did (2026-12-16). Fixed at
every site (29); a module whose labels stay below 128 is the same bytes (the ci-spec corpus
on Preview 1, component and `size`, the size report's 18 rows, 165 modules of the examples'
Lisp programs on Preview 1 and the component). Pinned by
`WasmLispCompilerIntegrationTest#namedBlockReturnFrom` (70 nested blocks: Preview 1, and an
async `handler-case` on the component) and
`#noGcModuleRunsWithoutWasmGcAndMatchesTheInterpreter`.

## `block`/`return-from` on the INTERPRETER is LEXICAL, like the compile path
- A block body runs in its own `Environment` marked with the block name
  (`Environment.installBlock(name, owner)`); **the scope's OWNER is the block's identity**:
  the scope itself for a block run in a frame of its own (`apply`'s defun-body block,
  `evalDoSymbols`), and the frame's first block scope for a block `evalCons`'s loop
  entered in tail position -- every block a frame enters is that frame's continuation, so
  a `return-from` aimed at any of them ends the frame with the exit's value
  (`.kb/interpreter-tail-calls.md`). `blockExit` resolves up the LEXICAL chain
  (`Environment.findBlock`, which answers the owner). The nil block is an ordinary name
  (`NIL_BLOCK` = `"NIL"`), so named blocks in between are transparent to a plain `return`
  for free. A keyword names a block too (CLHS; both `blockName`s and
  `CrossLambdaExitLowering.isBlockName`, since 2026-10-31 -- rutils' `(abbr :+ incf)` makes
  `(block :+ ...)`): its name keeps the `:`, so `:x` and `x` are two blocks. ci-spec
  `named-block-return-from` (a lexical and a cross-lambda exit).
- **Not dynamic on purpose**: a `handler-bind` handler runs at the SIGNAL point, so a
  nearest-active-frame lookup let the signalling function's own loop catch rove's `signals`
  and return the CONDITION. For a dynamic exit use `catch`/`throw`.
- `evalDefun` wraps the body (rewrite SKIPPED via 3-arg `LambdaLists.expand(..., false)`) in
  `(block <function-name> ...)`, `expandDefmethod` wraps method bodies, **lambdas get NO
  block** as in CL. A sole block form (`LispEvaluator.soleBlockForm`) installs on the CALL's own
  scope. `(loop named foo ...)` wraps in `(block foo ...)` with `%block` still inside.

## A function's own block holds its body, not its default forms
CLHS `defun`, `flet`, all four backends. The block also hides an outer block of the name from the
body, a lambda in it included.
- `LambdaLists` moves the defaults into the body. `evalDefun` and `expandFletLabels` put the block
  behind them where the lambda list, its macros expanded, spells a `return-from` of the name
  (`LispMacroExpander.defaultsReturnFrom`), else keep it outermost, where the interpreter installs a
  one-form body's block on the call's scope.
- `CrossLambdaExitLowering.addFunctionBody` pushes the block's scope around the body alone, for a
  `defun` and a local function; the lambda list is walked at the body's depth. Without a local
  function's scope, `(block f (flet ((f (l) (mapc (lambda (x) (return-from f x)) l))) ...))` left the
  outer block on the JVM and wasm (2026-12-25).
- Pin: ci-spec `named-block-return-from` (`nbrf-f`, `nbrf-d`).

## Named `block`/`return-from` on the COMPILE PATH (JVM + wasm-GC, LEXICAL)
- **`%fn-block`** (`LispNames.FN_BLOCK_INTERNAL`): `LambdaLists.wrapReturnFrom` wraps a
  `return-from`-containing body; the scan stops at nested `lambda`/`defun`
  (`containsReturnFrom`).
- `JvmLispCompiler.BlockTarget` / `WasmLispCompiler.BlockMarker` carry
  `(name, catchesPlain, functionBoundary)`. Plain `return` takes the nearest `catchesPlain`
  block, SKIPPING named blocks; `(return-from name v)` takes the nearest matching name, falling
  back to the nearest `functionBoundary` (`Jvm`/`WasmReturnFromCompiler`;
  `LispMacroExpander.blockName` handles designators).
- Unwind: `JvmReturnCompiler.emitExit` generalizes the exit to any target depth (comparisons
  use the target's 1-based block-stack depth, not the stack size). wasm: a `return-from` leaving
  an `unwind-protect` whose protected form holds a named exit branches to that region's NAMED
  trampoline (`$ntramp`, outside its try_table), the target in a selector local, and the
  trampolines cascade to the block; only the stack-neutral cleanups that throw nothing (a
  `handler-case`'s depth counter, a special `let`'s restores) are inlined at the exit
  ([error-handling.md](error-handling.md), Phase 1). `go` still inlines every escaped cleanup:
  a throw from one can re-enter its own handler.

### Cross-lambda `return-from` / `return` = a real non-local exit (EH-based)
`compiler/CrossLambdaExitLowering` (compile-path only, before `desugarProgram`) rewrites the
establishing block to `(let ((id (%nlx-tag))) (%nlx-catch id BODY))` and the crossing exit to
`(%nlx-throw id v)`; the lexical fast path stays for a same-function exit. Covers
`flet`/`labels` bodies, the `&optional`/`&key`/`&aux` init forms of a `lambda` or local function
(walked at its body's depth: `desugarProgram` moves them into the body after this pass; ANSI
`misc.277`/`.311`/`.313`, a `go` out of such a default), and a bare `(return [v])` against the
nearest NIL-BLOCK scope. The `id`
is a **dynamic block-instance id** captured by `FreeVarAnalyzer`, minted fresh per activation.
- **A `uiop` macro over a body is a lambda only its expansion spells**, and the backends expand it
  behind this pass: the walk reads the call through `expandUiopMacro` and keeps the expansion where
  it lowered something. Unread, `(block b (uiop:with-null-input (s) (return-from b 1)) 99)` answered
  99, a `go` found no tag, and a `return` did not compile. ci-spec
  `uiop-stream-file-contents-and-safe-io`, `uiop-temporary-files-staging-and-null-streams`.
- Transport: JVM a `RuntimeException` + the `_nleTl` `{throwable,id,value,previous}` channel
  (`JvmNlxCompiler`); wasm a `$block-exit` tag carrying `(id . value)` (`WasmNlxCompiler`,
  tag 1, gated). Out of an async body it crosses the future ([async-await.md](async-await.md),
  "The eager part is a call").
- **On wasm the id is an i31 VALUE** (`NLX_ID_CTR` cell, `ref.eq` = value equality),
  snapshotted at region entry. **Never a fresh GC struct compared by identity**: that broke at
  cl-ppcre scale, shape-dependently and engine-divergently. JVM object identity is sound.
- **The JVM channel is a STACK, not a slot**: a cleanup completing an exit OF ITS OWN used to
  clear it, so the outer exit found nothing at its landing pad and the first enclosing
  `handler-case`/`%hb-guard` turned it into a message-less `simple-error`. An exit leaving a
  `java:` callback leaves its entry with it (`_jsig`) until the `java:` site passes it on
  (`_jfail`): a landing reads only the top entry, which an exit Java swallowed meanwhile would
  otherwise hold ([java-interop.md](java-interop.md), "What a callback raises").
- **`handler-case` does NOT intercept it**: the JVM handler rethrows a pending `_nleTl` first;
  wasm uses a distinct tag with a block-exit passthrough restoring the handler depth.
- EH-mode trigger: a cross-lambda exit compiles in EH mode like `handler-case`; a program
  without one is byte-identical. `--no-gc` has no `return-from` at all. Consumers:
  cl-ppcre (`ClPpcreE2eTest`).

## `catch`/`throw` (dynamic, tag-keyed)
`cl` SPECIAL FORMS (`LispNames.CATCH`/`THROW`, `PackageRegistry.CL_SPECIAL_FORMS`).
**`LispNames.CATCH` is ONE constant serving two operators**: bare `catch` is this special form,
`rontolisp:catch` (`LispNames.CATCH_QUALIFIED`) the unrelated future combinator — the package
qualification, not the constant, tells them apart.
- Interpreter `evalCatch`/`evalThrow`: `ThrowSignal(tag, value)`, tag evaluated ONCE on entry,
  rethrown unless `Environment.isEqStrict`. `ThrowSignal` is deliberately NOT a
  `LispEvalException`, which is why `handler-case` lets it through.
- Compile path REUSES the cross-lambda machinery
  (`Jvm/WasmNlxCompiler.compileTagCatch`/`compileTagThrow`); the tag is snapshotted into a
  local BEFORE the region and the landing compares with `eq`.
- **Trap (wasm): no `return_call` inside a catch region.** A `return-from`/`return` to a block in
  tail position compiles its value in tail position; inside a `catch`/`%nlx-catch` `try_table`
  the `return_call` left the region before the callee threw to it, an `unreachable` trap
  (`Ctx.catchRegions` turns it off). The JVM has no tail calls there. ci-spec `catch-throw`
  (`ct-tail-from`, `ct-tail-return`).
- **Why the two exit kinds never collide.** JVM: a block id is a fresh `new Object()`, never
  `eq` to a Lisp tag. WASM: ids are i31 VALUES, so `(catch 3 ...)` WOULD have swallowed the
  exit of a block whose id is 3 — the payload SHAPE discriminates (block exit `(id . value)`,
  user throw `((tag) . value)`), and the landing pad `ref.test`s for the wrapper first.
- Gating: both join `usesEhForm` and widen the block-exit gate (`Ctx.blockExitTag` wasm /
  `Ctx.blockExitChannel` JVM); a program using neither is byte-identical. `--no-gc` rejects
  both.
- An unmatched `throw` is a `control-error` signalled before any unwinding, the same on all four
  ([error-handling.md](error-handling.md), "A string designator, a `progv` list, ..."). Only a
  throw a lowering builds after `CatchTagChecks` can still escape unmatched: JVM
  `RuntimeException: THROW: no enclosing catch for the tag`, a trap on wasm-GC. In wasm async mode the tag snapshot is skipped, so a
  NON-CONSTANT catch tag inside an `async-defun` is re-evaluated on the unwind.

## `tagbody`/`go` + `prog`/`prog*`

- **The body of `do`, `do*`, `dolist`, `dotimes`, `do-symbols`, `do-external-symbols` and `do-all-symbols` is an implicit tagbody** (2026-11-05, 2026-12-29, ci-spec
  `iteration-bodies-are-implicit-tagbodies`, agrees with SBCL): `LispMacroExpander.iterationBody` wraps one holding a
  tag and a `go`, leading declarations left in front; any other body expands as before. `dotimes`' own compilers
  (`JvmTypedLoopCompiler`, `WasmDotimesCompiler`) hand such a body to the expansion; the do-symbols family goes
  through `expandDoSymbols`/`expandDoAllSymbols` and the interpreter's `evalDoSymbols`. A tag was `Cannot compile symbol` on
  the compilers and an uncaught `GoSignal` on the interpreter.
- **The tags are read off the body as written** (CLHS tagbody): an atom a macro's call expands to is a
  statement. `UserMacroExpander.withStatementsKept` leaves it as `(progn atom)`, in every body above; ci-spec
  `integer-tagbody-tag`.
- **A `go` nothing answers** reaches the interpreter's top-level entry as `GO: no enclosing tagbody holds the tag X`,
  like `return-from`'s; it was a raw `GoSignal`.
- **A tag is a symbol OR an integer** (CLHS 5.3, compared with `eql` -- the ANSI suite's
  handler-case idiom aborts with `(go 10)` to a numeric label). Every tag table keys the
  two uniformly: the interpreter's `evalTagbody` labels map by `plainName` /
  `String.valueOf`, the backend `labelName` helpers by the same strings, so `go` and the
  label scan share one predicate. Pinned by `LispEvaluatorTest.tagbodyAcceptsIntegerTags`,
  `JvmLispCompilerTest.compileAndRunIntegerTagbodyTag`,
  `WasmLispCompilerIntegrationTest.integerTagbodyTag`, ci-spec `integer-tagbody-tag`.
- **Interpreter = dynamic `go`** (a superset of CL's lexical `go`): a thrown `GoSignal`
  re-entering at the label, so it **crosses function boundaries**.
- **Except in a statement's tail** (`LispEvaluator.evalTagbodyStatement`, 2026-09-19,
  `.todo/901`): `evalTagbody` runs each statement through `evalCons`'s loop with the
  tagbody's labels (`.kb/interpreter-tail-calls.md`), and a `(go L)` in any tail context
  the loop follows -- an `if` arm, the last form of a `progn`, a `let`, a block or a called
  function's body, a macro's expansion -- whose tag is one of ITS labels answers the label's
  jump token instead of throwing; the loop never enters another `tagbody`, so this is the
  innermost owner either way. A `let` binding a special undoes it in its `finally` before
  the token leaves, as before the throw did. Every other `go` (an argument position, an
  outer tag, a closure) still throws. The loop is the evaluation seam, so a malformed
  statement is still a `program-error`. The label table is a key array scanned from the
  end (the last duplicate wins, as the `HashMap` it replaced), not a map built per entry;
  the jump tokens are integer objects private to the activation, compared by identity.
  - Why: a thrown `go` unwinds every Java frame between it and the `tagbody` (`evalCons` ->
    `evalIf` -> `eval` -> `evalLet` ...), and the JIT only turns that into a jump when all of
    them inline, which the recursive evaluator rarely allows. With the change, a Scheme
    named-`let` count-down and the CL `tagbody` count-down in `steps.lisp` run faster
    whole-process than the same steps taken as non-tail calls -- a loop step now costs less
    than a call step. The Scheme tail-call groups: `.kb/scheme-frontend.md`.
  - It began as a separate walk over `if`/`progn`/`let`/`let*`/`when`/`unless`/`cond`
    and folded into `evalCons` when that became a loop (`.todo/912`, the same day): a
    tagbody statement is a tail context whose continuation is a jump, so the loop covers
    it with one parameter.
  - Pinned by `LispEvaluatorTest.aTagbodyStatementAnswersATailGoInsteadOfThrowingIt`,
    `#aTailGoUndoesTheBindingsItLeavesAndReachesTheInnermostLabel` (SBCL prints the same),
    `#aMalformedTagbodyStatementIsStillAProgramError`.
- **Compilers = LEXICAL**: `go` becomes goto/br when its tag is in the SAME compiled function.
  `JvmTagbodyCompiler` (every label a `joinShape` join point at the tagbody's entry stack
  shape) + `JvmGoCompiler`; `WasmTagbodyCompiler` (dispatch loop + `br_table`, `i31` pc), which
  **rejects `await` inside**.
- **Lowered lambda crossing**: a `go` whose tag is established OUTSIDE its nested lambda goes
  through `CrossLambdaExitLowering`, plus one move — a block exit LEAVES its block, a `go`
  RE-ENTERS its tagbody at a label. The establishing `tagbody` becomes a re-entry loop of
  ORDINARY forms, so neither backend's compiler knows about it:

  ```lisp
  (let ((id (%nlx-tag)) (pc 0) (r nil))
    (tagbody retry (setq r (%nlx-catch id (tagbody (if (= pc 1) (go t1)) ... ITEMS)))
      (if r (progn (setq pc r) (go retry)))))
  ```

  The crossing `(go t1)` becomes `(%nlx-throw id 1)` — the payload is the label's **1-based
  re-entry index**, so normal completion yields nil and stops the loop. Only labels a crossing
  `go` targets get a dispatch entry; a tagbody without one is emitted verbatim. Keyword labels
  count. **Why at the AST level**: an in-backend fix would restructure every JVM tagbody into a
  runtime pc-dispatch loop.
- **Still unsupported on the compile path**: a `go` whose tag is not lexically visible at all
  — the loud `GO tag X has no lexically enclosing tagbody` stub.
- `prog`/`prog*` = `%block` + `let`/`let*` + `tagbody`, so `(return x)` exits the prog.
- The pass runs on UNEXPANDED forms, so an exit a macro only spells in its expansion is
  invisible to it unless the pass expands that form first: `pprint-logical-block` with
  `pprint-pop`, and a `loop` whose `(loop-finish)` sits in a closure
  (`.kb/loop-iteration-heads.md`).

## Tests
`JvmLispCompilerTest.compileAndRunReturnInArgumentPosition`,
`.compileAndRunReturnFromInsideLambdaExitsOuterDefun`,
`.compileAndRunGoInsideLambdaReentersOuterTagbody`,
`.compileAndRunNestedNonLocalExitInACleanupDoesNotLoseTheOuterOne`;
`LispEvaluatorTest.returnInAHandlerBindHandlerExitsTheLEXICALNilBlock` (+ four neighbours),
`.unwindProtectCleanupCompletingItsOwnExitKeepsThePendingOne`; wasm
`returnFromExitsDefunAcrossLoop`, `goInsideLambdaReentersOuterTagbody`,
`nestedNonLocalExitInACleanupDoesNotLoseTheOuterOne`; ci-spec
`catch-throw-and-cross-lambda-exit-do-not-collide`, `handler-case-in-argument-position`,
`handler-bind-return-lexical-block`, `cross-lambda-return-from`, `cross-lambda-go`,
`nested-exit-in-an-unwind-cleanup`, `catch-throw`.
