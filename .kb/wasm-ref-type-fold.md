# WASM GC: the type-test fold (`am.ik.wasm.WasmRefTypeFolder`) and call forwarding

**Invariant: a closed wasm-GC module's runtime type tests are decided by its own
constructors.** A `ref.test`/`ref.cast`/`ref.is_null` asks which heap types a value can
have, and a value can only be what a `struct.new`/`array.new` site in THIS module built,
an `i31`, or null -- so the set of types that can reach a test is a static fact, and a
test the set decides is a constant. `WasmRefTypeFolder.fold` computes those sets for
every reference-typed local, parameter, result, field, element, global and exception
payload, folds each decided test, prunes the arm an `if`/`br_if` can then never take,
turns a cast that can only fail into `unreachable`, and leaves the reachability shake to
drop what no live path calls any more. It runs on BYTES, in `WasmLispCompiler.shakeCore`
just before `WasmTreeShaker.shake`, at every level but `--optimize=off`, and renumbers
nothing -- so the shaker's segment and range claims still speak in the module's indices.

## The licence

**The module must be closed.** A wasm-GC struct is opaque to a host, so nothing outside can
forge a value of a defined type -- PROVIDED no reference crosses the boundary. The pass
declines (returns its input) when a function import or export, a global import or export,
or a tag import or export mentions a reference type, and throws on a table, an element
segment, `call_indirect`, `ref.func` or `any.convert_extern`. The backends satisfy it by
construction: every boundary value is a scalar or a linear-memory span, and a `$lisp-cond`
tag is never exported. **A new boundary that hands a reference in or out turns the pass
off for that module** -- silently, by design; the loss is size, never an answer.

## The analysis (optimistic least fixpoint)

- **Sets** are `BitSet`s over the type indices plus three pseudo-members (null, i31,
  other = funcref/exnref). A `struct.new T` answers the CANONICAL class of `T`
  (`Model.canonicalClasses`: partition refinement over `rec` groups from "all equal"), so
  a test on one of two canonically-equal indices answers for both -- byte-identical entries
  in different groups ARE the same type under wasm-GC, and folding one against the other
  would be the silent wrong answer.
- **Persistent sets** only grow: per-function locals (params joined at every live call
  site), per-function returns, per-(type, field) and per-array-type elements, globals
  (initializer walked too), tag payloads, loop parameters. A block's result sets are
  rebuilt by every walk and do not count toward the fixpoint (`Frame.persistent`) -- the
  first version counted them and never terminated.
- **A walk** is one structured pass over a body with an abstract operand stack
  (`Walk.step`): the exact arity of every instruction the backend emits
  (`WasmCodeModel`, the same finite subset `WasmSections.scanInstr` accepts), frames for
  block/loop/if/try_table with their carried values, definite assignment (an
  unassigned reference local reads as null), and dead-code skipping by jumping to the
  frame's `else`/`end` after a terminator. Liveness is part of it: a callee becomes live
  when a live `call` is walked, and the loop repeats until no set grew and nothing new
  became live. **A body is decoded when it is first walked** (`Model.materialize`), with its
  per-body tables: the backends hand the pass their whole runtime, and decoding every body up
  front was half the pass's time (9% of `WasmLispCompilerIntegrationTest`'s compile CPU, JFR
  2026-09-24) for bodies no walk reached. A dead body is copied as it is, so the output is
  unchanged; the one difference is that an undecodable DEAD body no longer throws here (the
  shake's `scanInstr` still refuses an unknown opcode in any body).
- **A callee's sets come off its type and local declarations** (`Model.sets`): a live call joins
  its arguments into a callee no walk has reached yet without decoding it; the body and its tables
  wait for the callee's first walk. **A call site's edge is recorded once** (`callRecorded`, per
  instruction), into an int list per callee: a `BitSet` per callee grew its words to the highest
  caller's index, 0.2 GB a fold of the `@EnableWebMvc` Worker. The positions the rewrite reads
  (`emitPos`) are made by the emitting walk alone. Measured 2026-12-12 on that Worker's two modules
  (as `shakeCore` hands them over): 4.64 -> 3.75 s and 2.50 -> 1.93 s (the fastest of seven), 6.33
  -> 5.82 GB and 3.72 -> 3.30 GB allocated, the output byte-identical. Not taken: a worklist ordered otherwise than the
  rounds' (FIFO 3% fewer walked bytes; lowest index, call-graph RPO or postorder first 1.3-6x
  more): the cost is the big bodies' walks, 10-25 each.
- **A worklist, not full rounds.** A walk reads its own local/parameter/loop sets, its callees'
  return sets and the field/element/global/tag sets of the instructions it walks, so a function
  is walked again only when one of those grew since its last walk: `joinOwn` marks the function
  itself, `joinReturn` the callers recorded on earlier walks, `joinField`/`joinGlobal`/`joinTag`
  the functions recorded reading that type/global/tag (`Model.reads`); a global's growth also
  re-walks the global initializers. **A new read of a shared set must call `Model.reads`**, or
  its function misses the set's later growth. The least fixpoint of a monotone analysis does
  not depend on the order it is reached in, and each function's last walk saw the final sets
  (else it would be dirty again), so `targeted` and the rewrite are unchanged. Measured
  2026-09-24, analysis walks: `targeted` walks a small fraction of the functions the
  whole-module walk touches, and on the `ci-spec` corpus most functions read the cons
  fields, whose sets keep growing.
- **Bottom is dead code, not false.** A test on a value NO source produces marks the rest
  of the block unreachable. Folding it to 0 was the first version's bug: it selected the
  `else` arm of `_rat_add`'s "both exact integers" guard, counted the rational path's
  `_rat_new` as reachable, and the ratio type stayed inhabited for the very test that
  should have retired it.
- **A runtime path is retired only behind a TYPE TEST the fold can decide.** The rational
  arms used to reach `_rat_new` for a non-number operand too (it failed later, inside
  `_rat_num`), so any module doing arithmetic on values it cannot type kept the ratio
  machinery; a `ratio(a) | ratio(b)` guard in front of the computation folds to 0 where no
  ratio is ever built (2026-10-03, `.kb/wasm-bignum.md` "Ratios": Clojure's `(prn 1)` 11,047 ->
  9,436 B).
- **Symbolic i32s** (`Sym`): a `Const`, or a `Bool(local, members, negated)` -- "local x
  as read at position p is one of S". `i32.or`/`i32.and`/`i32.eqz`/`i32.eq 0` combine two
  questions about the same local (no assignment between the two reads) into one, so
  `emitIsExactInt`'s `x is i31 | x is bignum | x is bigint` decides as ONE question. Every
  other i32 is opaque.
- **A classifier** (2026-12-24): `fold(module, assignedAtStart, classifiers)` takes the caller's word
  for a function of one reference, and any i32s behind it, whose i32 depends on the reference's type
  (`Classifier`: the values it can answer per type, an empty array for any; it has no effect and does not
  trap). Its call pushes an
  `Answer`, which `i32.and`/`eq`/`ne`/`eqz` with a constant map value by value: one value left over the
  argument's set is a constant, and an undecided one refines its local to the members that can give the
  branch's truth. The call counts as pure, so a decided test takes it along, and where the compares
  right behind it decide (`decidedBehind`) the argument is not joined into the callee's parameter: a
  function no undecided test calls stays unreached. The backend's are `_array_kind` and
  `_simple_array_kind` ([packed-integer-vectors.md](packed-integer-vectors.md), "An array type test is one
  call"), and the size levels' id tests ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md),
  "A test is compiled as a test, not as a value").
  `WasmRefTypeFolderTest#aClassifierCallDecidesAndRefinesAsTheTypeTestsInItsBodyWould`.
- **A search** (2026-12-24): `fold(module, assignedAtStart, classifiers, searches)` takes the caller's
  word for a function that walks a list of cells and answers its last argument, or what a cell's field
  holds once another cell's held the key (`Search`: the list's and the key's parameter, the cell's type,
  the field). One body joins what every call passes, so its return set says nothing about one call; the
  walk answers the call as a loop standing there would (`Walk.answersItsLast`, `answersOf`): of a list
  that is only null it is its last argument, the others gone where they are pure, for `return_call` too,
  and never joins the callee's sets; any other answers that argument's set, with the field's and null
  only where the field can hold a value of the key's TYPE (`Model.shareType`: a singleton's member is not
  its class's, so member sets alone would call a literal symbol's and a made one's disjoint). The
  backend's is `%getf-runtime` ([getf-runtime.md](getf-runtime.md)).
  `WasmRefTypeFolderTest#aSearchCallAnswersAsItsLoopWouldWhereTheCallStands`.
- **A number a struct's values are told apart by** (2027-01-01): `fold(.., identities)` takes the
  caller's word for the type whose first field that is (`Identities`), and a test for a number no live
  constructor writes is false: `struct.get 0` answers an `Identity`, and a compare with a constant
  (`eq`, `ne`, `sub; lt_u`, a call of one of the named tests) asks `Made.none`, which keeps who was
  told so; a constructor walked later that writes the number walks them again. What a constructor is
  handed is a constant, what another value holds (`copy-structure`), or, in a function named as a
  reader of the static data, each number that data holds; **any other number makes every one possible**,
  so a new way to make a value folds nothing wrongly. The backend's are the instances' layout records,
  read out of data by the `#S` reader and the start-up image's makers
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "String blob: droppable
  ranges"). A type name, a printed slot or a condition's report is read through an instance, so of a
  made one alone. Rejected: a member of the sets for each number (0.1-0.6% of a module for about twice
  the compile time).
  `WasmRefTypeFolderTest#aTestForANumberNoConstructorWritesIsFalse`.
- **A global the start function assigns** (2026-11-16): `fold(module, assignedAtStart)` takes the
  caller's word for the globals whose declared value nobody reads, and does not walk their
  initializers, so the null they are declared with is no member of their set. The backend's are
  the literals' globals (`_lit_init`, `.kb/wasm-gc-strings.md`, "A literal is one object"): a
  literal read is a string, never nil, as `_str_lit`'s result was.
  `WasmRefTypeFolderTest#aGlobalTheStartFunctionAssignsIsNeverWhatItWasDeclaredWith`.
- **Singleton objects** (2026-09-27): an immutable reference global whose initializer's result
  is an allocation holds ONE object that nothing but that initializer made, so it gets a
  pseudo-member of its own (`Model.singletonSets`, after null / i31 / other). The global's
  initializer answers that member instead of its type's class; `typeTestSet` (what a test,
  cast or `br_on_cast` on the type admits) holds it, `typeClassSet` (what a constructor
  makes) does not -- a fresh `struct.new` of the same type is never that object. `ref.eq`
  is then a set question (`Walk.stepRefEq`): disjoint operand sets answer 0, and against a
  value that can only be the singleton it is `Bool(local, {member})`, decided or refining
  like a type test. The backend's first such global is the raw-local sentinel, which is also
  the UNSUPPLIED marker of a physical optional (`.kb/lambda-lists.md`): the `%supplied-p`
  prologue folds wherever every call passes the optional, or none does, and an unboxed
  local's `shadow == sentinel` folds where the shadow never holds a boxed value; the others are
  the quoted data and function values `WasmConstantGlobals` initializes.
  **Only a global some body reads as an operand of a `ref.eq` is a member** (`Model.compared`,
  off the bytes); any other is its type, not null. A member is one more thing every set can
  grow by, each growth a walk: with one for each of the ci-spec corpus's constants the fold of
  that module (18.9 MB) was not done in 120 s, with the compared ones 22 s, as without
  (2026-12-25); the size report's modules are the same bytes either way.
- **Refinement**: an `if` on a `Bool` narrows the local inside the arm it selects (and
  after an arm that never falls through; after a not-taken `br_if`; after a
  `br_on_cast`/`br_on_cast_fail` over a `local.get`, which leaves the local outside / inside the
  cast's type), up to the local's next assignment -- so `_int_val`'s innermost `else` sees `x ∈ {bigint}`,
  its `ref.test bigint` folds to 1 and the `_type_err_int` landing goes. **Up to, not across** (2026-11-05,
  `Walk.heldUntil`): every path into the range runs through its start, a label being the end of a block
  that encloses its branch, so what ends a refinement is the next assignment, or the head of a loop that
  opens in the range and holds it, whose back edge carries the assigned value. Refused over the whole
  range, a list walk's guard said nothing about the cursor's read before `(setq x (cdr x))`, and
  `nreverse`'s previous cell held everything any cdr holds.
- **A spliced-in arm hands on what it knows** (2026-11-05, `Walk.stepEnd`): a decided `if` no branch
  targets leaves the arm's own stack entries, a constant or a test of a local among them, where a block's
  end rebuilds entries from its carried sets with no symbol. `stringp` is a test inside a test, and the
  boolean box its caller tests is one more: all of it needs the first decision to reach the next. Without
  this the rewrite left `i32.const 0; if` for a second run to fold, and two more runs of the whole pass
  gave what this does in one (`(nreverse acc)` 14,013 / 1,658 / 1,224 bytes, here 1,210).
- **A block every way to whose end leaves one constant is that constant**, a branch to it or an arm of
  an undecided `if` (2026-12-24; any block 2027-01-01, `Frame.takes`): `(and a b)` with a `b` that can
  not hold. The merge dropped it, the peepholes then made `i32.const 0; if` of it, and the arm behind
  stayed, with all it makes counted as reachable (`ch03/mnist-show.lisp` 48,231 -> 44,433). The block
  goes with it where it does nothing else (`Walk.inert`): pure instructions, a cast or a field read no
  value there makes trap, branches that stay inside. **Trap: an `if`'s value starts with its test**, not
  with the `if`: a decided `ref.eq` of one left the test on the stack, an invalid module
  (`WasmRefTypeFolderTest#decidesAnIdentityTestAgainstASingletonGlobal`).
- **A guard of a copy refines the local the copy was read from** (2026-12-24, `Walk.copiedFrom`):
  `(let ((t x)) (if t ..))` tests `t`, and what the guard says holds for `x` as it was read for the
  copy, so a later test of `x` is decided. Three conditions make every path to the guard run through
  the copy with nothing else assigned to `t` behind it: `local.get x; local.set t` (or tee) is `t`'s
  last assignment in front of the guard's read; the frame's arm the copy stands in is still open where
  the refinement starts (no `end` or `else` of it between, counted over at most `COPY_REACH`
  instructions); no loop opened behind the copy holds the read. What `x` was assigned since is
  `heldUntil`'s to ask, from the copy's own read.
- **A call that answers nothing ends its path** (2026-12-24, `Walk.answersNothing`): a callee whose
  reference result no return delivers returns from nowhere (it throws, traps or loops), as a test of a
  value no source produces is dead code; the sets only grow, and a callee that comes to return re-walks
  its callers. The arm of `(or x (error ..))` then never falls through, the guard holds behind the
  `if`, and with the copy above a second `(or x ..)` of the same variable is the variable. **Never a
  byte more**: the call's results still type its frame's arm, so a call that ends an arm has no trap
  behind it (it would be a byte in each of spring-di's 10,000 null tests, between the call and the
  `else` the passes over that test read); a call with code behind it gets the trap that code's removal
  relies on (`wasm-tools`: "values remaining on stack at end of block" without it), a byte for at least
  an instruction; **a call that ends a spliced-in arm stays a call** -- the arm has no end of its own,
  a trap there would pay for nothing dropped (+1 to +3 B on `examples/console/error-handling.lisp`
  and a Clojure program before the exception; it is 129 B of spring-di's size module). Measured on
  spring-di with both rules (raw / gzip -9, a tree of 2026-12-24): `--optimize=size` 1,224,264 /
  653,032 -> 1,215,382 / 649,960, its component 1,232,853 / 657,136 -> 1,224,138 / 654,758, the
  default level some 29.5 KB (2,933,685 / 939,142 -> 2,904,164 / 934,648 before the exception);
  hello-mvcfn-spring's closed Worker 634,505 / 390,316 -> 632,708 / 389,779; the copy alone -3,366
  B; 2,605 of spring-di's 10,090 null tests go. Other languages' programs (six Common Lisp ones
  of `examples/console` and `size-report/programs`, a Clojure, a Scheme and a Starlark example,
  default and size): none larger, the output the same. **One size module is 18 B larger**
  (`size-report`'s hello-ningle Worker, 1,137,920 -> 1,137,938; its default module 2,877,269 ->
  2,875,595): `numerator` folds to a call where `denominator` does not, and the two are no longer
  one body but for their operands (`WasmOperandParams`). Pin: `WasmRefTypeFolderTest#refinesTheLocalInsideTheArmTheGuardSelects`.
- **An identity in a runtime body fills the set** (2026-11-05): `_charvec_to_str` answers what it does not
  convert, so `x = _charvec_to_str(x)` at the head of `_princ_val` gave `x` every value any caller of it
  passes. `WasmEmitHelper.emitCharvecToStrLocal` tests `TYPE_CELL` first: where no caller hands a cell, the
  fold decides the test, and the arms below read the parameter's own set.

## The rewrite

The final walk re-derives every decision from the fixed sets (a set that still grows there
just runs the loop again) and emits: a decided test's whole expression replaced by its
constant when the span is pure (`local.get`, tests, constants, `struct.new`; never a load,
a call, a trapping division), else kept and `drop`ped; a constant-conditioned `if` as its
live arm -- spliced in BARE when no branch targets the `if` (`Model.targeted`, recorded by
the previous walk), with every `br`/`br_if`/`br_table`/catch label crossing it counted one
fewer, or wrapped in a `block` of the same block type when one does; `br_if` on a constant
as `br` or nothing; an impossible `ref.cast` as `unreachable`. A `br_on_cast`/`br_on_cast_fail`
splits its operand's set: the part that passes the cast and the part that fails it go one to
the label, one to the fall-through (`Walk.stepCastBranch`). A `br_on_cast_fail` no value
fails is the `ref.cast` its fall-through is, one every value fails a `br` when the cast is
non-null (a nullable cast types the label's value non-null, which a `br` does not say, so it
stays and an `unreachable` follows); a `br_on_cast` that never branches goes when its cast is
non-null. **A block whose end is
unreachable gets an explicit `unreachable` after it** unless the frame around takes what
the block leaves as it is: a block's END is not stack-polymorphic for the validator
(`expected i64 but nothing on stack` was the symptom). The code behind such an end is dead
and skipped up to that frame's `else`/`end`, so the trap stays only where that frame is
spliced in (its end is no instruction), holds values of its own below the block's, or wants
other types (`Walk.takenAsItIs`; `anIfNoArmLeavesNeedsNoTrapWhereTheEndAroundTakesWhatItLeaves`,
and for a trap that stays `aCastBranchNoValueFailsBecomesTheCastItFallsThroughTo`). Written
for every such block, rest-controller `Application`'s module held 10,355 `end; unreachable`
pairs, 151 after.
Measured 2026-12-12 (raw / gzip -9): `Application` with its image 3,552,627 / 1,293,385 ->
3,542,378 / 1,291,816, `WebMvcApplication` 4,313,863 / 1,512,288 -> 4,300,349 / 1,511,361,
hello-mvcfn-spring 3,253,518 / 1,180,027 -> 3,244,326 / 1,178,319, the lite Worker 314,600 /
126,982 -> 314,057 / 126,859, spring-di at size 1,921,658 / 956,231 -> 1,915,263 / 954,548;
the 31 Java examples at default, size and closed, size-report's 39 rows and the ci-spec
corpus's four legs none larger (-38.5, -20.0, -20.0, -10.8 and -5.3 to -23.9 KB), the
corpus's output the same.
Catch labels are relative to the try_table's ENCLOSING context, not its own label
(`wasm-tools print` shows `(catch 0 0 (;@2;))` for the enclosing block).

## What follows it

- **`WasmCallForwarding.redirect`** (same call, after the fold): a function whose whole
  body is `local.get 0..n-1; call g; end` with `g` of the same canonical type is a hop --
  every `call` of it is rewritten to `g`, chains to their last link -- and the shaker drops
  the stub. It exists because the fold leaves exactly such stubs of the dispatching
  helpers (`_rat_cmp` -> `_big_cmp`; since 2026-11-05 not `_rat_add` -> `_big_add` at any level, as the
  i31 head keeps `_rat_add` a real function, .kb/wasm-int-fusion.md). It runs again behind
  `WasmUnusedParams`, at every level: a defun that only hands its
  parameters on pushed a null for the environment in front of them, and is such a hop once
  neither it nor its target takes one. Boot's Worker 3,626,821 / 1,977,652 -> 3,610,390 /
  1,964,078 (2026-12-23), its component's core at the default level 24,707,482 -> 24,696,724;
  pin `WasmLispCompilerTest#aFunctionThatOnlyHandsItsParametersOnIsNoneAtTheOptimizingLevels`.
- **`WasmPeephole.rewrite`** (same call, behind the redirect): the adjacent-instruction
  peepholes, which also collect the fold's own `i32.const; drop` / `ref.null; drop` debris
  (`.kb/optimize-dead-code-elimination.md`, "The adjacent-instruction peepholes"). The
  fold's `unreachable`-after-a-block above is the one thing it must NOT undo blindly --
  it deletes such a trap only behind a loop that cannot terminate, in a block that leaves
  nothing.
- **The integer export lane** (`WasmExportCompiler.emitNarrowIntResult`, every integer
  result up to 32 bits): `if (i31 | bignum | bigint) _int_val else _as_f64; trunc; extend`
  into ONE i64 scratch, then `v != canon(v)` (wrap+extend, `extend8_s`, a mask) traps.
  Exact-or-trap is unchanged (a `TYPE_BIGINT` fits no 32-bit type; `_int_val`'s trap on it
  is the same refusal the trunc was); what changed is that the f64 lane is a branch the
  fold can prove dead, so an integer-only module no longer roots `_as_f64`,
  `_big_to_f64` and the float-to-decimal helpers.
- **A comparison in condition position is raw at every level**
  (`WasmComparisonCompiler.tryCompileConditionI32`): when fusion declines (or is off under
  `--optimize=size`), the generic `_rat_cmp_bits & mask` i32 feeds the `if`/`while`
  directly instead of boxing to `t`/`nil` for the consumer to test the box again. Not a
  speed-for-size trade -- it is smaller AND faster -- and in a module that never makes a
  string it stops `_t_sym`/`_str_build` being the only string machinery aboard.

## Measured 2026-09-12 (`--optimize=size`, `--no-wasi`)

The fold shrinks a module by roughly a third to a quarter at `--optimize=size` and by less
at the default level -- most where dead string machinery (`_t_sym`/`_str_build`) or whole
dead limbs drop out -- while `hello_world`, which uses every live path anyway, is
unchanged.

What `fib` still carries, and must: the limb tier (`_limb_new`/`_addsub`/`_cmp`/`_of`/`_get`)
behind `_big_add`/`_big_sub`/`_big_cmp`, because `(+ (fib ...) (fib ...))` can
overflow i64 and the language promotes rather than wraps (`.kb/wasm-bignum.md`); `_int_new`
/`_int_val`; the wrapper's exact lane. The item's 639-byte spike was an i31-only `+` that
wrapped -- a measurement of the price of exactness, not a target. The fold decides
representation questions, never range ones.

## Measured 2026-09-27 (singleton objects; default level, Preview 1 / component)

Singleton-object folding shrinks a module the most where a physical `&optional` prologue
or an unboxed loop counter can never take its boxed path; big real programs shrink only
marginally, and `hello_world` / `(print (eval '(+ 1 2)))` are unchanged.

The first two are the physical optional's prologue; `pi_approx` and the `dotimes` loop are
the raw-local sentinel -- `_ub_read` and the boxing arm of each `shadow == sentinel` test go
where the unboxed counter is never boxed. Outputs identical on wasmtime.

## Measured 2026-11-05 (its heap)

A body is decoded for each walk and dropped with it; only the per-body tables stay for the
fixpoint. Kept for the whole pass, the decoded instructions were most of its heap:
`WasmTreeShakerCorpusTest`, run alone on the 64-core box, then compiled the concatenated
corpus six times at once (two modes, three levels each), and its live heap held
53.2M `Instr` (3.65 GB) of about 5.4 GB. It took 204 s and 151 full collections in `-Xmx6g`,
and died with `OutOfMemoryError` beside other classes in two of three full runs. Decoding per
walk: live heap at the same point 1.8 GB, 118 s, the only full collections those the
histograms asked for.

**A body is decoded five times a fold, and a cache buys by its heap (2026-12-23).** The Spring
Boot Worker's core module as `shakeCore` hands it over (`-Drontolisp.wasm.debug-core`): 80,597
functions, 65,995 walked, 329,024 decodes (2: 7,454 functions, 3: 16,410, 4: 8,083, 5: 8,474,
6: 8,750, 7 and more: 16,824, at most 57), 55.6 MB of code decoded for 8.25 MB of bodies. The
decode is 1.3 s of the fold's 5.6 on the native binary's main thread. A cache of decoded
bodies, simulated over the fold's own sequence of decodes, saves in proportion to what it
holds (admitted at the first decode, none evicted: 1 MB of code 18% of the decoded bytes, 4 MB
55%, all of it 85%), and an `Instr` is about 70 bytes of heap for two of code: the 4 MB are
some 140 MB held through the fold. Not taken; nor a decode ahead on threads, which would
allocate the same and contend as `QuotedSharing.of` on a thread did
([startup-image.md](startup-image.md), "The backend's read-only scans on threads").

Its walks, 3.7 s of the 5.6, stay on one thread: a set's growth walks all its readers again,
and a sweep on threads needs every write of a walk held back until the sweep ends (the joins,
`reads`, `calls`, `live`, `dirty`, `targeted`, the loop sets, a callee's sets made on first
use). Neither fewer walks nor the sweep was tried.

## Traps

- **The analysis must stay a superset at every point.** A `Val`'s set is never mutated;
  joins go into persistent targets only; `local.get` clones. Refinements are applied at
  lookup (`effectiveSet`) from the base set, never stored -- a stored one goes stale when a
  recursive call widens the function's own parameter mid-walk.
- **`ref.test` folds, `ref.cast` narrows**: a cast's result set is the intersection, so a
  later test on the cast value still decides; an empty intersection is the trap.
- **Do not fold on emptiness in either direction** -- it is unreachable, see above.
- An `if` arm that ends in `br` to the `if`'s own label still needs the label: `targeted`
  is why the splice is decided from the previous walk, not at the opener.
- The corpus guard is `WasmTreeShakerCorpusTest` (decode-completeness + `wasm-tools
  validate` over `ci-spec.yaml` at `--optimize`): a newly emitted opcode throws in
  `WasmCodeModel.decode` there before it can be mis-framed.
- `-Drontolisp.wasm.debug-core=<path>` writes the core module as `shakeCore` receives it
  (host imports injected, nothing folded) plus `<path>.claims.txt`, the segment and range
  claims handed to the shaker -- what it takes to replay `fold` / `redirect` / `shake` by
  hand (jshell over `target/classes`) when a program's optimized output goes wrong. That is
  how the fun-name claim above was found: the fold and the shake each held alone, and only
  the claims replayed against the folded bytes showed which range cut a cited string.

## Tests

`WasmRefTypeFolderTest` (hand-assembled modules read back instruction by instruction, run
under wasmtime: the one-question merge, the undecidable half kept, the arm refinement, the
bare splice with reindexed branches, the targeted arm keeping its block, the always-failing
cast, the cast branch never taken / always taken / undecided with its refinement / reindexed
across a spliced arm, the declined boundary, the reactor's float tests gone and the fold's idempotence;
an `if` behind a spliced arm and behind two arms of one constant, a guard up to the next assignment and not across a loop holding it, `nreverse`
of a list the program built leaving no sequence function;
the identity test against a singleton global decided both ways and refining its arms, a type
test still admitting the singleton, and the unpassed optional no larger than its
two-required twin),
`WasmCallForwardingTest`, `WasmLispCompilerIntegrationTest.theNarrowIntegerBoundaryCrossesEveryTierExactlyAtEveryLevel`
and the mixed-tier programs in `.optimizedModulesPrintExactlyWhatTheUnoptimizedOnesDo`
(now at DEFAULT and SIZE), `WasmImportCompilerTest.twoMemoryTypedParamsStageOnDistinctRegions`
(whose probe had to hand the `:int` parameter an integer -- a string there is a type error
the fold proves, and the stagings after it are dead code, correctly).
