# WASM counted loops (`dotimes`, and a `let` + `while` induction variable)

**Invariant: a counted loop's induction variable is an `i64` slot with NO boxed shadow,
and the eligibility scan is the whole proof that nothing can observe it any other way.**

Two entry points, wasm-GC backend only (Preview 1 AND `--component`; interpreter, JVM and
`--no-gc` keep the `LispMacroExpander.expandDotimes` expansion):

- `WasmDotimesCompiler` — `dotimes`, emitted whole: over a LITERAL bound; at the speed levels
  also over a count of known range and over any other count tested where the loop starts
  ("A count of any other form").
- `WasmCountedLoopCompiler` — a `let` binding a `while` in the body steps, which is what
  `loop`'s numeric `for` head lowers to ([loop-iteration-heads.md](loop-iteration-heads.md));
  `WasmLetCompiler`/`WasmWhileCompiler` still emit the loop, only the REPRESENTATION changes.
  Over a literal bound; at the speed levels also over a variable ("A variable limit").

**Not gated on `--optimize=size`** (unlike [wasm-int-fusion.md](wasm-int-fusion.md) and
[wasm-unboxed-locals.md](wasm-unboxed-locals.md)): the loop head always shrinks AND always
runs faster. `(dotimes (i 1000000))` is a 203-byte module, was 1,987; no overflow check on
the step and no range test on a read, the literal bound deciding both statically.

## The counted `RawLocal`
`ctx.rawLocals` holds `WasmIntFusionCompiler.RawLocal.counted(slot, lo, hi)`, whose `shadowSlot`
is `-1` (a counted local has no shadow; the exact flavour has none either but is assignable,
`.kb/wasm-unboxed-locals.md`). `[lo, hi]` is every value it takes -- `[0, count]` for `dotimes`,
start to one step past the bound for the `let`+`while` head (`Induction.lo`/`hi`) -- and the
fused sites read it: `(- i 2)` over `i` in `[16, 65]` is a plain `i64.sub` with no overflow check
and no i31 test before the read it indexes (`.kb/wasm-int-fusion.md`, "Ranges, and sites with
nothing to bail on"). Reusing that map is what makes
shadowing, `defvar` collision and Lisp-2 resolution work with no new rules
(`WasmExprCompiler.compileSymbolRef`, `WasmLetCompiler`).

`evalLeaves` takes the counted slot as the snapshot itself; the other no-shadow sites ask
`shadowed()` and treat the exact flavour alike: `emitLeafUnboxes` does nothing, `emitFallback`
and `emitRawLocalBoxedRead` box by range (`i32.wrap_i64; ref.i31` for a counted one);
`WasmSetqCompiler.compileForEffect` calls `WasmCountedLoopCompiler.compileStep` on `counted()`
(one `i64.add`). `compileRawStore` **throws** on a counted target and `compileStep` throws on
any value shape that is not the proven step, so an assignment the scan missed fails the
compile loudly. The i64 slot comes from `ctx.nextI64Local` with the watermark restored after
the body.

## Eligibility
Anything failing falls back to the ordinary representation.

- `dotimes`: the COUNT is a literal integer in `[0, 2^30 - 1]` — the count, not just the
  last index, since the result form sees the variable holding it.
- `let`+`while` (`WasmCountedLoopCompiler.analyze`, run on every `let` and looking at the
  WHOLE form, since `loop`'s head presents as the outermost binding with the `while` several
  bodies down): init a literal integer within `±(2^30 - 1)`; the only assignment is
  `(setq VAR (+ VAR n))`, `(+ n VAR)` or `(- VAR n)` with a literal non-zero `n`, as a DIRECT
  element of a `while` body list (statement position is the only assignable position); that
  `while`'s test bounds the variable against a literal integer, under any number of `not`s,
  possibly as one conjunct of an `and` (recursion into `and` only on the POSITIVE side); and
  both the init and ONE STEP PAST the bound must box exactly as an i31, that value being
  observable (`(loop for i from 1 to 4 finally (return i))` is 5). The init, the step's value
  and operands and the test's operands are each read through `the`.
- **A step in a signed field** (`(setq VAR (%mask-signed-field W (+ VAR n)))`, a Java counter's;
  2026-12-30) is the bare sum where the field holds every value the bound leaves the variable
  (`Stepped.holds`); a bound past it leaves the step wrapping, so `for (int i = MAX - 2; i > 0; i++)`
  is not counted. Such a variable is an exact local at the speed levels as it stands, so its loop is
  never compiled twice and it takes no checked range (`Stepped.field`). Java's `pi_approx` at
  `--optimize=size`, whose loop boxed the counter each trip: 1,701 -> 1,419 B with the floats of
  [wasm-unboxed-locals.md](wasm-unboxed-locals.md) ("Declared floats"). A boxed read of the counter
  is 3 B more, so spring-di at that level is 128 B larger by its counted Java loops alone (1,025,484
  -> 1,025,612). Not gated: counting only where the raw uses lead the boxed ones by two gave 51 of
  them back and made a program of small loops 7 larger.
- Both: non-keyword symbol, not special, not duplicated in the binding list, not captured by
  a nested lambda (`FreeVarAnalyzer` / `capturedInLet`).
- Both: **nothing else assigns it.** Every user macro is already expanded, so the
  writing-operator set is CLOSED: `setq`/`psetq`/`setf`/`psetf`/`multiple-value-setq`/`incf`/
  `decf`/`push`/`pushnew`/`pop`/`rotatef`/`shiftf`/`remf` plus the `defvar` family. The scan
  takes each PLACE argument; a place FORM writes its own sub-place (`(setf (aref s i) c)` ->
  `s`), the rest being pure subscript READS, which keeps `(dotimes (i 16) (setf (aref buf i)
  0))` eligible. Any other accessor is treated as writing everything it mentions. The scan is
  blind to lexical scope and quoting, which can only narrow eligibility.
- Both: not in an async body (`ctx.asyncResume` owns locals), not under `--dynamic`, and not
  at top level in a program using `eval` (the ordinary lowering MIRRORS each step into the
  eval global environment via `WasmSetqCompiler.mirrorTopLevelGlobal`). `WasmLetCompiler`
  decides the counted binding BEFORE the dual one; counted is stronger, so it wins.

`WasmComparisonCompiler.tryCompileConditionI32` takes a `negated` request and answers a `not`
by flipping it instead of emitting `i32.eqz`, so the head's `(not (> i limit))` becomes one
bare `i64.gt_s` feeding `br_if`; general win for every `while`/`if` over a negated comparison.

A counted read a float site takes is `f64.convert_i64_s` of the slot
([wasm-unboxed-locals.md](wasm-unboxed-locals.md), "Declared floats").

## A count of any other form (`dotimes`, speed levels)

**Invariant: the counter is counted only where every value it can take is known, and the count
form is evaluated once, inside the `%block`, before the binding.** Not at `--optimize=size`
or under `-Drontolisp.debug.norawlocals`: the limit's unbox and a wide counter's boxed reads
outweigh the generic test and step there (the static shape cost `zlib` and the postgres
examples 31-36 B).

- **Known range** (`WasmIntFusionCompiler.knownRange`: an exact or counted local, a declared
  range, a `the`, interval arithmetic over those, a `length` -- `[0, 2^30 - 1]`, at the speed levels, 2026-12-25:
  `(dotimes (i (length v)) ..)` and `loop`'s `below (length v)` were compiled twice, or left
  dual past the cap; a function of one such loop 4,429 -> 3,691 B): one body, the limit unboxed once
  (`compileKnownRaw`, which traps on a false declaration as every trusted unbox does), the
  counter over `[0, max(0, hi)]` -- wider than i31 when the range is (its reads box by range,
  `RawLocal.counted` takes any range).
- **Anything else** -- `fixnum` included, which proves no bound
  ([declarations-type-checks.md](declarations-type-checks.md)) -- where the body and result
  form hold at most `MAX_VERSIONED_CONSES` (64) conses, make no closure (a body compiled twice
  registers it twice), outside top level and outside a declined copy: `block $dotimes { count;
  block $generic { br_if $generic (not i31); counted loop over [0, 2^30 - 1]; result; br
  $dotimes } expansion over the count's value }`. The second copy reads the value through an
  ordinary local (`__dotimes_countN`) and sets `Ctx.declinesFixnumVersions`, so a nest is
  copied once per level. A count that is an ordinary local the loop neither rebinds, assigns
  nor captures is an exact i31 local over the counted copy (the limit's slot), so a nested loop
  over the same variable takes the known-range shape with no test: matmul's three loops over
  `n` are two copies, not four.
- **Why the cap**: what the counter costs an iteration is constant, what the body does grows
  with it. Bodies seen: mandelbrot's `escapes-p` 54 conses, matmul's outer loop 47; `heat3d`'s
  innermost 181 (six rank-3 `aref`s), left dual.
- **The premise, measured** (2026-12-02, wasmtime 51, hand-edited `escapes-p`, 15 alternating
  runs at load 5-9, medians): as compiled 63 ms; without the snapshot barriers 62; the exit
  test raw over the bound with no sentinel test 60; the step an unchecked `i64.add` with no
  sentinel test or generic arm 37; the bound hoisted 37. Keeping the step's check alone, or
  its shadow store alone, is 37-38: the cost was the generic arm of the dual counter's step,
  a call that can write the shadow, in the loop.
- **After** (wasmtime 51 at load 10-13, Node 24.22 at load 30-67, medians): mandelbrot 63 ->
  34 ms (Node 63 -> 34), 6,499 -> 5,423 B (`escapes-p`'s count is a fixnum at every call, so
  the ref-type fold drops its expansion copy); matmul 1,003 -> 738 ms (Node 1,863 -> 1,457),
  9,034 -> 7,251 B. Kernel fuel (`fusedLocalFunctionsAndUnboxedLocalsMatchTheGenericPath`)
  23.8 -> 19.9 M.
- **Size** (2026-12-02, bench-report, size-report and the examples that compile alone: 193
  programs at each level): default +627,912 B (+0.54%), component +0.48%, `--optimize=size`
  byte-identical; a program whose loops are all literal or none (fib, sieve, clos, bignum,
  tak, collatz, hello_world, pi_approx) byte-identical at every level. Largest: `llm.lisp`
  +9.3%, hiragana's `train.lisp` +7.0%, zlib +2.4%; with no cap the default total was +0.96%
  and heat3d +26%.

## A variable limit (`let` + `while`, speed levels)

**Invariant: a test against a variable bounds the counter only where that variable holds an
integer of known range at every evaluation of the test: a shadowless unboxed local (exact or
counted) the `while` sees.** Not at `--optimize=size` or under `-Drontolisp.debug.norawlocals`
(the dotimes reasons).

- `analyze` takes a literal conjunct first (the rules above, the same bytes), then one against
  a symbol of known raw range: its `hi` ascending, `lo` descending, one step past it within
  `±2^62`. The counter's range need not be i31 (reads box by range). The symbol is resolved in
  the `let`'s scope, so it must not be one of the `let`'s names and must reach the stepping
  `while` only through `let`/`let*`/`progn`/`block`/`%block` bodies that do not rebind it
  (`visibleAt`).
- **`loop`'s head binds its limit after the variable**: `(let* ((i 0) (L n)) ..)` is
  `(let ((i 0)) (let ((L n)) ..))`, which hides `L` from the variable's `let`.
  `compileOverBoundLimit` takes `(let ((VAR LITERAL)) (let ((L F)) BODY..))` whose `F` does not
  read `VAR` and whose body has no leading declaration, does not assign `L` and makes no
  closure: `F` is evaluated first (nothing observable moves: the start is a literal) and
  `(let ((VAR LITERAL)) BODY..)` compiled with `L` an exact local -- unboxed once over
  `knownRange(F)`, else tested for a fixnum and compiled twice like a dotimes count (cap, not at
  top level, not in a declined copy). `F` a variable the body leaves alone is exact over the
  counted copy too (`WasmDotimesCompiler.fixnumCount`): a nest over the same `n` is two copies.
- **A limit bound outside** (`(let ((i 0)) (while (< i n) .. (setq i (+ i 1))))`, and every
  `do` stepping `(+ i 1)` against a variable, `linalg.lisp`'s loops among them):
  `versionedLimit` finds an ordinary local the inits and body leave alone and
  `WasmFixnumVersioning.compileTwice` tests it once, the `let` compiled twice.
- **A declared limit is a raw local, its loop compiled once, where the test counts as a read of it**:
  `DeclaredIntegerTypes.countUses` (and its float twin) goes into a `do`'s bindings, end test and
  results, lists with no operator at their head. A function of one such loop 186 -> 41 B,
  `%replace-runtime-array` 1,778 -> 986 (2027-01-02). `WasmLispCompilerTest`
  `.theSizeLevelShrinksTheModuleAndTheDefaultLevelIsTheBareFlag` pins the `do` to the `while` it
  stands for.
- Cap: the `let`'s forms but the test and the step hold at most `MAX_VERSIONED_CONSES`.
- **Measured** (2026-12-03, wasmtime 51, alternating runs, medians of 7 at load 150-250):
  mandelbrot with `escapes-p`'s `dotimes` as `(loop for i from 0 below limit do ..)` 95 -> 37
  ms, the dotimes 36: the same inner loop (5,426 B, was 5,690; the dotimes 5,423). Sieve and
  bignum (their `do` loops) no change measurable at that load.
  A 3M-iteration `loop`/hand-written/`downto`/nested loop over a variable 16-30 -> 2-3 ms;
  `examples/ml/deep-digits.lisp` 1,615-1,699 -> 1,321-1,586 ms, `nn-vec` 715-768 -> 657-724 ms
  (the `do` share). A Java `for (int i = 0; i < n; i++)` was all i64 already, its counter a
  declared `(signed-byte 32)` exact local; counted (its bound an exact local) its step masks no more.
- **Size** (2026-12-03, bench-report, size-report, the examples' `.lisp` and twelve Java
  mains: 194 programs): default +0.50%, of which the `loop` head alone +0.06% (17 programs)
  and the limit bound outside +0.44%; largest `life.lisp` +22.4% (`print-grid`'s nest over two
  variables), `deep-digits` +20.9%, `blas-matmul` +17.9%, the deep-learning chapters 8-14%;
  sieve -6.1% and bignum -5.3% (their `do` loops: the ref-type fold drops the copy for other
  values), the other bench and size-report programs byte-identical. Component +0.45%;
  `--optimize=size` byte-identical (all 194).

## A counter stepped beside the counted one (`let` + `while`, speed levels)

**Invariant: a binding whose one assignment is a literal step in a `while` has the range the
loop's trips leave it, and the slot that keeps it checks its stores.**
`WasmCountedLoopCompiler.steppedRange`, asked by `WasmLetCompiler` for a binding with no
declaration whose init has a `knownRange` and which the counted analysis above did not take. The
range is the binding's as a declared one's is (`RawLocal.declared`, under its read-mostly-raw
rule, [wasm-unboxed-locals.md](wasm-unboxed-locals.md)): an exact local, each step one compare.

- **The proof.** The `while` is reached from the binding's body through the bodies of `let`,
  `let*`, `progn` and blocks alone, so it is entered at most once a binding. Either its test
  bounds the variable -- against a literal, a raw local, or a limit that path binds and nothing
  assigns, by its init's range -- and then no step leaves the bound by more than a step. Or it
  bounds so another variable the path binds, whose one assignment is a step of the same body
  list: a trip begins only within that bound, a trip that ends has stepped it once and one that
  does not end leaves the loop for good, so the trips are at most `(extreme - start) / step + 1`,
  and this variable is stepped at most once a trip. That is `loop`'s `for i from 0 for j from
  offset to (+ offset 63) by 4` and `for buffer-index from buffer-offset for from-index from
  from-offset below (+ from-offset count)`: all four were dual locals.
- **What it refuses**, each a way the count is wrong: a loop around the `while` inside the
  binding (the trips of every entry add up), a `handler-case`, `tagbody` or `lambda` on the way,
  a limit the body assigns, a second writer, a name the path binds twice, a special variable, an
  init that reads a name the path binds. The counter beside is taken only where the path binds it
  (the outer of two `for` clauses is the one with no limit in every measured loop); one bound
  outside the binding is the lead left.
- **Why the stores are checked.** The inits' ranges are the declarations' (`knownRange`), which
  nothing has checked where the range is computed: with a false one upstream the step traps, and
  so would a mistake in the proof. Never a value outside the range.
- **Not taken: `loop`'s type-spec as the variable's declaration** (`for i of-type (integer 0 16)
  from 0`, written as a `let` of its own under `(declare (type ..))`). It measured the same
  functions (2026-12-24: the PBKDF2 component 1,034,302 -> 1,028,873 B), and ironclad's own
  `copy-to-buffer` is false under it: `buffer-index of-type (integer 0 64)`, which SHA-512 steps
  to 128 over its 128-octet buffer -- `IroncladE2eTest` trapped there on both wasm legs. The
  branch is `#-(or cmu sbcl)`: SBCL, which does check a type-spec (2.2.9 signals `10 is not a
  (MOD 10)` for `(integer 0 9) from 0 below 10`; the probe is in the artefacts of todo 417),
  never compiles it. A type-spec stays discarded ([loop-iteration-heads.md](loop-iteration-heads.md)),
  and the ranges above need none: `from-index of-type fixnum` is exact by them too.
- **Measured** 2026-12-24 (wasmtime 51): ironclad's `fill-block-ub8-be` 2,061 -> 480 B (no
  fallback left in it), `copy-to-buffer` 938 -> 343; the PBKDF2 component 1,034,302 ->
  1,028,445 B (gzip 237,245 -> 236,866), `examples/db/postgres-hello.lisp` as a component
  2,572,494 -> 2,565,259, `examples/asdf/ironclad-demo.lisp` 1,161,016 -> 1,155,159; hello-clack,
  zlib, the Java HTTP server and the ten bench programs the same bytes, and every module at
  `--optimize=size`. 20,000 block fills and buffer copies 229.8 -> 99.9 M fuel (the start-up
  16.8 M); 40 derivations 5.65 -> 5.14 s of CPU (medians of seven alternating runs, load 75-82).
- Pins: `WasmLispCompilerIntegrationTest.fusedLocalFunctionsAndUnboxedLocalsMatchTheGenericPath`
  (the fuel budget, ironclad's false type-spec answering); `testsupport/DeclaredIntegerProgram`'s
  `words` and `beside` (the JVM, P1 and the component: a loop entered three times, a trip that
  leaves before its counter is stepped, a limit the body moves, a pair counting down).

## Tests
- `WasmLispCompilerIntegrationTest.countedDotimesLoopsMatchTheExpandedLowering` (a ratio, a
  float and a bignum count through the expansion copy) + ci-spec `counted-dotimes` (in
  functions: every count tier, a non-number signalling, a `return`, a nest over the counter
  and over the count variable, a count evaluated once and reading the outer binding of the
  variable's name, a wide declared range).
- `WasmLispCompilerIntegrationTest.countedNumericForHeadsMatchTheExpandedLowering` + ci-spec
  `counted-numeric-for` (with the five refusals: assigned, captured, non-integral limit,
  limit at the i31 ceiling, hand-written `let` + `while`; in functions, a variable limit of
  every kind, `to`/`downto`/`by`, a nest, a limit name rebound in the body, a wide declared
  range). Both also run at `--optimize=size`; the test pins a head over a variable to the
  size of the dotimes over it, and a step in a signed field to the bytes of the bare step. The
  Java loops, wraps included: java-spec `a-loop-is-a-while-and-its-exits-are-blocks`.
