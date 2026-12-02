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

Open: a NON-literal `loop` head (`for i from 0 below (length v)`) is still a dual local. A
counted read feeding a float coercion still round-trips through a box
([wasm-shared-coercion.md](wasm-shared-coercion.md)).

## A count of any other form (`dotimes`, speed levels)

**Invariant: the counter is counted only where every value it can take is known, and the count
form is evaluated once, inside the `%block`, before the binding.** Not at `--optimize=size`
or under `-Drontolisp.debug.norawlocals`: the limit's unbox and a wide counter's boxed reads
outweigh the generic test and step there (the static shape cost `zlib` and the postgres
examples 31-36 B).

- **Known range** (`WasmIntFusionCompiler.knownRange`: an exact or counted local, a declared
  range, a `the`, interval arithmetic over those): one body, the limit unboxed once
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

## Tests
- `WasmLispCompilerIntegrationTest.countedDotimesLoopsMatchTheExpandedLowering` (a ratio, a
  float and a bignum count through the expansion copy) + ci-spec `counted-dotimes` (in
  functions: every count tier, a non-number signalling, a `return`, a nest over the counter
  and over the count variable, a count evaluated once and reading the outer binding of the
  variable's name, a wide declared range).
- `WasmLispCompilerIntegrationTest.countedNumericForHeadsMatchTheExpandedLowering` + ci-spec
  `counted-numeric-for` (with the five refusals: assigned, captured, non-integral limit,
  limit at the i31 ceiling, hand-written `let` + `while`). Both also run at `--optimize=size`.
