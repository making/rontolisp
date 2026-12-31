# `car`/`cdr` as a shared callee at the size level (`WasmConsRuntimeBuilder`)

**Invariant: a `car`/`cdr` site and the shared `_car`/`_cdr` body answer alike -- outside EH mode
they spell ONE shape**
(`WasmEmitHelper.emitInlineConsField`: `local.get x; ref.is_null; if (result eqref)
ref.null eq else local.get x; ref.cast $cons; struct.get $cons k end` -- nil answers nil, a
cons its field, anything else traps on the cast), so a site that calls the body answers
exactly what the inline spelling answered. Which spelling a site gets is decided by the
level alone, never by the program:

| level | a plain local operand | any other operand | `apply`'s argument walk |
| --- | --- | --- | --- |
| `off`, `default` | inline, read in place (17 B) | spilled into a fresh temp, inline (21 B + a local) | inline, per parameter |
| `size` | operand + `call _car` (3-4 B) | same | `local.get; call` per parameter |

- **EH mode checks** ([error-handling.md](error-handling.md), "A wrong-type argument names its
  operator"): there the bodies are CHECKED (nil answers nil, a non-list is `CAR`'s/`CDR`'s
  type-error through `_type_err_list`), and an inline site tests the type ONCE, over the operand
  on the stack (`WasmEmitHelper.emitCheckedConsField`): `<operand> block (eqref -> eqref) block
  (eqref -> eqref) br_on_cast_fail 0 eqref (ref $cons); struct.get $cons k; br 1 end; call _car
  end` (20-21 B + the operand). The blocks take the operand as their parameter, so no operand is
  ever spilled or read twice -- `plainLocalSlot` plays no part here -- and the miss (nil or a
  non-list) is the checked body with the operand still on the stack, so the two answer alike. The
  body itself is `local.get 0` and the same shape, its miss arm the nil test and the landing.
  A size-level site is unchanged.
- **An `nthcdr` by a small literal count is that many `cdr`s** (`WasmNthcdrCompiler`), and `nth`,
  `second` .. `tenth` with it: up to nine calls of a step at the size levels, up to two steps at the
  site at the others. In EH mode the call is `_nthcdr_step`, `_cdr`'s body under `NTHCDR`'s name, which
  the report of a non-list needs. Any other count is the walk (next bullet).
  - Sizes (2026-12-25, raw / gzip -9), at the size level: the hello-clack Worker 500,767 / 224,869 ->
    493,639 / 223,780, the hello-tiny-routes one 521,572 / 235,554 -> 514,443 / 234,115, the httpbin one
    116,681 / 53,284 -> 111,952 / 52,533, `spring-di` 1,185,849 / 643,945 -> 1,183,635 / 642,563,
    `examples/clojure/collections.clj` 191,200 / 82,813 -> 185,884 / 82,546 (default level 482,418 /
    118,592 -> 475,672 / 117,492). A program of one site shrinks too, at counts of 1 to 9.
  - CPU of 30 million calls (least of nine rounds, two runs, wasmtime 51.0.0, EH mode, a loaded machine):
    `second` 263 / 354 -> 182 / 255 ms at the default level and 1,193 / 1,679 -> 1,090 / 1,221 at the size
    level, `third` 479 / 502 -> 263 / 306 and 1,823 / 1,850 -> 1,089 / 1,389. Further down the list the
    calls lose to the loop (20 million `tenth`s at the size level 885 -> 2,158 ms), so the default level,
    where they lost as well (796 -> 970), keeps the loop there.
- **An `nthcdr` by any other count is one walk** (`WasmConsRuntimeBuilder.emitNthcdrWalk`): a call of
  `_nthcdr (count, list)` at the size levels, the count's check in its body, and a loop at the site at the
  others. The count is a raw local (`i32` in the body, an `i64` scratch at a site); a literal one starts it
  unchecked. The list is evaluated before the count is checked, on every backend
  (`WrongTypeArgumentFixture`'s trace rows).
  - **A count past the raw type walks to the list's end** (the fixture's rows, all backends): checked
    to be an integer, it is read through the double it is, which saturates (`emitNthcdrCount`:
    `_idx_chk`, `_as_f64`, the SIGNED `trunc_sat`, so a negative count stays negative and one past the
    raw type saturates to its extreme; the JVM's `Number.doubleValue` and `d2l`). Outside EH mode
    `_int_val` reads it (3 B less) and one past an `i64` still traps.
  - **A negative count is `NTHCDR`'s `UNSIGNED-BYTE` type-error** of any width (SBCL; on every backend;
    `nth` and `second`..`tenth` name `NTHCDR`; the count is checked before the list walk, so
    `(nthcdr -1 5)` reports -1). Outside EH mode wasm traps. A literal negative never takes the
    steps branch. The speed levels check the raw signed counter at the site and keep the boxed count in
    a local for the datum in EH mode; `_nthcdr`'s body checks its raw counter, its culprit the boxed
    count parameter, and `_str_build`/`_type_err_of` build the type object from the `UNSIGNED-BYTE`
    string (reused where the module already holds it). Neither Worker carries
    `%check-count-runtime` (`--dump-ir`), so there is no helper to call instead. Sizes (2026-12-26,
    `--optimize=size`, raw / gzip -9, same worktree): httpbin's Worker 74,085 / 38,356 -> 74,096 /
    38,313, hello-clack's 346,523 / 174,667 -> 346,545 / 174,678.
  - **The shape is what a program of one site pays**, whose walk the last single-call-site move puts back at
    the site: the list in its local at the end (a call of `_car` behind it then takes a `local.get`), nil
    tested by a `br_on_null` in front of a cast of the non-null value, the counter stepped and tested in one
    expression, the landing its own. A step by a call of `_nthcdr_step` is 18 B shorter where something else
    holds the step, 12 B longer where nothing does, and a call a step.
  - Sizes (2026-12-25, raw / gzip -9), at the size level: hello-clack's Worker 490,741 / 220,729 ->
    489,295 / 220,167, hello-tiny-routes' 510,198 / 230,233 -> 508,820 / 229,701, httpbin's 112,988 /
    53,074 -> 112,357 / 52,836, hello-servlet's 160,074 / 80,935 -> 159,318 / 80,672, hello-mvcfn
    `-Pspring`'s 608,825 / 383,840 -> 607,985 / 383,720, `spring-di` 1,183,635 / 642,563 -> 1,182,660 /
    642,043, `collections.clj` 186,030 / 82,590 -> 185,312 / 82,364 (default level 475,933 / 117,564 ->
    474,236 / 117,421), zlib 46,801 / 21,297 -> 46,590 / 21,228 (86,613 / 27,899 -> 86,583 / 27,911).
    Of 65 ci-spec programs that walk, raw 2,689,569 -> 2,677,995 at the size level and 4,627,456 ->
    4,615,303 at the default one; larger: four by 3 to 19 B and two by 12, a walk whose count or list the
    type fold decides, or that shared its step with others.
  - CPU (least / median of 5 to 7 rounds, ms, wasmtime 51.0.0, EH mode, a loaded machine): 120 million
    `(nth i l)` at `i` = 1, 80 at 3, 40 at 9 and 12 at 30 take 2,324 / 2,835 -> 1,477 / 1,810, 2,820 /
    2,986 -> 1,210 / 1,256, 3,294 / 4,295 -> 1,149 / 1,321 and 3,640 / 4,024 -> 1,055 / 1,191 at the size
    level (the loop's steps and its boxed counter had been outlined there), and 985 / 1,058 -> 831 / 1,033,
    978 / 1,158 -> 787 / 1,038, 1,096 / 1,284 -> 807 / 914 and 958 / 1,069 -> 786 / 860 at the default
    level; 40 million `tenth`s there 1,378 / 1,496 -> 1,078 / 1,168.
  - **The default level keeps the loop**: a call of the walk is 52 B a site less than it, but 12 to 25%
    slower at counts of 0 to 30.
  - **Three steps or more of a literal count are a call of the walk too at the size level**, in a module
    that calls it from two places anyway (`am.ik.wasm.WasmRepeatedCalls`; which module that is shows once it
    is whole, and in front of the type fold, which fits the walk to its callers). Sizes (2026-12-25, raw /
    gzip -9): hello-clack's Worker 461,869 / 199,264 -> 461,807 / 199,218, hello-tiny-routes' 480,537 /
    207,704 -> 480,459 / 207,617, httpbin's 110,659 / 51,945 -> 110,658 / 51,944, hello-servlet's 158,941 /
    80,455 -> 158,933 / 80,475, hello-mvcfn `-Pspring`'s 623,420 / 392,392 -> 623,397 / 392,321, `spring-di`
    1,181,737 / 641,720 -> 1,181,725 / 641,690; of the 65 ci-spec programs, raw 2,652,900 -> 2,652,530, four
    larger by 2 to 6 B. CPU at the size level (as above): 100 million `fourth`s 2,947 / 3,103 -> 2,358 /
    2,626 ms, 60 million `sixth`s 2,275 / 2,823 -> 1,856 / 1,952, 40 million `tenth`s 2,859 / 3,171 -> 1,641
    / 1,759. A program without a walk keeps the steps, `tenth`'s nine calls included: the walk is up to 40 B
    more than they are.
- **Why `br_on_cast_fail`.** The first checked site (`local.get x; ref.test $cons; if (result
  eqref) local.get x; ref.cast $cons; struct.get else local.get x; call _car end`) tested the type
  twice on the cons path. Benchmarked 2026-09-26 on wasmtime 49 over list-walking loops in an
  EH module ("unchecked" = the non-EH inline shape forced into the same module): the checked
  `br_on_cast_fail` shape tracks the unchecked one, and wins once Cranelift inlines.

  The check's machine code is no longer than the unchecked null test plus cast; what is left
  is Cranelift's register allocation around the generic `+`, whose i64
  overflow helper is a real call on the hot path -- inlined (`-C inlining=y`), the checked
  loop is the fastest of the three. **A miss arm that never returns buys nothing**:
  `br_on_null` to an inline nil and `call _car; unreachable` for the rest keeps the call's
  live values out of stack slots in a call-free loop (the micro-benchmark's machine code equals
  the unchecked one), but a Lisp loop has calls anyway, and the variant
  costs bytes at every site plus one more opcode for every pass to model; not taken.
  `br_on_cast` (branch on success) measured the same and needs an `eqref -> (ref $cons)`
  block type the module does not declare.
- **What the passes must model.** `am.ik.wasm` decodes `br_on_cast`/`br_on_cast_fail`
  (`WasmCodeModel.CastBranch`, `Instr.isCastBranch`, label in `Instr.a`) and treats it as a
  `br_if` wherever branches are followed: `WasmSections.scanGc` records its two heap types (the
  shaker renumbers the target), `WasmInliner.shapeOf` wraps a moved body whose cast branch
  leaves it, `WasmLocalCoalesce` gives it both CFG edges, and `WasmRefTypeFolder` splits the
  operand's set between the label and the fall-through ([wasm-ref-type-fold.md](wasm-ref-type-fold.md)).
  `WasmLocalSink` and `WasmPeephole` see an opaque instruction (an unknown stack effect ends an
  expression walk), which is all they need.
  The passes over a dispatch's arms (`WasmDispatchArms`, `WasmTabledArms`) read the labels off
  `WasmCodeModel.Instr.named()`, which throws for an instruction the decoder reads and it does
  not list.
- `FUNC_CAR`/`FUNC_CDR` (`TYPE_CALLABLE_BASE + 0`, `WasmLispCompiler`) are appended after the
  last fixed helper, so no fixed index moves; unreferenced at every level but `size`, and
  the shaker drops them there (`WasmLispCompilerTest.aConsAccessSiteIsOneCallAtTheSizeLevelAndReadsAPlainLocalInPlaceOtherwise`
  pins the body shipping exactly once at `size` and not at all at `default`).
- **The "read in place" licence is `WasmExprCompiler.plainLocalSlot`**: exactly the
  variables `compileSymbolRef` compiles to one bare `local.get` -- not a special (a
  special reads its global), not a `rawLocals` entry (a boxing read), not a
  `boxedVars` cell (an unbox). Anything else goes through `compileExpr` and a temp, as
  before. A new kind of local read that is not a bare `local.get` must be excluded there
  or the fast path reads the wrong thing silently.
- `WasmCarCompiler`/`WasmCdrCompiler`/`WasmApplyCompiler` go through
  `WasmEmitHelper.compileConsField`/`emitConsField`; the spread dispatcher's per-parameter
  walk (`WasmRuntimeBuilder.emitNullSafeCell`) takes the same switch as `sharedConsReaders`,
  threaded through `buildDispatch` from `WasmLispCompiler.optimize`.
- **Why `size` only.** A call per `car` is a speed trade, and `default` makes none
  (`.kb/optimize-dead-code-elimination.md`, "What `SIZE` declines"): on
  a `car`/`cdr` list-traversal loop the shared reader at
  the default level costs time, and at the size level it shrinks cons-using programs
  (`zlib`, the hello-clack Worker) for nothing at the other levels.
- Temps are still a fresh local per computed operand (`Ctx.allocTemp` never recycles). The
  BYTES that cost -- a two-byte index for every local from 128 up -- are recovered by the
  local renumbering (`.kb/optimize-dead-code-elimination.md`, "The local renumbering"), which
  made a scratch slot unnecessary for size; the frames stay wide.

## The size level's effect (2026-09-12)

`--optimize=size` shrinks the cons-using programs (`zlib --no-wasi`, the hello-clack
Worker) through the shared reader, `--optimize` barely; the programs with no cons access
(`hello_world`, `pi_approx`, the `.todo/789` reactor, `webgl-triangle`) are unchanged.

The `--optimize` column effect is the temp-free plain-local read alone. What the size level
gains beyond an external optimizer: `wasm-opt -Oz` finds the same result on the Worker
before and after, i.e. the gain is outside its reach (it does not outline).

## Tests

`WasmLispCompilerIntegrationTest.consAccessAnswersTheSameAtEveryLevel` (nil, a cons's
field, a special, a parameter and a `do`-stepped local as operands, `apply`'s walk exact
and with a rest tail, `funcall` of a computed designator, and `(car 5)` trapping through
the shared reader outside EH mode) and its EH twin `checkedConsAccessAnswersTheSameAtEveryLevel`
(the same answers, and a non-list as `CAR`'s type-error from an inline, a nested and a walked
site at every level), `WasmTreeShakerCorpusTest` (now compiles the corpus at `size` too:
validate + shortest-encoding round trip), the byte-budget pin above and
`WasmLispCompilerTest.aCheckedConsAccessSiteTestsItsOperandOnceAndNeedsNoLocal` (one
`br_on_cast_fail` per checked site, no `ref.test`/`ref.cast` of `$cons`, no local).
