# WASM unboxed (dual-representation) locals

**Invariant: the dual representation never changes a result, an error shape, or an observable side
effect** -- alternative STORAGE for the same Lisp value, with a total boxed escape hatch. wasm-GC
only (Preview 1 and `--component`); interpreter / JVM / `--no-gc` untouched.

## Representation

`WasmIntFusionCompiler.RawLocal`, registered in `Ctx.rawLocals` by `WasmLetCompiler`; no ordinary
eqref local. An i64 slot (second locals run) holds the raw value; an eqref shadow slot holds the
module's raw-local sentinel while the raw value is authoritative, any other content meaning "use the
shadow, INCLUDING nil". Sentinel: a private `TYPE_CELL` in an immutable module global
(`Ctx.rawSentinelGlobalIndex`, always the last global).

- **Trap: null cannot be the marker** -- nil IS `ref.null`, so `(let ((s nil)) ... (setq s (+ k 1)))`
  would read the stale raw slot.
- Writes: `WasmSetqCompiler` -> `WasmIntFusionCompiler.compileRawStore` (fused: raw + sentinel;
  bail: BOXED into the shadow, and the local stays boxed until the next raw store).
- Fused reads are a `RawLeaf`, SNAPSHOTTED at the leaf's source position so a later leaf's setq
  cannot change what an earlier read observed. Reads elsewhere:
  `WasmExprCompiler.compileSymbolRef` -> `emitRawLocalBoxedRead` -> shared out-of-line `_ub_read`
  (`FUNC_UB_READ`/`TYPE_UB_READ`, appended after the last fixed helper and type so no index above
  them shifts; `WasmFxRuntimeBuilder.buildUbReadBody`).
- **`_ub_read` inline was measured and not made** (2026-11-16): the shadow's test, the fixnum
  range and `ref.i31` at each of `loop.star`'s 88 sites (24 B each) is 0.69 -> 0.66 s over
  30,000,000 iterations that read one raw local boxed each.
- **Trap**: statement position must propagate -- `WasmExprCompiler.compileForEffect` routes
  `let`/`let*`/`progn` through forEffect overloads (`WasmLetCompiler.compile(cons, ctx, true)`,
  `WasmPrognCompiler.compileForEffect`); otherwise a statement-position `let` tailing in `setf`
  re-reads the just-stored local through `_ub_read` only to DROP it.
- `counted = true` (`shadowSlot = -1`) is a `dotimes` induction variable over a literal bound (every
  optimize level), a count of known range or one tested for a fixnum where the loop starts (the
  speed levels): no shadow, guard or fallback. `.kb/wasm-counted-loops.md`.

## Eligibility (`WasmLetCompiler`) -- all must hold

- `WasmIntFusionCompiler.speedTradesEnabled(ctx)`, false under `--optimize=size` -- one switch with
  fusion (`.kb/optimize-dead-code-elimination.md`); `-Drontolisp.debug.norawlocals` switches this
  half alone. The size level fuses a site where that is smaller, but takes no local, exact and
  declared ones included: measured on top of it they shrink Java programs and grow the ci-spec
  corpus by 4.2 KB (`.kb/wasm-int-fusion.md`, "The size level: the smaller emission of each site").
  One declared exception: a fixnum-range binding never assigned whose every use is a comparison
  operand, 10 or more of them (`DeclaredIntegerTypes.comparisonOperandUses`), is an exact
  `RawLocal.declared` at size too -- each comparison site then compares its i64 directly, which
  pays the binding's one unbox and range check (`WasmLetCompiler.SIZE_DECLARED_COMPARISON_USES`;
  numbers in `.kb/declarations-type-checks.md`).
- Not special, not captured by a nested lambda (`FreeVarAnalyzer`), not a duplicate binding name in
  the same `let`; not under `--dynamic`, not in an async body (`ctx.asyncResume`/await).
- **Top level is NOT excluded** (`.kb/eval-runtime.md`); a chunked top level reaches the sentinel
  through `WasmAsyncEmit.freshCtx`, which must carry `rawSentinelGlobalIndex` (inherited).
- At least one assignment is integer-tree-SHAPED (`isRawAssignShaped`, through `the`) -- a
  heuristic; precision affects performance only, since `compileRawStore` boxes what does not
  classify.
- **A bare read of an array a declaration pins to elements that are no packed integers is
  not such a shape** (`readsBoxedElements`: the general representation with no integer
  elements declared, or floats). Its raw read bails at every evaluation and the fallback
  recomputes the subscript through the generic helpers, `(%mask-signed-field 32 (- i 1))`
  making its two out-of-i31 constants each time. Measured 2026-11-29 (wasmtime 51): Java's
  `x = a[i - 1]` over an `Integer[]` 104 -> 21 ns an element; a `PriorityQueue` of 1,000,000
  `Integer`s 1.62 -> 1.44 s, 20,000 of them 154.3 -> 146.5 M fuel; modules only shrink
  (`examples/java/shop` -1,163 B, `http/Client.java` as a component -4,822 B, the Lisp
  benchmarks byte-identical).
- **The body uses it raw at least once** (`DeclaredIntegerTypes.usedRaw`, `readMostlyRaw`'s
  count): a binding read only boxed -- the value a Java compound assignment hands its setter,
  `(let ((__setf_arg2 (logand ..))) (funcall #'(setf f) __setf_arg2 o))` -- boxed its slot
  through `_ub_read` at every read. 2026-11-29: `examples/java/shop` 320,276 -> 319,385 B,
  `sort.lisp` 21,834 -> 21,764, `string.lisp` 25,509 -> 25,389; the fuel of `sort`,
  `string`, `sieve` and the heap above unchanged. The two rules on the ci-spec corpus:
  15,345,958 -> 15,216,571 B (component 15,499,431 -> 15,369,925), its output on the four
  wasm legs byte-identical.
- **A general vector is read by a raw subscript, as it is stored into**
  (`WasmArrayCompiler.compileAref`, `tryCompileRawSubscript`; 2026-12-03): an integer tree
  or an unboxed local is compared with the storage's length as it is, boxed only on the
  way to what the inline arm refuses. A dual local as the subscript still goes through
  `_ub_read` (its site can bail), which is why the next rule exists.
- Scoping mirrors `ctx.locals`. A name in `rawLocals` is never in `ctx.locals`
  (`WasmDefvarCompiler` checks both). **Every binder removes the names it binds from `rawLocals`
  and the other name-keyed facts** (`WasmShadowedNames`: an inline lambda, a `handler-case`
  clause, a counted `dotimes`; `WasmLetCompiler` inline), since a reader asks `rawLocals` first:
  a `handler-case` variable read the outer raw local of its name until 2026-11-20.

## The exact flavour (`RawLocal.exact`, 2026-11-09)

A third flavour: an i64 slot with NO shadow that is still assignable, its value always an integer
in `[lo, hi]` (every flavour carries a range now; dual is all of i64, counted its loop's bounds).
Its slot is authoritative at every point, so a read is the slot (no sentinel test, no snapshot
shadow, no `_ub_read`) and the fused sites over it read its range (`.kb/wasm-int-fusion.md`,
"Ranges, and sites with nothing to bail on").

- **A variable an `integerp` test proved a fixnum is one too** (2026-11-16): over the copy
  `WasmFixnumVersioning` compiles for fixnums the tested variable is an exact local of the
  i31 range, unboxed once where the copy starts; nothing in the copy assigns or captures
  it (`.kb/wasm-int-fusion.md`, "An integer test compiled twice").
- **Eligibility** (`WasmLetCompiler`, after the counted binding and before the dual one, under the
  dual one's conditions and not at top level): every assignment answers an integer in a range
  WHATEVER path computes it -- `WasmIntFusionCompiler.valueRange`, the fused fast path and the
  generic fallback computing the same exact value. The init is read in the scope it is evaluated
  in (outer exact/counted locals' ranges, declared arrays' element widths); each body assignment
  must be a `setq`/`setf` of the bare name (`WasmCountedLoopCompiler.plainAssignedValues`: any
  other writer refuses) whose range its shape alone bounds -- a `logand` with a non-negative
  literal, an `ldb`, interval arithmetic over those -- because the scan is blind to the body's
  own bindings. A call of a defun with a cell proves nothing: a replacement answers anything --
  except in a leaf's first copy, which runs only while the cell is empty
  ([wasm-int-fusion.md](wasm-int-fusion.md), "A leaf compiled twice").
  ironclad's SHA-256 round variables qualify (inits read the declared registers, assignments are
  `mod32+`).
- **A declared binding is one too** (2026-11-20, `RawLocal.declared`): a `let` binding or a
  required parameter a declaration gives an integer range within i64, where no proof is as
  narrow, nothing captures it, only `setq`/`setf` assign it and it is read mostly raw
  (`DeclaredIntegerTypes.readMostlyRaw`, which the JVM's exact locals choose by too --
  `.kb/jvm-int-fusion.md`, "Exact locals" -- and which counts a `let`'s inits since
  2026-11-25); a parameter is unboxed once at the entry
  (`unboxDeclaredParameters`, for a defun and a lambda), checked against its range. Its
  stores check what the stored value's range does not prove
  ([declarations-type-checks.md](declarations-type-checks.md), "Declared integer ranges").
- **An `incf` or `decf` of the variable is the `setq` it expands to**
  (`LispMacroExpander.modifiedVariableValue`, 2026-12-24): `plainAssignedValues` reads its sum
  or difference as an assigned value and `readMostlyRaw` / `readNoLessRaw` count its store and
  its read raw, so a declared count a loop steps with `incf` is exact as one a `setq` steps.
  Until then it stayed boxed, unboxed at every read and boxed again at every step. As a
  statement `(incf x)` is compiled for effect (`WasmExprCompiler.compileForEffect`): as a value
  its expansion boxed the sum to drop it. ironclad's `xor-block` (four `index` parameters) 631
  -> 416 B, a third fewer samples; a million octets 122.9 -> 79.9 M fuel (the start-up 16.8 M).
  **Not taken: the same count in `usedRaw`**, the dual flavour's gate: `pbkdf2-derive-key`'s
  `count` and `key-position`, stepped once a block and read boxed, became dual locals, +186 B.
  A count stepped past its declared range now traps as one a `setq` steps: the declared counts
  `incf` steps in zlib, hello-clack and postgres-hello (chipz' `crc32` and `update-adler32`,
  cl-base64, ironclad) each stay within theirs. Default level, with the literal vectors of
  [packed-integer-vectors.md](packed-integer-vectors.md): zlib 123,104 -> 123,005 B,
  postgres-hello 2,604,945 -> 2,601,011, hello-clack the same bytes; the size level takes no
  local.
- **A declared binding that would be a dual local is an exact one** (2026-12-26): some
  assignment is integer-shaped and the body uses it raw (the dual rule), and the declaration
  makes every store one the slot takes. Where it is read raw no less often than boxed, the one
  subscript of an element access a raw read (`DeclaredIntegerTypes.readNoLessRaw`), a boxed
  read of the slot is a box in line; else `_int_new` called (`RawLocal.boxedByCalls`), as the
  dual one's is `_ub_read`. Measured by fuel (wasmtime 51): a heap's sift over a
  general vector, the Java shape of `PriorityQueue.down`, 79.4 -> 70.8 M over ten sorts of
  2,000 (the start-up 16.8 M); 20,000 adds and polls of a Java `PriorityQueue` 146.4 ->
  132.3 M; an `ArrayList`'s iterator the same bytes. **Not taken, each measured**: a
  subscript as a raw use for every declared binding and parameter (the heap 124.4 M, the
  iterator +7 %: `at` of `next()`, bound to a slot's box and read three times in a row,
  then pays an unbox and the box of its one boxed read); that with an assigned box counted
  as a boxed use (the iterator as before, but a bound read raw in a loop -- `(<= c last)`
  -- no longer exact: the count is blind to loops). The sift's parameter `k` stays boxed (2
  raw uses, 2 subscripts, assigned): with it exact the heap is 124.4 M -- a rule for a
  parameter assigned in a loop is the lead, and a count that weighs a loop's uses the other.
- **A declared binding or parameter nothing assigns keeps the box its value came in**
  (`RawLocal.boxedIn`, 2026-12-26): a boxed read of it is that local -- the parameter's own, or
  the one a binding's init was unboxed from, which a copy of the variable reads too --, 2 B
  where a box is 22 in line and an allocation past the fixnum range. So two raw reads
  (`DeclaredIntegerTypes.rawUses`) are enough for the slot, however often it is read boxed: one
  unbox and no box, paid also where no raw read runs. An init a fused site computes has no box.
  With the rule above, spring-di's default module on the tree of `6839b6783` (raw / gzip -9):
  2,202,283 / 877,165 -> 2,190,115 / 874,978 (the rule above alone 2,196,622 / 875,506, this one
  alone 2,195,228 / 876,852; the rule above with every box in line 2,199,776 / 875,631). CPU
  (wasmtime 51, user + sys, load 10 of 64, the least / the median): `bench/Macro.java` of the
  todo's artefacts 0.984 / 1.005 of 11 rounds, `SwitchBench` 1.000 / 0.939; a loop of Base64
  encoding and decoding 1.030 / 1.028 of 41, this rule's cost (the rule above alone 1.000 /
  1.000 of 21). **It still pays behind the values computed once**
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A value computed again,
  computed once"), which find the box a number came in where the number was read of it on every path:
  without it spring-di's default module is 561 B larger (gzip 149), `Macro` 47 (2026-12-26).
- **Stores** (`compileRawStore`): the fast path writes the slot; a bail's or an unfusable value's
  boxed result unboxes into it (`emitUnboxExact`: an i31 or a `TYPE_BIGNUM`, the two tiers an
  integer inside i64 takes, `.kb/wasm-bignum.md`). Anything else traps there -- only a false array
  declaration can produce one (`.kb/declarations-type-checks.md`). A raw-to-raw copy from a
  shadowed local does not apply (eligibility already refuses it). **A declared slot checks a
  boxed value's range in the arm of each representation that does not prove it**
  (`emitShadowStore` through `emitTrustedUnbox`, 2026-12-03): a fixnum stored into a slot
  of 32 bits is checked by nothing, where the check stood after the unbox for both. 3,000
  walks of a list of 1,000 into a declared local 110.0 -> 92.0 M fuel; Java's
  `list.get(i) + map.get(i)` loop 217.8 -> 206.5 M with the rule above, Base64 258.3 ->
  256.0 M. Left: a general vector's element stored into a declared slot (`x = a[i]`) is
  the fused site's leaf, which bails at once and boxes its subscript for the fallback.
  The three rules over 107 programs (83 java-spec cases, three Java examples, the ten
  benchmarks, Clojure and Scheme examples; Preview 1): 37 the same bytes, the Lisp
  benchmarks and the Scheme examples among them, 70 no larger (-19,704 B in all, the most
  -2,104), every output the same; the JVM's classes untouched.
- **Reads** box by range (`emitBoxRanged`): a bare `ref.i31` inside the fixnum range, the i31 test
  and `_int_new` otherwise.
- **Trap**: a snapshot of an exact (or dual) local in a site that can bail must pass the snapshot
  barrier, or Cranelift rebuilds its pure chain at every later use (`.kb/wasm-int-fusion.md`).

## Declared floats (`WasmDeclaredDoubles`, 2026-12-02)

A `(declare (type double-float ...))` (the float names `DeclaredScalarTypes` reads, the JVM's
set) holds wherever it is read: `Ctx.declaredDoubles` (bound and free names, scoped like
`declaredIntegers`, in `WasmShadowedNames`) makes a variable a proven double
(`WasmLispCompiler.isDefinitelyDouble` with the declared names). A `let` binding or required
parameter so declared lives in an f64 local (`Ctx.f64Locals`) when no closure captures it, it is
bound once in its `let`, and `DeclaredScalarTypes.readMostlyRaw`
counts more raw uses (an operand of `+ - * /` or a comparison, a store of arithmetic or a
number, `incf`/`decf`) than boxed reads, each of which allocates. Every level, `--optimize=size`
included (the raw emission is the smaller); not at top level, under `--dynamic` or in an async
body; `-Drontolisp.debug.norawlocals` drops the locals, not the routing.

- **The local is the value at every point** (no shadow): a store is the raw value, an integer
  literal widened at compile time (the JVM's softening), anything else boxed and unboxed through
  `ref.cast TYPE_FLOAT`, which traps on a false declaration; a parameter unboxes once at the
  entry the same way. A read anywhere but a raw site is `struct.new`.
- **Raw sites**: in scope of a declaration, `+ - * /` that proves a double computes raw and boxes
  once at its root (`tryCompileBoxed`, ahead of the integer fusion), a comparison of two proven
  doubles pushes both raw, an f64 store takes its value raw. An operand: a literal as its
  constant, a proven double raw (a nested operation under `compileAsForm`, its operator and line
  for `--report-locations`), a shadowless integer local through `f64.convert_i64_s` (what
  `_as_f64` answers for its box), anything else boxed and `_as_f64`. The exact prefix and the
  evaluation order are `WasmArithCompiler`'s (`compileRawFold`).
- **With no declaration in scope an operand is pushed so too** (2026-12-30, `computesRaw`): an
  operation a float literal proves takes a nested one with no box between, as does what computes
  over one `f64` (`pushArgument`: `float`, `%single-float`, the IEEE bits, the `StrictMath`
  functions, a comparison of two proven doubles, an array's fill; `pushDouble`, which traps on
  anything but a double: `%shortest-decimal`, `%double-text`, `%single-text`). `(float X)`, its
  prototype none or a double literal, is a raw double (`WasmFloatConvCompiler.converted`), which
  every Java cast to one is. Lisp's `pi_approx` 1,839 -> 1,796 B, `--optimize=size` 1,690 -> 1,647.
- **The integer side keeps out**: a proven-double operand makes a fusable node a leaf,
  `isRawAssignShaped` answers false for one, and an f64 binding is no counted, exact or dual
  candidate. A program declaring no float compiled byte-identical (bench-report, size-report
  and 177 examples at default, size, off and component, 2026-12-02).
- **Not taken: f64 parameters and results in a function's signature.** Every call path (the
  dispatcher, `funcall`, `apply`, cells, `eval`) would carry a second signature; mandelbrot boxes
  two doubles a point, against an iteration's eight before.
- **The premise, measured** (2026-12-02, wasmtime 51 / Node 24.22, the host at load 25-50 on 64
  cores, best of 10 / 5): `bench-report/programs/mandelbrot.lisp`, 6,228,287 iterations, hand-
  edited `escapes-p` variants. As compiled 1243 / 813 ms; every operation inline over the boxes,
  the same eight allocations an iteration, 390 / 84; raw f64 with those allocations kept (dead
  `struct.new`) 411 / 42; raw 52 / 41. So the generic dispatch (the helper calls, the integer
  fusion's guards failing on a float, `_as_f64`) was most of it on both engines and the
  allocations a quarter on wasmtime, which removes no dead allocation (V8 does). After, at load
  3: 802-882 -> 52-63 ms, Node 545-590 -> 36-40; the module 12,111 -> 6,499 B (`--optimize=size`
  10,162 -> 5,276, component 13,523 -> 7,969). Its `dotimes` over a parameter bound is a
  counted local ([wasm-counted-loops.md](wasm-counted-loops.md), "A count of any other form"),
  which takes it to 34 ms. `matmul.lisp` 1,150 -> 1,013 ms, 9,904 -> 9,034 B (its accesses:
  "Declared arrays of doubles" below). The ci-spec corpus (P1, component, each with `--simd`)
  prints the same, 3,470 B smaller.
- Tests: `WasmLispCompilerIntegrationTest#fusedLocalFunctionsAndUnboxedLocalsMatchTheGenericPath`
  (`testsupport/DeclaredFloatProgram` on P1 at default and size and as a component, a store and
  a parameter trapping, the widening, the kernel's fuel budget: 23.8 M, 50.3 M boxed);
  `JvmLispCompilerTest#declaredFloatLocalsMatchTheUndeclaredEmissionOnBothOptimizeLevels` (the
  same program); ci-spec `declared-float-scalars-answer-what-undeclared-code-answers`.

## Declared arrays of doubles (`WasmDoubleArrayViews`, 2026-12-02)

A variable declared `(simple-array double-float dims)` with the rank spelled
(`DeclaredArrayTypes.doubleArrayRank`: dims a list of integers and `*`, or the rank) is a
`TYPE_FARRAY` over a `TYPE_F64ARR` of that rank: simple, so never the general shape a displaced or
adjustable array takes, and `double-float` upgrades alone (`single-float` has `TYPE_F32ARR`, `float`
upgrades to `T`). `array`/`vector` of doubles do not qualify: an adjustable one is a true
declaration of those and the general shape (the existing packed pins trap on it, n69).

- **Unpacked once** where the declaration starts to hold -- a function's entry for its parameters
  (`functionBodyDoubleArrays`), a `let`'s body for a bound or free declaration (so `let*`'s free
  one of an outer binding too) -- when the name is an ordinary local (not special, not in a cell:
  a capture puts it in one), nothing in the scope assigns it (`collectAssignedNames`: any modify
  form, a `rotatef` too, or two arrays exchanged answer the first one's elements --
  `DeclaredFloatProgram`'s `da-swap`) and the scope
  holds an access of that rank: the cast to `TYPE_FARRAY`, the rank against the dims' length
  (`unreachable`), each dimension into an i64 local, the storage into a `(ref null TYPE_F64ARR)`
  local -- a run behind the f64 one (`Ctx.writeF64ArrLocalIndex`). A false declaration traps
  there, not at an access (SBCL checks a parameter's declaration at the entry too).
- **Not** under `--optimize=size` (matmul 7,188 -> 7,510 B and 894 -> 999 ms: its subscripts are
  no raw locals there), `--simd` (lane blocks), top level, `--dynamic`, async.
- **An access** `(aref v s...)` / `(%aset v s... x)` of the declared rank whose every subscript has
  a `knownRange`: the subscripts raw (`compileKnownRaw`) in order, a store's value through
  `pushF64` (`_as_f64`'s conversion, so an integer or a ratio stores as the generic store converts
  it), then each axis `i64.ge_u` against its dimension, a miss the generic access's report (rank 1
  `_idx_ref`, an axis of a higher rank `_idx_in` against its dimension, both under the site's
  operator: `AREF` / `(SETF AREF)`); a rank-1 access outside EH mode over a subscript in
  `[0, 2^31)` keeps the engine's own bound. A read is an f64 `WasmDeclaredDoubles.proves` (so the
  float sites take it raw, and `active` holds with only a view in scope), boxed where a value is
  wanted.
- **The premise, measured** (2026-12-02, wasmtime 51, load 30-40, medians of 7): matmul's
  `matmul` hand-edited. As compiled 841 ms; the element unboxed on read and store 604; and no rank
  call 451; and the subscript compared inline 351; every access inline from the variable (its
  cast, the dims' loads, the compares) 187; the dims and the storage held in locals 56; and no
  checks 44. The header's loads at every access were the cost, the box a quarter; the dimension
  checks are cheap once hoisted. An `eqref` storage local cast at each access instead of a typed
  one: 99 -> 145 ms at load 120.
- **After** (load 40-47, alternating, medians of 9): matmul 788 -> 56 ms, the hoisted variant's;
  7,251 -> 7,132 B (component 8,697 -> 8,578). SBCL 12 ms in the bench report.
- **Byte-identical** without such a declaration (2026-12-02): bench-report, size-report, the
  examples' `.lisp` and nine Java mains, 193 programs at default, size, off and component; matmul
  alone differs, and not at size.
- Tests: `DeclaredFloatProgram`'s `da-` functions (every backend's pin, the reports' text);
  `WasmLispCompilerIntegrationTest#fusedLocalFunctionsAndUnboxedLocalsMatchTheGenericPath` (the
  two traps at the unpack, a 40x40 product's fuel: 20.9 M, 37.1 M before; the start-up 16.8 M).

## The i64 locals run (`buildLocalsAndPatch`)

An i64 slot's absolute index is unknowable mid-emission, so references emit as **3-byte fixed-width
placeholders** in `Ctx.i64LocalRefs` and every body finalizer routes through
`WasmLispCompiler.buildLocalsAndPatch`, resolving them to `ctx.nextLocal + slot`. Placeholders are
**spliced out, not overwritten in place** (`.kb/wasm-shortest-encoding.md`); **the recorded offsets
must therefore be ASCENDING** -- they are, and the splice loop throws rather than assume it. A body
with no i64 locals is byte-identical to the pre-feature emission. `Ctx.nextI64Local` is saved and
restored per fused site; `maxI64Locals` is the declaration's high-water mark.

**A typed scratch local rides the same list** (`Ctx.Scratch`, `writeScratchIndex`, 2026-11-16): one
`(ref null $buckets)` and one `(ref null $cell)`, each declared as a run of one behind the i64 run
and only in a body that names it (a negative slot in `i64LocalRefs`). An inline arm holds a value
there between a test and a read, because a `(ref null eq)` local is cast again at each use and
Cranelift does not merge the casts (`.kb/adjustable-arrays.md`, "What an element access costs").
Never live across a call or a branch out of the arm, so one of each serves every site of a body.
Like an i64 local, only where `buildLocalsAndPatch` finishes the body: not in an async resume body.

**The f64 locals are one run behind those** (`writeF64LocalIndex`, slots recorded at
`Ctx.F64_SLOT_BASE` and up in the same list), declared only in a body that has one. The unpacked
arrays' storage locals, `(ref null TYPE_F64ARR)`, are one run behind those (`writeF64ArrLocalIndex`,
`Ctx.F64ARR_SLOT_BASE`; "Declared arrays of doubles"), and the parameters held as their packed
vector a run a width behind those (`writePackedViewIndex`, `Ctx.PACKED_VIEW_SLOT_BASE`;
[declarations-type-checks.md](declarations-type-checks.md), "Declaration-driven array emission").

## An integer handed on as a number (`am.ik.wasm.WasmRawIntegers`, the speed levels, 2027-01-01)

Over the shaken module, in front of `WasmBoxedReads`: a *place* of type `eqref` -- a parameter, a
local, a function's answer, a frame's result -- becomes an `i64` where every value it takes is an
integer and what reads it reads the number. Which places: a minimum cut (`WasmMinimumCut`) over
the bytes of the boxes and the reads that go and those that come; a place that saves less than 8 B
stays. Callers and callee change together, so there is no second entry.

**Soundness: a place is a number only if every value that reaches it is an integer, whatever the
program hands in, or ends the program before anything else is seen.** Two boxes of one number are
one to a program ([eq-numbers.md](eq-numbers.md)), so making a box again is not seen.

- **An integer by its making**: a value boxed there, `ref.i31` of an `i32`, an immutable global of
  either, or another such place. **Or asked**: a trusted read, which traps for anything else, reads
  the place with nothing *seen* between: a call, a throw, a return, a branch out, a loop's back
  edge, and every instruction that leaves nothing, a store into a struct, an array, a global or the
  memory. A parameter is asked where every path from the entry reads it so, itself or through the
  function it is handed to; an answer where the instruction behind every call reads it.
- **The read goes to the value**, or, where something is seen between the two, right in front of
  the call, the end or the store that takes it: `(f nil (error ..))` signals and does not trap.
- **Left as it is**: a function an import, an export, the start, an element segment, a global or a
  `ref.func` names -- `funcall`, `apply`, `#'f`, `eval`, a redefined name, a thread's or a handler's
  thunk reach theirs through one --, the boxer, a body the decoder refuses and all it calls; a module
  with a table; a local some path reads before it is stored (its null is nil); what dead code leaves a
  value in; a frame with parameters or several results, or one a catch, a `br_table` or a `br_on_*`
  lands in. The second value of a function is a global's, its first an answer like any other.
- **A width a place**, 31, 32 or 64 bits: a read narrower than what the place may hold keeps its check.
- **A tail call stays one in a cycle of tail calls and under a handler**: the two answers are one
  place there. Elsewhere `return_call g` may become `call g`, the conversion and the return.
- **A second body**: a function some calls hand no integer is copied for those that do where they
  save its length and 32 B more, and only if the module is shorter with all of them. One round:
  a second was 0.7 KB of spring-di for a third of the pass's CPU.
- **Trap: a pass that throws is silent without `-ea`** (`WasmBodyRefusal`), so every check of it runs
  with assertions on.
- **Trap: a place left out of the cut by mistake costs bytes, one taken by mistake is an invalid
  module or a wrong answer.** What shows the second is every place the conditions allow made raw,
  whatever it costs (`stress.py` in `.todo/artefacts/o03-spring-di-the-wasm-as-small-as-it-goes/`):
  under it the ci-spec corpus (27,818 places, 1,371 copies), `WasmLispCompilerIntegrationTest`,
  `JavaSpecE2eTest#e2e` and 150 generated programs (`gen.py` there: the shape of a function, the
  type and the edge values of its arguments, the way it is called) answer as without the pass, on
  the interpreter and on the JVM.

Measured on the tree of `1c74f1b7f` without and with it (raw / gzip -9 -n):

| | without | with |
| --- | --- | --- |
| spring-di, default | 1,825,665 / 730,944 | 1,796,230 / 729,233 |
| hello-mvcfn-spring's Worker, default | 6,145,931 / 1,730,076 | 6,124,781 / 1,730,512 |
| the artefacts' `rows.txt` at the default level, 31 programs | 6,605,020 / 2,349,597 | 6,584,244 / 2,353,057 |
| the ci-spec corpus as one program, default | 5,488,086 / 1,600,631 | 5,479,115 / 1,602,859 |
| a call in a loop of `long` sums | 53 B | 12 B |

- **No program is larger by it.** In the sums is what a call the fusion no longer drops costs
  ([wasm-int-fusion.md](wasm-int-fusion.md), "Only a body that reads every parameter"), for which
  hello-ningle and httpbin-ningle are +65 and +91 B: +164 each, then -99 and -73 by the pass. gzip
  goes either way by 300 B, for the indices by use move.
- **Not at the size levels**: a box and a read are calls there, and spring-di would be 847,280 ->
  848,119 / 501,703 -> 502,456. Their modules are the same bytes.
- CPU of the artefacts' `bench/` (wasmtime, the least of 5): `SwitchBench` 0.64, `IntBench` 0.82,
  `NullBench` 0.86, `IntBig` 0.93, `Base64Bench` 0.96, `Macro` 0.99, none above 1.00.
- **CPU of the compile** (spring-di, the default level, 2027-01-01): the pass 3.8 s of its own threads and
  15.9 of the process while it runs, 2.3 by the clock; alone in a JVM 15 to 19 s, 2.3 to 2.8 of them the JVM's. It was
  8.4, 26.1, 4.4 and 28 to 33 with each fixpoint a sweep over the module's 169,439 places until nothing changed:
  every one is a worklist now, a place asked again when one its answer hangs on changes, and the second bodies'
  pass decodes only what the split wrote.
- **What is left is what each place needs once** (2027-01-01). `RawBlame.java` among the artefacts weighs the boxes
  and reads of the places a value keeps references: an `int` out of a field or an array 23 KB, what the generic
  arithmetic answers 13.6, the shadow of a dual local 7.4. None can be had by moving the two: with every `array.get`
  of references taken for an integer the pass's output (2,723,089 B) is 1.3 KB smaller on top of the finished pass and
  3 KB **larger** in its place (the second bodies pay less), the whole module +624 B; with the answers of `_rat_add`,
  `_rat_sub`, `_rat_mul` and `_limb_new` integers 175 B less than the pass applied twice, with every reference there
  is an integer 575. 988 locals at 10.6 B are one read each, 443 shadows at 18 B too. What takes them away is a
  declaration, which leaves no arm to bail to ([declarations-type-checks.md](declarations-type-checks.md), "The run
  time's own Lisp").

## Tests

`WasmLispCompilerIntegrationTest#fusedLocalFunctionsAndUnboxedLocalsMatchTheGenericPath` (its second
program: exact locals, a bailing assignment through a bignum and a float, constants, array
parameters; P1 and component, and with `eval` added, where `churn` is a leaf compiled twice; the
fuel budget of a declared general vector's walk, 75 M against 105.5 M as an unboxed local; of the
sift, 75 M against 79.4 M with `child` a dual local; of a list walked into a declared slot, 101 M
against 110.0 M; of counts stepped by `incf`, 100 M against 122.9 M boxed, and one stepped past
its range trapping); ci-spec `flet-fusion-and-unboxed-locals`,
`declared-integer-ranges-answer-what-undeclared-code-answers` (the sift and a read past either
end, on the four backends). The ci-spec corpus holds `eval`, so it reaches the exact flavour
only in a leaf's first copy ([wasm-int-fusion.md](wasm-int-fusion.md), "A leaf compiled twice").
An integer handed on: `WasmRawIntegersTest` (the conditions one by one, the bodies and the answers),
`DeclaredIntegerProgram`'s `passed` (the JVM, P1, the component), and 12 bytes a call in
`WasmLispCompilerTest#theSizeLevelShrinksTheModuleAndTheDefaultLevelIsTheBareFlag`.
