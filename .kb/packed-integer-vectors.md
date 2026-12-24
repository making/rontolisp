# Packed integer vectors ((unsigned-byte 8|16|32) rank-1 arrays)

**Invariant: `(make-array n :element-type '(unsigned-byte 8|16|32))` -- rank 1, no fill
pointer / adjustability / displacement, LITERAL element type -- builds a PACKED unsigned
integer vector with identical element semantics on every backend: a store MASKS to the
element width, a read widens UNSIGNED, a non-integer store is a type error
(interpreter/JVM signal, WASM traps).** Any other combination keeps the general boxed
representation, which still REMEMBERS the element type ([array-literals.md](array-literals.md)).
Rank-n falls back for every specialized type except packed floats; CHARACTER degrades the same.

Scheme's bytevectors are the 8-bit pack ([scheme-frontend.md](scheme-frontend.md), "Bytevectors").

## Representation
- Interpreter `LispIntVector`: `int width` + the storage AT the width -- `byte[]` (8),
  `short[]` (16), `int[]` (32), read back widened unsigned; `octets()`/`shorts()`/`ints()` are
  the LIVE arrays, `wrapOctets(byte[])` takes one over uncopied (an HTTP body, a request
  body, a digest), `LispIntVector.copy` is one `System.arraycopy` between equal widths
  (`replace`/`fill` between packed vectors, `PackedBuffer`'s `read-sequence`/`write-sequence`).
- JVM: at width 8 the bare `byte[]` of the octets, nothing else in it -- Java's own array
  (below); at 16/32 a `long[]{16|32, e0, ...}`, the width in slot 0 and the elements from slot 1.
  `JvmIntArrayRuntimeBuilder` `_ivAref1`/`_ivAset1`/`_ivDims`/`_ivLength`/
  `_ivToGeneral`/`_ivElementType`/`_ivMake`/`_ivRequireGeneral` carry both arms, gated on
  `Ctx.usesIntArray` (gate off = byte-identical build); dispatch chains iv -> fv -> general.
  A `java:` form ending in `:octets` -- a call or field read, or a `java:reify` / `java:proxy` /
  `java:subclass` -- turns the gate on (`JvmLispCompiler.programAsksJavaForOctets`): the octet
  vector its `byte[]` answer, or one Java hands its functions, becomes is made by the `java:`
  runtime, not by a scanned `make-array`, and printed `#<java [B>` without the `_iv*` arms
  (`.kb/java-interop.md`, "Markers").
  The `%array-alike` allocator is NOT in this tier: it is the general group's `_arrayAlike`
  ([subseq-runtime.md](subseq-runtime.md)).
- **The JVM's octet vector IS the `byte[]` Java holds** (since 2026-10-10, f25), as the
  interpreter's `LispIntVector.octets()` is: a `byte[]` a `java:` call answers at `:octets`, or
  hands a function, is the vector with no copy, a `:bytes` view hands Java the vector's own array,
  and the runtime classes take and answer octets as they are (`RontoFetch`'s request body and
  reply chunks, `RontoHttpClack.bodyOctets` -- the request body uncopied -- and `toResponse`
  (copied, as the interpreter copies), `RontoInflate`, `JvmObjcPrimitivesTemplate`), so
  `_iv_of_bytes` and every copy behind the width are gone ([java-interop.md](java-interop.md),
  "Markers", "Handles and views"). Every reader indexes from 0 and counts `arr.length`; the
  displaced views' 1-based data index reads `b[idx - 1]`.
- A `byte[]` is ALWAYS an octet vector: the quantized matrix, a `byte[]` too until 2026-10-10,
  is a holder of its own (`runtime/RontoQuantizedMatrix`, [quantized-matrix.md](quantized-matrix.md)),
  so `JvmIntArrayRuntimeBuilder.Octets` / `emitOctetTestOnStack` are an `instanceof`. From
  2026-09-26 until then the vector was `byte[]{8, e0, ...}` -- the width in slot 0, as a `long[]`
  vector's -- because that slot told it from the matrix's format code; every door taking either
  read it (one that forgot read a header as data without a word), and Java could only ever be
  handed a copy of the octets. Pinned by
  `JvmQuantizedMatrixTest.anOctetVectorAndAQuantizedMatrixAreToldApartWhereBothCanExist` (an
  octet vector spelling a matrix header among them).
- wasm-GC: the BARE `TYPE_I8ARR`/`TYPE_I16ARR`/`TYPE_I32ARR`, `(array (mut i8|i16|i32))`,
  types 57-59 in ONE rec group (keeping i32 structurally distinct from `TYPE_LIMBS` under GC
  canonicalization); no wrapper, no dims, `ref.test` discriminates width. `TYPE_IV_SET` (60)
  is `_iv_set`'s signature; `IARR_TYPE_LAST` shifts the `--simd`/async/instance blocks past
  all four, `FUNC_IV_SET` follows `FUNC_FX_REM` inside `FX_FUNC_LAST`. `--no-gc`: no arrays.
- **An octet is one byte on every backend** since 2026-09-26; the JVM still spends 8 bytes an
  element at widths 16/32 (the `int[]` a `(unsigned-byte 32)` pack would take is the character
  box). Until then interpreter and JVM spent 8 bytes an element at every width (the width was a
  discriminator, not a packing scheme), which is what a large `read-all` showed in live heap
  ([fetch-http.md](fetch-http.md), "Throughput").

## Two hand-written width lists (audited 2026-09-05, `.todo/683`)
The float umbrella's exhaustive-switch net has no analogue here: `LispIntVector` is NOT
sealed -- ONE final class carrying the width as a field -- and `(unsigned-byte N)` is parsed
from the SPECIFIER, not resolved from permit names, so there is no `permits` clause for a
reflective reachability test to enumerate (contrast [vec.md](vec.md), "Asking a packed array
its width"). The widths therefore live in exactly two lists, and their failure modes differ:
- `LispNames.unsignedByteWidth` PARSES 8/16/32 and answers 0 for anything else -- an unlisted
  width silently degrades to the general boxed array (the `.todo/683` shape).
- `LispIntVector.zeros`/`of` ACCEPT 8/16/32 and throw otherwise -- an unsupported width at the
  allocation is loud at least (a new width also needs its storage arm in every switch there).
Adding an integer width means editing BOTH; `PackedFloatReachabilityTest`'s last two tests
pin both directions as they stand (every listed width builds and answers its specifier;
`(unsigned-byte 64)` degrades silently while the allocation refuses it).

## "Literal" includes a `deftype` alias of one
`LispMacroExpander.resolveElementTypeAlias(spec, closRegistry)` is the one resolver: strips
the compile paths' quote, follows alias chains (16 hops, terminating `(deftype a () 'a)`),
returns its argument UNCHANGED otherwise so an alias-free program stays byte-identical. Sites:
`Environment.makeArrayBuiltin(closRegistry)` (re-registered by `LispEvaluator` with the LIVE
registry, the `concatenateBuiltin` arrangement); `JvmArrayCompiler.compileMake` plus the gates
`JvmLispCompiler.makeArrayIsPackedInt`/`makeArrayIsPackedFloat`; `WasmArrayCompiler`'s
`compileMake`/`packedIntElementWidth`, which accepts the bare list as well as the wrapper.
- **Trap: a gate that misses the alias omits `_iv*`/`_fv*` and silently takes the general path.**
- Deliberately unresolved: a RUN-time designator
  (`LispMacroExpander.lowerRuntimeElementTypeMakeArray`) and `open`'s `:element-type`
  (`isBinaryElementTypeLiteral`). Pinned by ci-spec `make-array-element-type-deftype-alias`.

## Shared semantics
- A masked store returns the value AS STORED; a `TYPE_BIGINT`-tier store contributes its LOW
  32 bits everywhere; an out-of-range index is the access's `type-error` naming its bound
  (`.kb/error-handling.md`, "An out-of-range subscript"; wasm-GC outside EH mode traps).
- `typep` for `(simple-array (unsigned-byte 8) (*))` asks the element type the array REMEMBERS,
  dimensions unchecked -- so a general `#(...)` is never a `(vector (unsigned-byte 8))` (s-sql's
  `sql-escape` dispatches on it).
- `subseq`/`copy-seq` are TYPE-PRESERVING via `%array-alike` (`LispNames.ARRAY_ALIKE`, in
  `CL_INTERNALS`); `replace` mask-stores element-wise, a self-overlapping region read out first
  (fixed on every backend 2026-09-19, `.todo/872`); `coerce`/`concatenate`/`map` pack when the
  RESULT TYPE asks ([concatenate-result-families.md](concatenate-result-families.md));
  `reverse`, `remove`, `map 'vector` and printing return GENERAL everywhere, the interpreter's
  `seqResult` deliberately rebuilding general to match the compilers.
  **This covers every packed width on every backend, including a fill-pointer /
  adjustable packed vector** (a general array that only REMEMBERS a packed element type,
  [adjustable-arrays.md](adjustable-arrays.md)) and a displaced view whose chain ends on
  a packed target: the interpreter's `subseq` general-array arm and `%array-alike` consult
  `LispArray.elementTypeCode` (`Environment.packedCopyForElementType`; `subseq` gained a
  `LispFloatArray` arm it never had -- it THREW on any packed float array before,
  2026-09-06), and both compilers' `%array-alike` are keyed on the element type the
  source ANSWERS rather than its runtime class ([subseq-runtime.md](subseq-runtime.md)).
  Before that (until 2026-09-06) the JVM's `_ivAlike` tested only the `long[]` marker and
  a float-only program did not emit it at all, and wasm's dispatch tested only the three
  packed integer types, so a packed float subseq, or any adjustable packed vector's, came
  back a plain simple-vector on those two backends. Pinned by ci-spec
  `subseq-of-an-adjustable-packed-vector` with ONE `expected:` block.
- Fill-pointer / `adjust-array` / displacement MUTATORS error (`requireGeneralArray` /
  `_ivRequireGeneral`); the read-only probes are an UNPINNED divergence (`nil`/`0` on the
  interpreter, error on JVM, trap on wasm) -- keep out of ci-spec. A packed vector IS a valid
  `:displaced-to` target ([adjustable-arrays.md](adjustable-arrays.md)); the view stays general
  but its elements mask. `equal`/`eql` are identity only.

## An array type test is one call
**An array specifier that states no size is `(%array-type-p value pattern)`
(`LispMacroExpander.arrayTypeP`), and the pattern is a KIND: one number for what such a specifier can
ask of a value** (`ArrayElementTypes.KIND_ELEMENT`: the element type's code + 1; 16 rank 1; 32 simple;
the kind of no array is 0; a field a pattern leaves 0 is open). `typep`, `arrayp`, `class-of`, the
`subseq` dispatch and the prelude's printers and `equalp` ask it. Interpreter: `Environment.arrayKind`.
JVM: `expandArrayTypeP`, the predicates in place. Wasm-GC: `_array_kind` (`WasmArrayKind`, in the bulk
block), a mask and a compare, 5 to 11 octets a place.
- The function has arms for what the module's own tests ask (`WasmArrayKind.Asked`, filled as bodies
  compile, read when the function is built; a pattern noted after that throws).
- `_simple_array_kind` is a function of its own: the prelude's `coerce` guard asks for simplicity in
  every program and is dead in most, which cost each 40 octets inside `_array_kind`.
- **The type-test fold is told what the two answer** (`WasmArrayKind.classifiers`,
  [wasm-ref-type-fold.md](wasm-ref-type-fold.md)). Without the claim a module with one live test GREW:
  the fold no longer saw that no array reaches it, and kept what the test guards.
- `KIND_NO_STRING` in a pattern: an immutable string is another test's. Where a site has it and the
  module makes no array the arm folds away; `subseq` and `class-of` need it.
- `_array_dims` (same block) is the list `array-rank`, `array-dimensions` and `array-total-size` read,
  one call where each place walked the header.
- A literal test of a SIZED specifier keeps the predicates in place (`arrayTypePredicates`).

Before and after, one tree, raw / `gzip -9` (2026-12-24):

| module | `--optimize=size` | the default |
| --- | --- | --- |
| a handler that answers `"hello"`, a component | 83,190 -> 82,396 / 34,439 -> 34,070 | 112,989 -> 109,859 / 37,443 -> 36,996 |
| the same, a reactor | 86,178 -> 85,143 / 39,370 -> 38,789 | 132,751 -> 127,992 / 44,369 -> 43,724 |
| a component that posts (`rontolisp:fetch`) | 106,486 -> 105,331 / 50,626 -> 50,099 | 185,297 -> 181,623 / 58,648 -> 58,127 |
| a reactor that posts | 76,861 -> 75,991 / 34,576 -> 34,393 | 109,842 -> 105,752 / 38,302 -> 37,788 |
| a relay, a component | 145,259 -> 144,069 / 59,924 -> 59,471 | 233,492 -> 229,469 / 69,526 -> 68,715 |
| a relay, a reactor | 90,465 -> 89,143 / 40,979 -> 40,672 | 141,426 -> 136,059 / 46,839 -> 45,857 |

The octet test alone was 260 to 270 octets a place at `size`, 630 to 670 at the default; every row is now
below the same module with `nil` in the test's place. Whole programs, 221 modules (size-report, the
examples, the servers, the Workers at two levels, Spring, the ci-spec corpus), their memory packed by the
encoder before `HuffmanPackEncoder`: 195 smaller, 26 alike, none larger. With that encoder
rest-controller's Worker is 1,504,253 / 832,747 -> 1,472,844 / 825,507. Of them:

| module | before | after |
| --- | --- | --- |
| rest-controller's Worker (`closed`) | 1,515,134 / 844,045 | 1,483,773 / 836,806 |
| its component (`closed`) | 1,580,559 / 875,105 | 1,548,689 / 868,141 |
| spring-boot-webmvc's Worker (`closed`) | 3,283,926 / 1,904,318 | 3,233,840 / 1,893,133 |
| spring-boot-rest-client's (`closed`) | 3,354,536 / 1,940,696 | 3,304,298 / 1,930,068 |
| hello-ningle's (`size`) | 1,287,977 / 521,994 | 1,265,424 / 517,568 |
| hello-clack's (`size`) | 649,497 / 277,179 | 635,216 / 274,298 |
| `java/spring-di` (`size`) | 3,174,047 / 971,055 | 3,073,709 / 956,345 |
| the ci-spec corpus as one module (`size`) | 3,695,870 / 1,294,561 | 3,625,020 / 1,279,470 |
| the same (the default) | 11,337,939 / 1,971,727 | 11,090,719 / 1,932,696 |

Nor slower: nine million answers over nine kinds of value under wasmtime, the best of three in ms, the
octet test 872 -> 270, `vectorp` 732 -> 344, `arrayp` 418 -> 333. A JVM class grows by up to 0.6 % where
the prelude's printer or `equalp` is in it (`clojure/demo.clj` 130,482 -> 131,267): the predicates stand
in place there.

## The reader literal
`#N@(...)` ([reader-features.md](reader-features.md)) reads packed for N in {8, 16, 32}
(elements masked), plain `#(...)` otherwise: `Token.IntVectorOpen`, `LispReader.readIntVector`,
baked by `WasmQuoteCompiler.compileIntVectorLiteral` / `JvmQuoteCompiler.compileLiteralIntVector`.
`PureBuiltinFolder` is a second producer ([pure-builtin-fold.md](pure-builtin-fold.md)).

**A packed literal of 16 elements or more goes into static data at the element width and the
site becomes a copy loop over it: `w/8` bytes an element plus a fixed ~45.** Below 16,
`array.new_default` + one `array.set` per non-zero element. The array is still allocated and
filled at the SITE, so each evaluation yields a fresh, independently mutable vector. Traps:
- Bytes go through `StringTable.appendShakeableBlob` -- the ONE active data segment, 4-byte
  aligned, registered as a `DroppableDataRange` so `--optimize` cuts a dead table. NOT
  `array.new_data`: that needs a passive segment and a datacount section, and `WasmTreeShaker`
  throws on the opcode on purpose (`scanGc`).
- The segment base is an explicit `i32.const`, not the load's memarg offset: the shaker's
  droppable-range probe reads `i32.const`s and skips memargs.
- The loop counter is an i64 scratch local, so an ASYNC resume body falls back to `array.set`s.

## Unboxed fast paths (wasm-GC)
Machinery: [wasm-int-fusion.md](wasm-int-fusion.md).
- `(aref a i)` in a fused tree is an `ArefLeaf`: the array evaluates once into a scratch local
  and the index is an operand of the tree, the fast path guards `testIntVector` + i31 index and
  reads `array.get_u` -> raw i64 (no `_int_new`), any other shape bailing to
  `WasmArrayCompiler.emitAref1FromSlots` from the SAME array.
- `(setf (aref packed i) <integer tree>)` compiles the value RAW
  (`WasmIntFusionCompiler.tryCompileRaw`) and stores through `_iv_set`; in statement position
  (`WasmExprCompiler.compileForEffect`) the value is never materialized, so the hot-loop store
  allocates NOTHING.
- **Literal contents are one allocation** (`WasmArrayCompiler.compilePackedLiteralContents`):
  `(make-array n :element-type '(unsigned-byte w) :initial-contents (list e..))`, or a quoted
  list, of a literal `n` up to 64 whose `n` contents are integer literals the width holds is
  their `i32.const`s and one `array.new_fixed`. Anything else keeps the lowering: the list, a box
  for each element past the fixnum range, a generic store an element. A `(:type (vector
  (unsigned-byte w)))` struct's constructor over literal defaults is that form
  ([defstruct.md](defstruct.md)): ironclad's `initial-sha256-regs`, called for every copy of a
  digest, 742 -> 57 B and 4.7% of a PBKDF2 derivation (2026-12-24, wasmtime 51); 200,000
  constructions 56.2 -> 27.4 M fuel, the start-up 16.8 M. Pinned by that budget in
  `WasmLispCompilerIntegrationTest.fusedLocalFunctionsAndUnboxedLocalsMatchTheGenericPath` and
  `testsupport/DeclaredIntegerProgram`'s `mix` (a literal past the fixnum range read back).
- **A literal `:initial-element` is one `array.new`** (`compilePackedIntMake`, every level,
  2026-12-24): the element the literal masks to and the length, where the vector was
  `array.new_default` and a store an element through a boxed counter -- a cast of the vector, two
  of the counter and one of the element a store. A computed element keeps the loop, whose store
  masks and traps as a store does. hmac's two 64-octet pads a reinitialization were most of its
  `shared-initialize :after`, 6% of an ironclad PBKDF2 derivation: 40 derivations 3.25 -> 3.02 s
  of CPU (medians of seven alternating runs, load 63-79); 100,000 pairs of pads 413.7 -> 52.5 M
  fuel; the component 885,182 -> 885,043 B, a module of nine such sites 6,748 -> 6,143 (7,380 ->
  6,988 at `--optimize=size`). Pin: that budget in
  `WasmLispCompilerIntegrationTest.fusedLocalFunctionsAndUnboxedLocalsMatchTheGenericPath` (a
  literal past each width, a negative one, a computed one, no elements, a rank-2 shape).
  **A vector of an integer dimension makes no array of its dimensions** (the same day): rank 1 is
  known there and the vector is all that is answered, yet `emitParseDims` built the one-element
  array, dropped once the module was finished -- an allocation `wasmtime` runs. Every Java
  `new byte[n]` is such a site. At `--optimize=size`: the Java HTTP server Worker 156,951 ->
  156,909 B (gzip 76,027 -> 76,008), spring-di 1,190,081 -> 1,189,892 (645,081 -> 644,994), the
  hello-clack Worker byte-identical; a site costs 0.75 B there where it cost 6.0 (shared whole),
  and 10.25 B filled with a literal at the default where the loop was 68.25; the PBKDF2 component
  with both 885,182 -> 884,861 B, 3.56 -> 3.40 s for 40 derivations (nine alternating runs of
  the pair, load 64-94; 3.50 -> 3.01 among seven stages alternated, load 59-101), hmac's method
  5.8% -> 0.6% of the samples. Pin:
  `WasmLispCompilerTest.anElementOfALiteralTableOrAVectorCallCostsItsOwnBytes`. **Left**: a
  computed `:initial-element` keeps its loop of stores through a boxed counter (44 B a site at
  the default).
- Fused-call defun inlining: a uniquely-defined fixed-arity defun whose single body expression
  is a closed integer-op tree over its parameters (whitelist
  `+ - * mod rem logand logior logxor lognot ash 1+ 1- ldb byte aref`;
  `WasmIntFusionCompiler.isInlinableDefun` -> `Ctx.inlinableDefuns`, NEVER under `--dynamic`)
  is spliced into fused trees at direct call sites; a parameter used more than once is demoted
  to a shared once-evaluated leaf, leaf registration happening at classify time in source order
  to preserve argument evaluation order. An asyncMode `rontolisp:async-defun` is excluded even
  when its rewritten plain defun qualifies textually ([async-await.md](async-await.md)).

## The heap-type encoding landmine
`WasmWriter.writeHeapType` treated any value >= 0x40 as an abstract heap-type code, so
`ref.test`/`ref.cast`/`ref.null` of type indices 64+ produced "invalid heap type" modules. The
boundary is now 0x60 (the abstract range starts at `exn` 0x69), so indices up to 95 encode
correctly. **Trigger: if such a target ever reaches index 96, split the int-parameter
disambiguation into `writeAbstractHeapType`/`writeTypeIndex`.**

## Tests
- `packedIntVector*` in `LispEvaluatorTest` / `JvmLispCompilerTest` /
  `WasmLispCompilerIntegrationTest`; ci-spec `packed-integer-vectors`;
  `WasmLispCompilerTest.anElementOfALiteralTableOrAVectorCallCostsItsOwnBytes`.
