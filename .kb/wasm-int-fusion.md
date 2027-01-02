# WASM integer expression-tree fusion (the unboxed fast path)

**Invariant: fusing an integer expression tree must never change a result, an observable side
effect, or an error shape -- the fast path is an optimization with a total fallback, not a
semantic variant.** The fallback is emitted whole; what the module SHIPS of it is decided
afterwards by the type-test fold (`.kb/wasm-ref-type-fold.md`), which prunes the arms no leaf can
reach -- the proof the emitter cannot make is made on the finished bytes.

The wasm-GC backend (Preview 1 AND `--component`; `--no-gc` is i64-native and unaffected)
compiles a nested tree over `+ - * mod rem logand logior logxor lognot ash` (`1+`/`1-`
normalized) into ONE unboxed evaluation: leaves evaluated once, left to right, into scratch
locals; interior raw `i64`; only the root boxes, through `_int_new`.

## How exactness survives the raw path

- **Per-leaf guard**: i31 unboxes, `TYPE_BIGNUM` reads its i64 field, ANYTHING else (float,
  ratio, `TYPE_BIGINT`, non-number) branches to the fallback.
- **Per-operation overflow check**: `_fx_add`/`_fx_sub`, `_fx_mul` (conservative: the borderline
  band bails even when the product would fit), `_fx_ash` return `(i64, i32 flag)`; a flag
  `br_if`s to the fallback. `_fx_mod`/`_fx_rem` trap explicitly on a zero divisor, preserving the
  generic `_big_divrem` trap shape.
- **The fallback recomputes the WHOLE tree from the SAME leaf locals** through the generic
  helpers, bit for bit, including `.kb/wasm-bignum.md`'s narrowest-tier invariant.
- Emitted shape: `block $done (result eqref) { block $bail { fast; _int_new; br $done } fallback } end`.
- Exact strength reductions: `(mod x 2^k)` -> mask; `(ash x -k)` -> arithmetic shift clamped at 63.

## The interpreter's order

The JVM twin's rule and plan (`.kb/jvm-int-fusion.md`, "The interpreter's order"): before an
observable leaf while applications are pending, `evalLeaves` runs `PendingGuard` (the pending
operations' leaves are i31 or `TYPE_BIGNUM`, divisors non-zero, counts within `i32`) or
`LeafGuard`; anything else (an aref read before a leaf that may store, a computed divisor or
count) is made opaque. This backend's own:

- **The probe is inline**: `block $checked { block $fails { checks; br $checked } probe }`, the
  probe being each pending root's generic fallback, value dropped. More than `MAX_OPS` probe
  operations or `MAX_ORDER_CHECKS` leaf tests declines fusion (`classifyOrdered` answers null),
  bounding the body (`.kb/wasm-function-body-size.md`).
- Every leaf already lands in a scratch local, so the checks read those; a site with no boundary
  emits what it did before.

## What else rides the fast path

- **Leaf kinds**: `RawLeaf` (unboxed locals, `.kb/wasm-unboxed-locals.md`), `ArefLeaf` (packed
  integer vectors, `.kb/packed-integer-vectors.md`), `ConstLeaf`. An aref's INDEX is an operand
  of the tree (`arefLeaf`), as on the JVM (here it also gains in steady state); reads run after
  every other leaf's unbox and bail unless the index is an i31. The fallback checks in the
  interpreter's order: subscript an integer (`_idx_chk`), rank 1 (`_arr_check_rank`), bound,
  read. A `dotimes` variable over a LITERAL bound is a COUNTED `RawLocal` (no snapshot, guard or
  `_int_new`), registered at every optimize level (`.kb/wasm-counted-loops.md`). Registration is
  in classify (source) order, not tree-walk order.
- **Substitution**: fusion-inlinable defuns (ironclad's `mod32+`/`rol32`) and
  `(funcall __FLETn_f ...)` of a let-bound local function with a closed integer body
  (`Ctx.localIntLambdas`, `.kb/flet-labels.md`) splice their bodies; a body wholly `(aref P I)`
  substitutes as an `ArefLeaf` over the CALLER's operands (`inlineArefOperand`). Traps:
  `eligibleLocalLambda` must skip leading `(declare ...)` inside the flet lowering's
  `(block name ...)` (via `singleBodyExpr`), or a declared flet param silently demotes to
  per-iteration funcall dispatch; **`substituteCall` ROLLS BACK leaves registered by a failed
  attempt**, or a side-effecting argument evaluates twice -- and the shared raw reads
  (`sharedRawLeaves`) made with them, or a later read of the name took a leaf no longer
  registered: an invalid module (`expected i64, found eqref`) on wasm, "leaf not registered" on
  the JVM. Pinned by the `read-again` lines of both backends'
  `fusedIntegerExpressionTreesMatchTheGenericPath`.
- **Only a body that reads every parameter is substituted** (`ArgumentOrder.readsEach`, both
  backends, 2027-01-01): an argument it reads nowhere went with what its operations signal
  (`(+ x (one-of (aref v 9)))` with `(defun one-of (x) 1)` answered), and a literal body stored in an
  unboxed local with the argument's calls too. Such a call is a call: +164 B in hello-ningle and
  in httpbin-ningle at the default level, where the clock's offset under `--no-wasi`, a defun of a
  literal, is handed a clamped time. Pinned by `DeclaredIntegerProgram`'s `one-of` and `five`.
- **A call that is one element read is the read where nothing in it can bail**
  (`tryCompile`'s accessor arm, the speed levels, 2026-12-24): `(sha256-regs-a regs)` as an
  argument is no operand of a tree, so it stayed a call of the accessor, whose own read is the
  generic one -- the dispatch over every representation, `_idx_ref` and the box. Where the
  caller's declaration pins the vector and the subscript has a range (`canBail` false after
  `markDirectReads`), the substituted leaf is the root: the view's read and the box, and the
  channel's clear as any substituted call. Undeclared it is the call still. ironclad's
  `*-regs-digest` (eight calls a digest) were 7.2% of a PBKDF2 derivation: 40 derivations 4.48 ->
  4.08 s of CPU (medians of seven alternating runs, load 108-116), 400,000 reads handed to a
  setf function 124.0 -> 94.8 M fuel, about 30 B a site (the component +923 B), nothing at
  `--optimize=size`. Pin: `WasmLispCompilerIntegrationTest.declaredArrayTypesEmitSingleArmAccessorsWithoutChangingResults`.
- **A raw local's reads share one snapshot only where nothing in the site assigns it**
  (`Site.assignedNames`, both backends, through `macro.AssignedVariables`: every modify form,
  not `setq`/`setf` alone). `(+ i (incf i) i)` read the first `i` three times on wasm and the
  JVM. Pinned by `testsupport/DeclaredIntegerProgram`'s `stepped` (an `incf`, a `rotatef` and a
  `decf` between two reads; the JVM, P1 and the component).
- **A settled defun tail is still a substitutable body.** Any multiple-value operator settles
  every defun tail (`LispMacroExpander.settleDefunTails`, [multiple-values.md](multiple-values.md)),
  wrapping it in a `%mv-spill` clear; `inlinableBody` reads through
  `LispMacroExpander.clearedForm` (the JVM's too), and a root-position call clears the channel
  after its tree. Trap: declining the wrapper gives identical results, so only a cost pin catches
  it (ironclad PBKDF2 x4096 1230 ms declined vs 385 ms).
  Pinned by `WasmLispCompilerIntegrationTest.compileInlinableDefunsFuseWithoutChangingResults`
  (a fuel budget: a million substituted iterations 45.8 M, as calls 233.6 M) and the `ci-svc-inc`
  line of `multipleValueChannelIsExactInSingleValueContexts` (the clear).
- **A name with a cell is substituted too** (`CelledCall`). A program holding `eval` gives every
  named defun a cell ([symbol-runtime-api.md](symbol-runtime-api.md), "A write through a computed
  name"; clack's `eval-file` holds `eval`). Each fast path first bails if any substituted name's
  cell is filled (`emitCellChecks`); the fallback CALLS the named entry, once per argument use
  (`emitFallbacks`). Order: substitutes only when every leaf after a celled call's application
  begins is inert (`keepsCelledOrder`), else those calls stay leaves. A root call in tail position
  stays a call (its `return_call` keeps a tail call through a replaced name proper). Fuel with
  `eval`: 23.9 G as calls, 7.76 G substituted (no `eval` 7.20 G). Pinned by the `eval` leg of the
  same fuel budget (45.9 M) and ci-spec
  `a-defun-written-through-a-computed-name-answers-the-new-definition` (`cwn-add32`: the
  replacement called once, in the interpreter's order, all four backends). The JVM does the same
  in its outlined method ([jvm-int-fusion.md](jvm-int-fusion.md)). A leaf calling such names
  compiles twice instead ("A leaf compiled twice").
- **Masked signed field**: `(%mask-signed-field k x)` with literal `1 <= k <= 64` is an op node
  whose operand emits WRAPPED and sign-extends below 64: the JVM twin's node, same fallback under
  the `LOGXOR`/`LOGAND`/`+` operators. A program spelling the name gets the `LOGXOR` row of the
  operator table (`WasmOperandTypes.LOWERED_TO`), else the report would carry no operator. Pinned
  by `WasmLispCompilerIntegrationTest.aMaskedSignedFieldAnswersTheSameFusedUnfusedAndAsAComponent`.
- Peepholes: `emitFastWrapped` (unchecked wrap where the consumer keeps low bits only; "The low
  bits a consumer keeps"); `emitInlineCheckedLiteral` (a literal `+`/`-` operand is a plain i64 op
  plus ONE signed compare, exact for every i64 incl. `Long.MIN_VALUE`; one shared slot
  `Ctx.fxLitTempSlot`); inline root boxing (only out-of-i31 calls `_int_new`); all-literal
  subtrees constant-fold exactly (overflow / zero divisor aborts the fold).
- **Fused comparisons**: binary `= < > <= >=` via `tryCompileCompare` (`_rat_cmp_bits`-with-mask
  fallback); `WasmWhileCompiler`/`WasmIfCompiler` test the raw i32 via `tryCompileConditionI32`,
  which emits the generic `_rat_cmp_bits & mask` RAW too when fusion declines or is off, at every
  level (`.kb/wasm-ref-type-fold.md`): a condition never boxes to `t`/`nil`.
- **Raw stores**: an `%aset`'s value that is an integer tree (`storesRaw`) compiles raw through
  `tryCompileRaw` + `_iv_set`; a bare ArefLeaf/ConstLeaf root is accepted, so
  `(setf (aref dst i) (aref src j))` moves bytes unboxed.
  The store keeps the element's width of the value (32 bits through `_iv_set`, which dispatches
  it), so its root is computed wrapped to it.
  A pinned packed store's subscript compiles raw where its site cannot bail
  (`tryCompileRawSubscript`; [declarations-type-checks.md](declarations-type-checks.md),
  "Declaration-driven array emission").
- `(ldb (byte s p) x)` with literal specs classifies through its expansion. The symbol `t` is
  built once in a module global (`_t_sym`, the always-last global).

## Ranges, and sites with nothing to bail on

Every node has a `range` (a constant's, a packed element's width, a counted or exact local's,
all of i64 for a boxed leaf or a dual local); an operation's follows by interval arithmetic in
`emitFast`'s order. A step whose exact result provably stays in i64 (`stepRange`) is the plain
i64 op. A site that cannot bail (`canBail`: no boxed leaf, shadowed local, non-direct read, cell
or checked step; `fastBails` mirrors `emitFast`'s choices) emits its fast path alone, no
`block $bail`, no fallback -- in `tryCompile`, `tryCompileCompare`, `tryCompileRaw` and
`compileRawStore`.

- **The snapshot barrier** (`emitSnapshotBarrier`). A local's raw value is a PURE expression from
  its last join on; with no-bail stores an exact local's runs through every assignment (a whole
  unrolled SHA-256 block). Cranelift places a pure value at its first use, and a use in a fallback
  dominates nothing after it, so each later use rebuilt the chain, quadratically (block 0.78 ->
  1.3 MB of machine code, 2.9x slower). A site that can bail turns its non-counted raw snapshots
  into block parameters first -- `memory.size; i32.eqz; if; (i64.const 0; local.set snap)*; end`,
  a branch never taken that the engine cannot prove -- before each order boundary and the fast
  path (0.52 MB, 35% fewer cycles).
- **Direct reads** (`ArefLeaf.direct`, `markDirectReads`). A read of a packed vector pinned by a
  declaration or a constant does not bail: a false declaration's `ref.cast` traps (as the unfused
  declared read does, `.kb/declarations-type-checks.md`), a bad bound or missing constant array
  reports through the one `_idx_ref` call (EH mode) and `unreachable`. Only when no operation the
  interpreter applies before the read can signal over integers (except those its own index
  computes): then the first thing to go wrong in the interpreter's order is the read itself. A
  pinned read in a site that keeps its fallback tests ONE width (`ArefLeaf.packedType`).
- **A general array's integer elements** (`ArefLeaf.elements`, `emitGeneralArefRead`): a read of
  an array a declaration pins to the general kind with integer elements
  (`.kb/declarations-type-checks.md`, "Declaration-driven array emission"), or that
  `(the spec (aref ..))` asserts, takes the element off the storage when the cell names it and the
  index is in bound, and unboxes it in range (`emitTrustedUnbox`, trap on contradiction). Anything
  else bails, or in a direct read is the generic read (`_idx_ref` of rank 1, then `_arr_get`), so
  nil, a view and an out-of-bound index report what they report anywhere. A Java `long[]` is such
  an array: `LongSum` 93.8 s -> 1.44 s (the JVM 0.45 s).
- **A declared leaf in the i31 range has one arm**: such an integer is never a `TYPE_BIGNUM`
  ([wasm-bignum.md](wasm-bignum.md)), so `emitTrustedUnbox` casts to i31 and checks the range.
- **Constant arrays** (`WasmArrayCompiler.constantArrays`). A top-level `(defconstant name V)`,
  V a packed vector, named only as a rank-1 `aref`'s array, one definition, in a program that
  names no variable at run time (no `eval`, `set`, `symbol-value`, `progv`, `--dynamic`): a fused
  read knows its kind and length (ironclad's `+sha256-round-constants+`: no bound check). Fused
  reads only -- `arrayKindOfExpr` does not answer it, so the unfused read stays generic for a
  read before the definition. **A function that reads one twice (once in a loop) reads its
  global once, where it starts** (`WasmPackedViews.enterFunction`, `Ctx.constantViews`, the
  speed levels, 2026-12-24): into a local and, where it holds the vector, a typed one; a read
  then tests that for null where it tested the type, and casts nothing. Sound because nothing a
  function calls runs the constant's top-level definition, so the global is what it was at the
  entry for the whole activation; the entry read signals nothing (a function that reads no
  element before the definition answers as before), and the top level -- which does run the
  definition -- an async body and a constant a read may find unbound (`Ctx.unboundGlobals`)
  have no view. `update-sha256-block` (64 reads, a `ref.test` and a `ref.cast` each) 17,677 ->
  17,183 B, the PBKDF2 component 1,030,117 -> 1,029,615; a function of two reads +2 B; time
  within the noise of seven alternating runs, the hand edit before it 0.19 s of 4.7 over nine.
  Pin: the exact-locals program's `mix3` and `maybe` in
  `WasmLispCompilerIntegrationTest.fusedLocalFunctionsAndUnboxedLocalsMatchTheGenericPath`.
- **Array parameters** (`arrayParams`). A substituted body's parameter that only names an
  `aref`'s array reads the caller's variable, which must be bare and unassigned by the other
  arguments; not for a celled call, whose fallback passes every argument's node. With
  `(dpb new (byte s p) n)` classified through `expandDpb` and `inlinableDefuns` grown to a
  fixpoint, ironclad's `ub32ref/be` substitutes whole into `fill-block-ub8-be`.
- Pinned by the fuel budget in
  `WasmLispCompilerIntegrationTest.compileInlinableDefunsFuseWithoutChangingResults` (a
  SHA-256-shaped compression, 61.0 M against 95.5 M with shadowed round variables) and the
  exact-locals program in `.fusedLocalFunctionsAndUnboxedLocalsMatchTheGenericPath`. In a program
  holding `eval` a celled root proves no range and no celled site is free of bails; "A leaf
  compiled twice" recovers it.

## The low bits a consumer keeps

A subtree under a non-negative literal `logand` mask, a power-of-two `mod`, a signed field or a
packed store (`Site.kept`) is computed wrapped: `emitFastWrapped(node, kept)` owes its consumer
the `kept` low bits, and what is above them is anything. `+ - *`, the bitwise operations and a left
shift pass that on; a right shift by a literal `k` asks for `kept + k` bits, where that is 64 at
most. A mask or a field that keeps all of them is nothing to emit, nor is one its operand's range
is inside (`Masked.redundant`).

- **A 32-bit rotation is one `i32.rotl`** (`rotation`): `(logior (logand (ash x s) #xFFFFFFFF)
  (ash x (- s 32)))`, in either order, `logxor` too, over an `x` whose range is the field. Both
  shifts must name one node, which an inlined body's parameter is. Where 32 bits or fewer are kept
  the left shift needs no mask; under `(%mask-signed-field 32 ..)` the value is the field read
  signed. Java's `x << s | x >>> 32 - s` is not one: its right side is `(logand (ash x (- s 32))
  mask)`.
- `#xFFFFFFFF` is `i32.wrap_i64; i64.extend_i32_u`: 2 B against 7, and no constant to load (x86-64's
  `and` has no such immediate).
- **A range speaks of what `emitFast` computes**: a step it takes for checked is not one under
  `emitFastWrapped`. So what a range decides (a mask that is nothing to emit, a rotation's right
  side) emits its operand by `emitFast`; a rotation's field that is itself masked to 32 bits is
  the exception. `wrappedBails` / `opBails` mirror the choices.
- **At the size level a signed field its operand's range is inside is written all the same**
  (`emitSignedField`): `i64.add; i64.extend32_s` and the box are the run every int step of a Java
  program shares, a call, and functions the same but for a callee are one (`WasmOperandParams`). A
  byte's or a short's step without the extension is a run of its own: spring-di 1,060,922 ->
  1,061,142 B, `OpInc.getValueInternal` and `OpDec`'s two bodies of 526 B where one stood; with it
  1,060,773. A field inside one that keeps no more bits goes at every level (written too: 1,060,813).
  Pinned by `WasmLispCompilerTest.theSizeLevelShrinksTheModuleAndTheDefaultLevelIsTheBareFlag`.
- **The trap**: a mask under a right shift drops a carry. `(ash (logand (+ x y) #xFFFFFFFF) -28)`
  into an octet needs 36 bits and keeps its mask. Pinned with the rotations, on every backend, by
  `DeclaredIntegerProgram`'s `turns`; the fuel of a compression by
  `compileInlinableDefunsFuseWithoutChangingResults`.

Measured 2026-12-25 (wasmtime 51, 45 alternating rounds of 10 PBKDF2 derivations, load 4): CPU
0.534 -> 0.472 s, ratio 0.879 [0.875, 0.890]; `update-sha256-block` 16,607 -> 8,975 B, 2,036 masks
-> 36. By hand edits of the module the rotations alone are 5-7% and the masks the rest; the same
block in i32 throughout is no faster. 100,000 SHA-256-shaped compressions 49.3 M fuel -> 41.2 M.
Raw / `gzip -9`: the PBKDF2 component 665,158 / 160,585 -> 648,221 / 159,844, `ironclad-demo`
718,708 / 173,708 -> 701,742 / 173,038, `md5-demo` 122,313 / 35,644 -> 117,244 / 35,289; hello-clack,
`http/Server.java`, zlib, jzon and cl-ppcre 15 to 90 B smaller raw, `gzip` -33 to +53. At `size`:
`ironclad-demo` 265,188 / 128,400 -> 264,902 / 128,271, spring-di 1,060,922 / 627,059 -> 1,060,773 /
626,916, `http/Server.java` 108,495 / 58,507 -> 108,483 / 58,497, hello-clack and httpbin 3 B.

## A value first used in two arms

**A raw local's value is a pure expression to the engine, and Cranelift computes a pure value
where it is first used: first used in the two arms of a branch, it is computed in both, and
again by whatever follows, since neither arm dominates that.** An exact local's expression runs
through every assignment since its last join (a whole unrolled compression), so each such
branch repeats all of it. Fuel is blind to it -- the wasm is the same instructions -- and the
guest profiler too; the function's machine code and the CPU time are not.

- **Found 2026-12-24** (wasmtime 51, Xeon E5-2697A v4): ironclad's `update-sha256-block` stores
  its eight registers through `(setf (sha256-regs-a regs) ..)`, whose expansion asked `stringp`
  of the vector around the store. The 64 rounds stood 16 times in the function (the round's one
  `shl $0x1a` 1,000 times in 361 KB of machine code), eight of them on the path taken. Single-armed:
  51 KB, 16,384 blocks 150 -> 55 ms of CPU, a PBKDF2 derivation of 4096 rounds 255 -> 130
  (alternating runs, load about 30).
- **The stores are single-armed where a declaration pins the vector**: `nonStringArefStore`
  (both backends) writes the `%aset` of `(setf (aref v i) x)`, of a `(:type (vector ..))`
  struct accessor's place (`LispMacroExpander.typedVectorSlotPlace`) and of each pair of a
  `setf` of several (`setfPairs`: split before the expansion, which expands the pairs out of the
  backend's sight).
- A site that can bail has the same two arms, its fast path and its fallback: the snapshot
  barrier ("Ranges, and sites with nothing to bail on").
- **Not closed**: an undeclared variable's `(setf (aref v i) x)` keeps the arms, and so does any
  branch of a program whose two arms read a long raw chain first. A barrier at each would cost
  every program its bytes; none was measured in a hot path yet.
- **How to see it**: a function's machine bytes over its wasm bytes (`nm -n` of the `.cwasm`
  beside `-Drontolisp.wasm.debug-func-sizes`) -- 2.4 for a fused body, 5 to 8 for code over
  references, 16 for the repeated compression -- and the count of an instruction a round has
  once in `objdump -d`.
- Pins: `testsupport/DeclaredIntegerProgram`'s `mix` (its accessor stores, one pair and two to a
  `setf`, compile to the bytes of the `aref` spelling at default and size:
  `WasmLispCompilerIntegrationTest.fusedLocalFunctionsAndUnboxedLocalsMatchTheGenericPath`,
  `JvmLispCompilerTest.aDeclaredIntegerLeafIsCastAndAMethodWithNothingElseToBailOnHasNoFallback`).

## Declared leaves

- **A declared leaf has no bail** (`ExprLeaf.trusted`): a variable a declaration gives an integer
  range within i64, or a `(the spec X)` leaf, unboxes checked against the range, trapping on
  contradiction (`emitTrustedUnbox`; [declarations-type-checks.md](declarations-type-checks.md),
  "Declared integer ranges"). A site over such leaves and wrapped or range-proven steps has no
  fallback.
- **A `length` is a leaf with nothing to bail on** (`answersLength`, `exprLeaf`, the speed levels,
  2026-12-25): what it answers is an i31 whatever it measures (`_seq_len` and the inline arms
  box an `array.len` or a count with `ref.i31`; the run time itself unboxes one by the cast), so
  its unbox is the cast alone (`emitTrustedUnboxOf`: 8 B where a trusted 32-bit read is 19 and
  an undeclared leaf's guard 33 with the site's fallback behind it), its range `[0, 2^30 - 1]`
  for the steps over it, and a range trap only where a `the` leaves a length out. Also a
  store of one into an exact local (`compileRawStore`) and `knownRange`, which a loop's count
  reads ([wasm-counted-loops.md](wasm-counted-loops.md)). **Not `valueRange`**: a binding of a
  proven range is exact whether or not it is read raw, and every `(let ((n (length s))) ..)`
  would be one. Not where the program defines `length` (`Ctx.userDefunNames`). Java's
  `s.isEmpty()` is `(= (length s) 0)`, compared as references ([eq-numbers.md](eq-numbers.md)):
  a defun of it 67 -> 29 B. spring-di -26,511 B / -2,722 gzip (some 1,870 two-armed reads the
  cast).
  **Not at `--optimize=size`**: a site there is a byte or two either way and the runs' outliner
  picks other runs over it -- hello-mvcfn +57 B, hello-servlet +12, httpbin +2 with it. Pins:
  `WasmLispCompilerTest#aLengthSiteDoesNotCarryItsOwnCopyOfTheSharedDispatch` (`=` against a
  literal the bytes of `eql`, 305 more before; a `dotimes` to a length the bytes of one to a
  declared count, 738 apart before), `testsupport/DeclaredIntegerProgram`'s `spans`.
- **A shift by a counted range is one i64 shift** (left within `[0, 62]`, wrapped under a mask
  within `[0, 63]`, right within `[-63, 0]`): Java's `(logand n 31)` counts. The order guards
  treat a count whose range fits an i32 as non-signalling, a divisor whose range excludes 0 as
  non-zero.
- **`logand`, `logior`, `logxor` stay in the narrowest signed field holding every operand**
  (`bitwiseRange`, fused ranges and `valueRange` alike): an `int`'s `|=` stays an `int`.
  `valueRange` reads `%mask-signed-field` as its field, so a binding assigned one is exact.
- **An order boundary with nothing to check is no boundary** (`planOrder`): its probe could
  never run.
- **A Java `long >>>` by a computed count is one `i64.shr_u`** (`%ushr`, the JVM's twin,
  [jvm-int-fusion.md](jvm-int-fusion.md), "Unsigned shift"): the 2^64 - 1 literal had declined
  `(logand x 2^64-1)` to a leaf. 100,000 shifts of negative values 140-160 M fuel -> 20-25 M; a
  SHA-512 digest reused for 20,000 messages 707-889 -> 166-308 ms; the `java-spec.yaml` corpus
  4,907,785 -> 4,903,980 B (component 4,917,959 -> 4,914,154). Pinned by the fuel budget in
  `WasmLispCompilerIntegrationTest.aMaskedSignedFieldAnswersTheSameFusedUnfusedAndAsAComponent`.
- **A masked signed field over a lone leaf it cannot bail on is fused** (unfused it is the inline
  lowering, `expandMaskSignedField`); over a leaf that can bail it declines. The JVM fuses every
  such field ([jvm-int-fusion.md](jvm-int-fusion.md)).
- Numbers: [java-frontend.md](java-frontend.md), "Numbers".

## Quotients of two integers

**`(truncate a b)` and `(floor a b)` whose operands read no leaf that can bail are an operation
of the tree** (`emitQuotient`): `i64.div_s`, and for `floor` one step down where the exact
remainder differs in sign from the divisor. `(values (floor a b))`, Java's `floorDiv`, reads as
its `floor`. A literal divisor is an `i64.const` (Cranelift multiplies).

- **A divisor whose range holds 0** is tested and calls `_div_zero` (`unreachable` outside EH
  mode), the generic division's report; `signalsOnIntegers`, the order guard (`pendingGuard`,
  `divides`) and the fold treat a quotient as `mod`/`rem`.
- **`MIN_VALUE / -1`** (2^63, and `i64.div_s`'s trap): where the ranges hold it, a bail; under a
  mask (`emitFastWrapped`, Java's `long` `/` and `floorDiv`) the negation, which wraps to the
  bits the mask keeps. An `int`'s range never holds it.
- **The fallback** is the unfused quotient (`WasmIntConvCompiler.emitQuotientOfSlots`:
  `_big_fdiv` for two exact integers, float and ratio arms otherwise, no i31 arm).
- **Over a leaf that can bail it stays a leaf** (`readsBailingLeaf`; classification rolls back
  what its operands registered): unfused it divides two i31s inline (`.kb/linalg-simd.md`, "Two
  integers"), while fused its generic division went into the fallback and every order probe and
  grew functions (`gguf::%type-bytes` 598 -> 919 B), bignums bailing every time.
- Measured: one `long` `a / b` 715 -> 102 B; `DivLoop`
  1.80 -> 0.67 s; no function grew.
- Pins: `testsupport/DeclaredIntegerProgram` (`quot`, `qf`: `MIN_VALUE / -1` masked at 32 and 64
  bits and exact, a zero divisor, a float and a ratio through the fallback; JVM, P1 and the
  component), `FastPathEvaluationOrderFixture` (a zero divisor before a later leaf, a symbol
  dividend), ci-spec `declared-integer-ranges-answer-what-undeclared-code-answers`, java-spec
  `a-long-wraps-at-64-bits` (`Long.MIN_VALUE / -1` and `floorDiv` of it).

## A leaf compiled twice

**A leaf defun runs nothing that can run user code, so what holds when it starts holds until it
returns.** `WasmLeafVersioning` compiles such a body twice into one function: `if` every
assumption holds, the body compiled on them, `else` the body written for its bytes
(`Ctx.declinesSpeedTrades`, as `--optimize=size` does, so the cold copy stays small). The test
runs once per call, at entry.

- **The assumptions**: every cell of an inlinable defun the body may call is empty
  (`Ctx.uncelled`), and every constant of `Ctx.leafConstantArrays` it names holds a packed vector
  of its kind at least as long as its definition's (`emitHoldsVector`) -- `constantArrays`'
  analysis in a program that CAN name a variable at run time, `defconst`'s unfolded
  `(if (boundp 'n) (symbol-value 'n) V)` counting as a definition.
- **The leaf** (`Scan`; anything unknown is no leaf): sequencing and binding special forms,
  `dotimes`, `PURE_OPERATORS`, calls of inlinable defuns, and a `funcall` of a let-bound `lambda`
  nothing assigns. An error a helper signals never returns into it (no correctable operator offers
  a restart). A quoted aggregate is refused: one site compiled twice would hold two constants.
- **Each `lambda` registers once**: `flet` expansions are memoized (`Ctx.fletExpansions`), so both
  copies meet the same conses and share a funcId (`Ctx.lambdaRegistrations`).
- Measured: `update-sha256-block` with `eval` 156 KB -> 60 KB; ten 4096-round derivations
  3.7-4.1 s -> 1.34-1.53 s, as fast as without `eval`. SCRAM logins in [asdf.md](asdf.md).
- Pinned by the `eval` leg of the compression fuel budget in
  `WasmLispCompilerIntegrationTest.compileInlinableDefunsFuseWithoutChangingResults` (62.1 M, the
  no-`eval` budget; fuel cannot see the table half, whose cost is machine code), the `eval` leg of
  the exact-locals program in `.fusedLocalFunctionsAndUnboxedLocalsMatchTheGenericPath` (a table
  read before its definition takes the cold copy), and ci-spec
  `a-defun-written-through-a-computed-name-answers-the-new-definition` (`cwn-mix32` and
  `cwn-double32` are leaves: the replacement through the cold copy).

## The size level: the smaller emission of each site

**Invariant: in a function written for its bytes (`Ctx.prefersSize()`: every one under
`--optimize=size`, a speed-0 one and a leaf's cold copy at the speed levels) a site is fused exactly
when its fused emission is strictly smaller than its unfused one, measured in the body being
written** (`WasmSizeChoice`). No other body measures. `tryCompile` (value), `tryCompileCompare` (the i32 truth; the box is the
caller's either way) and `tryCompileRaw` (a packed store's value) each hand over their caller's
unfused path; each trial writes into the body, is measured (an i64 local reference at its final
width, not its 3-byte placeholder) and taken back (`Mark`: bytes, locals, i64 references,
scratch locals), and the winner is written for real.

- **A trial compiles no user code.** Every compound leaf form (`ExprLeaf.expr`,
  `ArefLeaf.arrayExpr`, and the operand under each `the`) is read from a placeholder local in
  both trials (`WasmExprCompiler.compileExpr` asks `WasmSizeChoice.placeholder` first), so what
  is measured is what differs. **Each placeholder must be read exactly once per trial**, else the
  site stays unfused: a compiler reaching a leaf past `compileExpr` (an f64 operand compiled raw)
  measured the leaf's whole code on one side only, and the first cut fused sites 50% larger.
  A leaf form outside the site's own form (a substituted body's) or naming `lambda`/`flet`/
  `labels` stays unfused; a trial that registered a lambda anyway throws (a lambda cannot be
  taken back).
- The unfused trial re-enters the dispatch (`WasmExprCompiler.compileDispatched`) with the entry
  point declining that one form (`WasmSizeChoice.declines`, by kind and identity); nested sites
  measure themselves. A choice is remembered per body by kind and form, so a nested site is
  measured once, not once per enclosing trial.
- The speed levels' heuristic gates (a lone operation over plain leaves) do not apply: the
  measurement decides. The both-plain-leaves comparison stays unfused, and a raw subscript
  (`tryCompileRawSubscript`) and the unboxed locals stay declined: a local's choice is per
  binding, over a body that is user code, so no trial can measure it.
- What it measures is the site, not the module: the `_fx_*` helpers a fused site keeps and the
  helpers an unfused one keeps are not counted, nor are the later passes. Measured where it
  matters, the module (ci-spec corpus, P1).
- Measured 2026-11-25 (`--optimize=size`): `hello-java` 5,000 -> 3,331 B (default 3,956);
  `examples/java/http/Server.java` 444,990 -> 430,192; ci-spec corpus 13,162,417 -> 13,155,486,
  compile 63.0 -> 69.7 s. The unboxed locals on top (exact and declared, declared parameters):
  `hello-java` 3,198, `Server.java` 429,371, the corpus +4,215 against fusion alone -- not taken.
  size-report: no row grew raw; the Java Servlet and WebMvc.fn rows -35 to -47 KB (gzip -1.7 to
  -2.9 KB), `zlib` -52 B; every clack Worker -17 B from one comparison
  (`(< (raw) 22)` raw instead of boxed through `_rat_cmp_bits`), its gzip moving -61 to +8 B.
- **A no-bail site whose every leaf is an exact raw local's read reads the slots directly**
  (`evalLeaves`): no leaf assigns or observes another, so the per-leaf snapshot copy (`get`/`set`
  i64, 4 B) is skipped. **A negated condition on a no-bail comparison of raw locals and constants
  emits the complemented i64 opcode** (`i64.ge_s` for `<`, `i64.ne` for `=`, no `i32.eqz`):
  `WasmIfCompiler` tests the test's falsehood, and with no fallback the mask has no unordered
  float to keep it a complement. **Only that direct-raw shape** (`directRawCompare`): folding the
  negation of every no-bail compare broke the instruction runs `WasmOutliner` shares between a
  component's computed compare and other sites (reflection `--optimize=size` +2 B, logging +12 B);
  a bailed site and any computed operand keep the plain compare and the caller's `eqz`. Together
  with an exact declared binding at size (`.kb/wasm-unboxed-locals.md`), each arm-search node is
  `local.get i64; i64.const K; i64.ge_s; if`, 8 B against the generic wrapper's 12; pinned by
  `WasmLispCompilerTest.theSizeLevelShrinksTheModuleAndTheDefaultLevelIsTheBareFlag`.
- **The size level's box and trusted unbox are calls** (and a cold copy's: `speedTradesEnabled`
  false): a root boxes through `_int_new`, which makes the i31 test itself, where the speed levels
  test inline (~22 B a site); a trusted leaf past the fixnum range reads through `_fx_val`,
  not ok trapping as the cast would, then its range check (~36 B a site inline). A byte, short
  or int field (`%mask-signed-field` 8 / 16 / 32) is `i64.extend8_s` / `16_s` / `32_s` at every
  level, where two shifts were four instructions. Measured 2026-12-07 on spring-di: Preview 1
  5,789,454 -> 5,770,038 B, `--optimize=size` 4,812,338 -> 4,652,683 (gzip 1,269,728 ->
  1,233,161), the component at size 4,798,162 -> 4,631,410; size-report's Java rows -5 to
  -17 KB, every other row byte-identical; the ci-spec corpus -46 B (default) / -578 B (size).
  The machine code of `--native` grew 8,160 B on the same module (Cranelift's choice of
  registers around the sign extension; the raw module is what this level minimizes).
- **The size level's trusted read and its two traps are one function a reader and width**
  (`am.ik.wasm.WasmCheckedReads`, in front of the sink, 2026-12-07): `call _fx_val; i32.eqz;
  if unreachable end; local.tee T; i64.extendN_s; local.get T; i64.ne; if unreachable end` is
  `call W; local.set T`, made where its sites pay for it -- spring-di's 3,945, 17 B each:
  `--optimize=size` 3,173,811 -> 3,107,859 B (gzip 1,173,982 -> 1,163,608), the Spring Worker
  13,683,558 -> 13,645,166 (2,892,188 -> 2,887,106), size-report's Java Worker rows -2.3 to
  -7.4 KB. The default level keeps its inline i31 test.
- **The speed levels' trusted read keeps its i31 arm and calls one function a struct and width
  for the boxed one** (`am.ik.wasm.WasmBoxedReads`, at the default level over the shaken module,
  where the size level runs `WasmBracketedCalls`, 2026-12-24): `local.get S` (or the `local.tee S`
  the peepholes made of the emitter's store and read)`; ref.test (ref i31); if (result i64) .. else
  local.get S; ref.cast (ref $bignum); struct.get; the field's trap end` is, behind that first
  instruction, `block (eqref -> i64) block (eqref -> eqref) br_on_cast_fail 0 eqref (ref i31);
  i31.get_s; i64.extend_i32_s; br 1 end call W end`: 20 B where 36 stood, the local's two other
  reads gone. The trap's temporary is written behind the site only where something outside a site
  reads it. **In front of the shake the sites of functions it drops made a function pay that the
  module's own did not** (a program of two 64-bit sites grew 3 B): the count is the shaken module's.
  **The trade is the boxed arm's alone**: a value past the i31 range, which `_int_new` made in a
  call and an allocation, pays one more call where it is read. Measured (`wasmtime` 51
  `run --allow-precompiled`, user + sys, the runs taken in turn, load 50-65 of 64): a loop reading
  only values within the i31 range 5 % less CPU (the least and the median of 9), one reading only
  values past it +9 % (the least of 21; median +12 %), a program over `HashMap`, `TreeMap`, a sort
  and `StringBuilder` the same within its noise. On spring-di (raw / gzip -9, a tree of
  2026-12-24): default 2,933,685 / 939,142 -> 2,853,106 / 926,302 alone, -> 2,823,773 / 921,524
  with the fold's two rules ([wasm-ref-type-fold.md](wasm-ref-type-fold.md)); none of its 4,032
  32-bit and 560 64-bit sites is left. The programs:
  `.todo/artefacts/o03-spring-di-the-wasm-as-small-as-it-goes/`. Pin: `WasmBoxedReadsTest`.
  **A leaf's guard that bails is the same blocks** (2026-12-25): the boxed arm `ref.test (ref
  $bignum); i32.eqz; br_if D; ..; ref.cast; struct.get` is `call W; br_if D`, `W` of type
  `(eqref) -> (i64, i32)` answering the field and 0, or 1 for what is neither kind; the branch
  takes no operand, so the field's place on the stack goes with it, and `D` counts the one
  block as it counted the `if`. 22 B behind the first instruction where 31 stood, a dual
  local's shadow arm included. spring-di's 985 sites: 2,451,708 / 895,027 -> 2,432,987 /
  893,548 (the locals the arms read twice go with them); its size module holds 25 such reads
  and is not passed through.
- Pinned by `WasmLispCompilerTest.theSizeLevelShrinksTheModuleAndTheDefaultLevelIsTheBareFlag`
  (masked 32-bit fields over trusted leaves: no larger at `size` than at `default`; 3,299 against
  1,044 before) and
  `WasmLispCompilerIntegrationTest.theSizeLevelTakesTheSmallerEmissionOfEachSiteWithoutChangingAnyResult`
  (the same answers at both levels). The order fixture runs at every level.

## When fusion does NOT trigger (and must keep not triggering)

- Under `--optimize=size`, a site whose fused emission is not strictly the smaller ("The size
  level: the smaller emission of each site"), and every site in a body under `--report-locations`.
- A single fusable op with neither a raw-reading leaf nor a literal operand: it calls
  `_rat_add`/`_rat_sub`/`_rat_mul`, whose i31 head (below) makes it fast; behind `integerp` tests
  of both operands it is a fused tree over two exact locals ("An integer test compiled twice").
- More than **64 ops or 32 expression leaves** (the tree is emitted twice;
  `.kb/wasm-function-body-size.md`).
- A node whose immediate argument is a literal double (`hasDoubleLiteral` f64 path), ratio or
  bigint, or in scope of a float declaration an operand it proves a double
  ([wasm-unboxed-locals.md](wasm-unboxed-locals.md), "Declared floats").
- Async resume bodies (`ctx.asyncResume != null`), and a call to an asyncMode
  `rontolisp:async-defun` -- never in `Ctx.inlinableDefuns`, because a call must answer the
  `TYPE_FUTURE` its state machine builds (`.kb/async-await.md`).
- Division (`/`) is never fused (exact ratios).
- A `floor`/`truncate` over a leaf that can bail ("Quotients of two integers").

## The generic helpers' i31 head (the unfused single op)

**Invariant: `_rat_add`/`_rat_sub`/`_rat_mul` answer two i31 operands exactly as their `_big_*`
path would, before any dispatch, and `_rat_cmp_bits` compares them.** At every level
(`WasmRatioRuntimeBuilder.buildRatBinaryBody`) each opens with
`if (a is i31 & b is i31) return _int_new(a op b)` in i64 (exact: `|a|,|b| <= 2^30`). Without it
an unfused `(+ a b)` over boxed operands (every recursive `(+ (f ...) (f ...))` tail) paid
`_rat_add -> _big_add -> _int_val x2 -> _int_new`; a head in `_big_add` alone does not close the
gap, the `_rat_add` hop is the other half.
- `--optimize=size` takes it too even though it costs the type-test fold its `_rat_add` ->
  `_big_add` forwarder (.kb/wasm-ref-type-fold.md "What follows it"): fusion is off there, so
  every `+` comes here (`http_headers` 28,126 -> 22,200 B, `.kb/proxy-wasm-sdk.md`; +102 B on
  `zlib`).
- **A comparison of two plain operands has the head at its site**
  (`WasmComparisonCompiler.emitUnfusedCompare`, speed levels, value and test positions): both
  operands in temps, two `br_on_cast_fail` to i31 and the i32 compare, the generic comparison
  behind them. The both-plain-leaves shape stays out of `tryCompileCompare` (its fallback would
  be this again, twice the bytes). 38 B a site; `sorting.star` 4.28 -> 4.01 s, modules 0.7-0.8%
  larger. The call it saves spills the live references around it, which the helper's own head
  cannot buy back.
- Tests: `WasmRatioRuntimeBuilderTest`,
  `WasmLispCompilerIntegrationTest.theGenericArithmeticHelpersAnswerEveryTierThroughTheirI31Head`
  (tier boundaries at every level, SBCL output, the five comparisons of two parameters too),
  ci-spec `eql-of-a-literal-and-a-literal-evaluated-twice` (the comparisons).

## An integer test compiled twice

**Invariant: `(if (and (integerp a) (integerp b) rest..) then else)` answers what it answers
compiled once.** At the speed levels `WasmFixnumVersioning` emits it twice: `block $end {
block $else { block $miss { each variable `br_on_cast_fail $miss i31` into an i64 local; rest
(complemented) `br_if $else`; then; `br $end` } drop; test (complemented) `br_if $else`;
then; `br $end` } else }`. In the first copy each tested variable IS an exact unboxed local of
the i31 range (`RawLocal.exact`, `.kb/wasm-unboxed-locals.md`; it leaves `Ctx.locals` for
`Ctx.rawLocals` for the rest of the test and the then-arm), so every raw-local consumer reads it:
a fused leaf with no guard, `+` of two such as `i64.add` with nothing to bail on, a comparison
raw, a subscript with no type check (`answersInteger`). The second copy is the `if` as written.

- **Why**: every operator reading the variable asked the test again (a type test is about a
  dozen instructions, below), and a single operator over two plain variables is no fused tree,
  so `(if (and (integerp a) (integerp b)) (+ a b) ..)` was six `ref.test`s and a CALL of
  `_rat_add`. That is what the Starlark lowering writes for every operator over possible ints
  (`.kb/starlark-frontend.md`, "What the lowering knows").
- **Which variables**: an `integerp` argument that is an ordinary local (no cell, not special,
  not unboxed already) the copied forms neither assign nor capture.
- **Which sites**: copied forms within `MAX_COPIED_CONSES` (emitted twice). Not at
  `--optimize=size`, under `--dynamic`, in an async body or at top level, and not inside the
  second copy (`Ctx.declinesFixnumVersions`), so a nest is copied once per level, not `2^depth`.
- **Every position**: value, tail, effect, and a TEST: `WasmConditionCompiler` compiles
  `(if a b c)` in a test as `a; if (result i32) [b as a test] else [c as a test]` (`tryCompileIf`)
  instead of boxing the value, so Starlark's `if n < 2:`
  (`(if (if (integerp n) (< n 2) (generic n 2)) ..)`) stays raw.
- **A literal `mod`, `rem` and `*` is inline in a fused tree** (`emitInlineLiteralOp`):
  `(rem a k)` with `k > 0` is `i64.rem_s`, `(mod a k)` adds `k` to a negative remainder
  (`r + ((r >> 63) & k)`), `(* a k)` with `|k| <= 2^31` bails unless `a` is within i32. Why: the
  helper's divisor is a variable to the engine, a 64-bit division where a constant is a
  multiplication (30,000,000 `(mod i 7)`: 0.63 -> 0.35 s).
- Measured: `fib.star` 0.36 -> 0.16 s,
  `loop.star` 0.62 -> 0.39.
- **What an instruction costs is how many there are.** `wasmtime objdump --filter
  'function[N]' m.cwasm` prints a function's machine code, what to read when the guest profiler
  is not believable. On wasmtime 49 x86-64 a struct `ref.test` / `br_on_cast` of a
  `(ref null eq)` is about twelve instructions and four loads (the heap base reloaded at every
  test); an i31 test is one `test`; `array.get` by a CONSTANT index some fifteen; a reference live
  across a never-taken call is still spilled to its stack-map slot and reloaded.
- Tests: `WasmLispCompilerIntegrationTest.theGenericArithmeticHelpersAnswerEveryTierThroughTheirI31Head`
  (the `v`-functions: every position, a variable assigned, captured and rebound, every tier and a
  non-integer through both copies, the literal operations past each boundary; every level, SBCL's
  output) and ci-spec `an-if-over-integerp-tests-answers-for-every-tier` (the four backends).

## Mechanics

`WasmIntFusionCompiler` (classify -> collect leaves -> emit fast + fallback), hooked ahead of
`WasmExprCompiler`'s per-op compilers. The fallback hands `--report-locations` each operation's
source (`Site.source`, `bodyOwner`; [error-handling.md](error-handling.md)). `WasmFxRuntimeBuilder`
builds the `_fx_*` helpers, always present like the limb runtime; their types are the module's
first multi-result function types.

**Profiling trap**: wasmtime's guest profiler attributes samples inside a LARGE function to small
CALLEE functions (a 60k-instruction fused body shows ~0 self, a tiny accessor an impossible
30-60%): it samples at function entries and loop back edges, so the time before a call is the
callee's. Its `<wasm function N>` counts the defined functions only: add the module's imports to
read N against `-Drontolisp.wasm.debug-func-sizes` or `wasm-tools print` (2026-11-29). Wall-clock
A/B against a standalone reproduction is the reliable oracle; fuel (`wasmtime run -W fuel=N`, the
least N that completes) the deterministic one. **A sampler
that does not**: a
`ptrace` PC + frame-pointer sampler named through `wasmtime run --profile=perfmap`; per-instruction
samples go beside binutils' `objdump -d` of the `.cwasm` (`wasmtime objdump` stops at a
function's first `br_table` jump table). No `perf` needed. A precompiled `.cwasm` names its
functions by its own symbols (`nm -n`: `wasm[2]::function[N]`, the core module's index, imports
included), so a sampled `rip` in its mapping needs no perf map. Findings:
`.kb/starlark-frontend.md`, "Where the time is"; "A value first used in two arms" above.

## Tests

`WasmLispCompilerIntegrationTest.fusedIntegerExpressionTreesMatchTheGenericPath`,
`.fusedLocalFunctionsAndUnboxedLocalsMatchTheGenericPath`,
`.fusedComparisonsAndRawLeafStoresMatchTheGenericPath`,
`.theSizeLevelTakesTheSmallerEmissionOfEachSiteWithoutChangingAnyResult`,
`.arefChecksItsArraysRankAndItsSubscriptsType` (every level, P1 and component); ci-spec
`fused-integer-expression-trees`, `flet-fusion-and-unboxed-locals`,
`fused-comparisons-and-raw-leaf-stores`. The order: `FastPathEvaluationOrderFixture`
(`.fastPathsKeepTheInterpretersEvaluationOrder`, every level, P1 and component) and ci-spec
`fast-paths-keep-the-evaluation-order`.
