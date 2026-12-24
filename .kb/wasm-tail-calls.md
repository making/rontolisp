# WASM backend: every call in tail position is a `return_call`

Scope: the GC WASM backend (`codegen.wasm`), Preview 1 and `--component`; both run the same
core module. The JVM has three narrower counterparts -- a self tail call is a jump back to the
method's start, a tail call within a tail group of mutually tail-calling defuns or `labels`
functions a jump inside the method a call names
([jvm-self-tail-calls.md](jvm-self-tail-calls.md)), a tail through a value -- a defun's, a
lambda's, an `apply`'s -- a real call while shallow and a trampoline bounce past 64
([jvm-tail-bounce.md](jvm-tail-bounce.md)) -- and
the interpreter its own mechanism, the
loop in `eval` (`.kb/interpreter-tail-calls.md`); their depths are recorded below and are
not this file's invariant. `--no-gc` is untouched (its own
compiler never arms the flag).

**Invariant: a call in tail position of a compiled function is emitted as `return_call`
(0x12, the tail-call proposal), so it runs in constant stack -- through a function value,
a direct call, a `labels` lambda, `apply`, the value of a `return-from` -- and the
dispatcher and `_apply` tail-call their target too, so a call through a value costs the
caller's frame alone.** Nothing a program prints changes; what changes is the depth
ceiling (unbounded where it was ~3,000) and the bytes (smaller: the dispatcher's `br` per
case is gone). A program without a tail call still moves by the dispatcher's bytes. Wasmtime
47 and V8 (node 24) run the modules; both had `tail-call` on by default. Landed 2026-09-19
(`.todo/899`).

## The tail position (`Ctx.tailPosition`, one flag, consumed at `compileExpr` entry)

- `compileExpr` reads `ctx.tailPosition` into a local and CLEARS it before dispatching, and
  `compileCons(cons, ctx, tail)` passes the consumed value EXPLICITLY to the arms that need
  it. So a form the flag never reached compiles its sub-forms as non-tail without knowing
  the flag exists -- a `handler-case` body, an `unwind-protect` protected form, a
  `multiple-value-prog1` first form, a `progv` body, a `catch` body keep their frame by
  construction. The one rule for a new form compiler: nothing to do, unless the form is
  tail-transparent, in which case it re-arms the flag right before compiling the one
  sub-form whose value is its own.
- **Armed** by the defun and lambda body loops in `WasmLispCompiler` (the last body form;
  `compileForEffect` statements never are). **Re-armed** by `WasmIfCompiler` (both arms,
  never the test), `WasmPrognCompiler` (last form), `WasmLetCompiler` (last form, only when
  no binding is dynamic: a special's restore runs after the body, in a protected region --
  which is also why a function with a parameter named like a special makes no tail call, its
  parameter being bound by such a `let`, `.kb/dynamic-special-variables.md`),
  every built-in macro re-dispatch (below), `WasmBlockCompiler` (last form; the
  `%block`/named/`%fn-block` shapes are plain wasm blocks), and -- through
  `BlockMarker.tail` -- `WasmReturnCompiler`/`WasmReturnFromCompiler` for the exit value
  when the target block is in tail position and the exit crosses no `UnwindScope` (an
  inlined cleanup would run after the value). `WasmDotimesCompiler`'s counted loop marks
  its block with the form's own flag, and re-arms it for the result form (it said false until
  2026-10-04, so a `return` out of a `(dotimes (i 1) ..)` body was a plain call).
- **An inline lambda** `((lambda (k) ..) x)` (`WasmLambdaCompiler.compileCall`, 2026-10-04):
  its body runs in place, so the consumed flag is re-armed for the last body form. A
  parameter named like a special is bound by a `let` around the body, which keeps the frame.
- **Built-in macro expansions** (`WasmExprCompiler.compileExpansion`, 2026-10-03): an arm
  that compiles what a built-in macro or lowering turned the form into -- `cond`, `case`,
  `when`/`unless`, `and`/`or`, `typecase`, `multiple-value-bind`, `destructuring-bind`,
  `symbol-macrolet`, `flet`/`labels`, `dolist`, `setf`, the sequence functions, every
  `case X -> compile(expandX(cons))` arm -- hands the consumed flag on: the expansion IS
  the form. Before, only `let*`/`the`/`locally` did, so a call in a `cond` clause, a `flet`
  or `labels` body or a `case` arm was a plain `call` (the frontend leaves these to the
  backend). That was also the unidentified cause behind a Clojure multi-arity `fn`'s
  `recur` (its arity dispatch is a `cond`) and `%clojure-call`'s `apply` (a `cond` clause).
  An arm that emits instructions AFTER compiling its expansion must not take the flag (a
  conversion after a `return_call` is dead); the single-expression arms cannot.
  `WasmFunctionCallCompiler`'s call through a variable holding a nested defun's closure
  hands it on too.
- **Emitted** by `WasmFunctionCallCompiler` (`compileDefault` -> `compileDirectCall`, the
  `funcall` dispatch, `WasmDesignatorCall.emitCall`), `WasmApplyCompiler` (the two physical
  direct-call arms and `_apply`). A host import call (`compileLiteralImportCall`) never is:
  its result type is the host's, and `return_call` requires the callee's results to EQUAL
  the caller's -- every compiled Lisp function answers one `(ref null eq)`, which is what
  makes the rest legal. The top level (`_start`, void) never arms it.
- **The one exception, `--report-locations`** ([error-handling.md](error-handling.md), "Location
  lines on wasm-GC"): inside a frame a tail call into a callee that is not itself a frame (library
  code, a macro-written defun, a built-in) is a plain `call`, so the frame can still note the call
  site -- decided at compile time for a direct callee, at run time for one through a function value
  (`_uc_frame_p` over the closure's funcId). Into a frame it stays a `return_call`, so the depths
  below hold with the option on; an async body's frame never tail-calls out.
- `multiple-value-call` is its expansion's `funcall`: through the dispatcher for a computed
  function, a direct `return_call` for a literal `#'name` (kept in the call since
  2026-10-04). An `error` in tail position is a `return_call` like any other direct call.

## The runtime side

- `WasmRuntimeBuilder.emitDispatchCases`: a case is `return_call target`, not
  `call target; br $result` (2 bytes less per case; the `$result` block stays, unbranched,
  and validates because every path into its `end` is polymorphic). `emitPageTable`: a node
  page `return_call`s the child page. `WasmEvalRuntimeBuilder.emitSpreadDispatch`
  (`_apply`'s closure arm and its fallback) is a `return_call` of `_dispatch_spread`: with a
  plain call there, `(apply f f (list ..))` in tail position left one `_apply` frame per
  round and exhausted the stack at 300,000 (the integration test caught it).

## The post-passes (`am.ik.wasm`) -- all of them decode bodies, so all of them learned 0x12

- `WasmSections.scanBody`: 0x12 records a FUNC ref like 0x10 (the shaker's liveness, the
  index remap, `WasmCallForwarding.redirectCalls`); 0x13 like 0x11.
- `WasmCodeModel.decodeInstr`: one LEB immediate, like `call`.
- `WasmRefTypeFolder`: the `0x12` arm pops the arguments and joins the callee's parameter
  sets like a call, then delivers the callee's RETURN sets to the function frame like a
  `return` and marks the rest unreachable. Without the arm the folder threw on the opcode.
- `WasmCallForwarding.forwardTarget`: a forwarder's body is now `local.get..; return_call g;
  end`, accepted beside the `call` shape -- or every forwarder redirect would have been lost.
- `WasmLocalSink`: `return_call` counts as a global write like `call`.
- `WasmInliner`: three rules. (1) A `return_call callee` site is a call site: the moved
  body is followed by a `return`, because the emitter's tail sites are followed only by
  value-passing `end`s and `br`s but a dispatcher case falls through into the NEXT case's
  body; there the moved body's own `return`s stay `return`s and its `return_call X`s stay
  `return_call X`s (X answers the callee's results, which are the caller's), and a body
  ENDING in one is followed by nothing. (2) At a plain `call` site a `return_call X` inside
  a moved body becomes `call X; br <wrapper>`: the callee's frame is gone either way, so
  the stack is exactly as deep as the tail call left it. That premise fails at a
  `return_call` site, where the caller's frame is what the callee's had replaced: until
  2026-10-03 rule (2) applied there too, so a lambda whose one call site is a dispatcher
  arm and whose body tail-calls back through the dispatcher (a continuation chain,
  `(lambda (v) (funcall k v))`) kept one `_invoke_1` frame per link and trapped at 100,000
  links. (3) A TRAILING one (the body's last instruction at depth 0 over nothing but its
  operands -- every forwarder) needs no block and no branch: it becomes `call X` falling off
  the end. Without (3) the wrapper
  block cost what the move saved and `bench_fib` kept a one-line wrapper (+8 B); without
  (1) `bench_clos`'s once-called lambdas stayed out of the dispatcher.
  `WasmInlinerTest#aTailCallSiteTakesTheMovedBodyFollowedByAReturn`,
  `#aTailCallInsideABodyMovedToATailCallSiteStaysATailCall`,
  `#aTrailingTailCallMovedToATailCallSiteNeedsAReturnOnlyBehindABranchOut`,
  `#aTailCallInsideAMovedBodyBecomesACallAndABranchOutOfTheWrappingBlock`,
  `#aTrailingTailCallInAMovedBodyNeedsABlockOnlyOverAnotherValue`.

## Measurements (2026-09-19, x86-64 Linux, Xeon E5-2697A v4, wasmtime 47.0.3, node 24.19, Java 25)

**Depth, default stacks, largest passing.** A tail call through a procedure value,
`(define (g self n) (if (= n 0) 'done (self self (- n 1))))`, passes to the probe's
5,000,000 ceiling on wasm and the component where it formerly overflowed a few thousand
frames in; the Common Lisp shapes `(funcall self
self ..)`, mutual `defun`s, a `labels` self loop and `apply` of a literal likewise answer
at depths where they formerly overflowed. The JVM and the interpreter keep their own,
separately documented budgets (`-Xss` scaling, the 16 MiB worker --
`.kb/interpreter-stack.md`): the compiled `main` moved onto a 16 MiB worker the same day
([interpreter-stack.md](interpreter-stack.md)), the JVM tail call is unbounded through the trampoline of
2026-10-03 ([jvm-tail-bounce.md](jvm-tail-bounce.md)), the JVM's `labels` self loop and every other self tail call
answer 1,000,000 since the jump of the same day, mutual `defun`s and a `labels` pair since the
tail groups of the same day ([jvm-self-tail-calls.md](jvm-self-tail-calls.md)), and the interpreter
answers the probe's ceiling since its own loop landed the same day
(`.kb/interpreter-tail-calls.md`).
A self call inside a `labels`/`flet` BODY overflowed here, and so did a
Clojure multi-arity `fn` clause's `recur` and a `cond`/`case`/`when` clause's call, until
the built-in macro arms handed the flag on (2026-10-03, above). One Scheme call through a value is two JVM
frames, `g` and `_invoke_2`;
`%scheme-ensure-procedure` returns before the call. V8: a 1,000-deep `labels` loop threw `Maximum call stack size exceeded` under node's WASI before and runs now.

**Bytes** (`wasm-tools validate` ok on every module): the size-report rows without a
dispatcher are byte-identical; most other rows shrink slightly or stay equal (`zlib`, the
`--optimize=off` rows, much of `bench-report` and every `examples/scheme` build);
`bench-report` `clos` grows a little (two once-called
error-signalling lambdas whose `return_call` is not trailing, so the inliner's block costs
more than the move saves -- declined by its own arithmetic);
component builds move the same way; gzip moves the same direction. Outputs identical on wasm and
component for all six Scheme examples.

**Time** (output checked): bench-report programs within noise;
a closure chain is FASTER, because the dispatcher's frame is gone while the target
runs: deep `labels` loops, a defun or closure called through a value or a global, mutual
`defun`s, `apply` chains and the Scheme `(self self ..)`
loop on wasmtime and V8 all gain. The same module with every `return_call X`
rewritten to `call X; return` runs at the baseline's speed, so the gain is the tail call
itself, not the code around it.

**The measurement trap this item fell into**: a first set of A/B timings read the change
as +43% on the `labels` loop. The BASELINE runs were crashing -- their driver was a
10,000-deep Common Lisp self-recursion `(rounds (- k 1) ..)`, a plain `call` before this
change, and a stack overflow is a fast run. The timing loop now prints each arm's last
output line beside its time; `.kb/measurement-probes.md` rule 5, trap G.

## Engines

wasmtime enables the tail-call proposal by default (since 21; 47 verified), V8 since
Chrome 112 (node 24 verified through `node:wasi`), Firefox 121, Safari 18.2 -- every engine
that runs the wasm-GC modules the backend already emits. Cranelift's `call_ref` is many
times a direct call on this box, so the dispatcher keeps its
`br_table` of direct calls at the default level; the size levels call a function value of
a fixed count through a table (below).

**A table of functions against a `br_table` of tail calls** (2026-12-22, a hand-written
module of 1,468 targets, a dispatch `local.get; index bounded by a select;
return_call_indirect` through a `funcref` table as `WasmTabledArms` writes it, ns a
dispatch for one target / sixteen in turn / every target by a stride, the least of five
runs at load 15): wasmtime 51 3.7 / 4.3 / 17.9 by `br_table`, 5.1 / 6.4 / 22.1 by the
table; node 24's optimizing tier 3.2 / 5.3 / 31.2 and 4.3 / 5.2 / 29.6; its baseline tier
(`--liftoff-only`) 13.0 / 16.4 / 93.6 and 12.6 / 12.4 / 46.8. So the table is 1.4-4.2 ns
a dispatch dearer under Cranelift (2-9 at load 60), nothing under V8 and half the baseline
tier's `br_table` of many arms: the size levels take it for a dispatch whose arms each
leave the function ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md),
"The arms of a dispatch, a table of functions"), and the default level keeps every
`br_table`.

**The dispatcher over function values through the table by funcId** (2026-12-23,
`table.get; br_on_cast_fail; return_call_ref` against the ladder's `br_table` and
`return_call`, at `size`: a program of closures of zero, one and two parameters, 33 M
calls, user or thread CPU seconds, median / least of seven, five and three runs in turn
at load 45-70): wasmtime 51 3.36 / 2.66 -> 3.71 / 3.55, node 24 2.41 / 1.83 -> 2.75 /
2.57, `--liftoff-only` 6.60 / 6.58 -> 7.68 / 7.23 -- by the medians some 10 ns a call
dearer under Cranelift and V8's optimizing tier, 30 under its baseline tier. The size
levels take it for the bytes and for what an
engine no longer compiles at a dispatcher's first call
([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "The callees of
function values, a table by funcId"); six requests a round of a Spring Boot Worker once
optimized are 7.79-8.0 ms least either way.

**2026-10-03, the macro arms and inliner rule (1)** (wasmtime 49, `wasm-tools validate` ok
on every module, outputs identical): size-report
`hello_world`/`pi_approx` byte-identical in all four rows, `zlib` and `bench-report`
unchanged to a few bytes smaller (gzip can grow slightly), the `examples/scheme` builds
a few bytes smaller, `examples/clojure/demo.clj` unchanged. `return_call`s in the optimized
modules merely move between equivalent forms (bodies the inliner relocated). Time: evaluator and demo within
noise. Still a plain call in tail position then: a lambda head `((lambda (k) ..) x)` and a
`return` out of a counted `dotimes` -- both 300,000 deep on wasm and the component since
2026-10-04 (`call stack exhausted` much shallower before), bytes unchanged on bench-report and
size-report.

## Tests

`WasmLispCompilerIntegrationTest#aTailCallRunsInConstantStackAndATailPositionThatKeepsItsFrameStillDoes`
(300,000 deep through a value, direct mutual, `labels`, `apply` literal and value,
`return-from`, `let`/`progn`/`the`; and the frame-keeping tail positions: a special
`let`, `unwind-protect`, `handler-case`, `multiple-value-prog1`; the component twin),
`#aBuiltInMacroInTailPositionHandsTheTailOnToItsExpansion` (`cond`/`case`/`typecase`/
`multiple-value-bind`/`destructuring-bind`/`symbol-macrolet`/`flet`/`labels`/`dolist`
`return`/a value call from a `cond` clause, 300,000 deep),
`#anInlineLambdasBodyAndADotimesExitInTailPositionTailCallAndASpecialParameterKeepsItsFrame`
(both packagings),
`#aLambdaInlinedIntoTheDispatcherStillTailCallsThroughIt` (the continuation chain, both
packagings), the five `WasmInlinerTest` cases above; across all four backends
`ci-spec.yaml`'s `exits-expansions-and-moved-lambdas-in-tail-position-run-in-constant-stack`,
`loop-exits-binding-forms-and-lambda-heads-in-tail-position-run-in-constant-stack` and `clojure-spec.yaml`'s `deep-recur-answers-on-every-backend`. The Scheme side lowers to the same `funcall`
(`.kb/scheme-frontend.md`, "Tail-call groups").
