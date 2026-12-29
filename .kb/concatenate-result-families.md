# `concatenate` — the three result families (one contract, four backends)

`compiler/ConcatenateForms` is the ONE home of the contract; user behavior lives in
`doc/{en,ja}/reference/functions/concatenate.md`.

- `resultSpec(designator, closRegistry)` normalizes an EVALUATED designator to
  `ResultSpec(family, elementType, length)` -- families `STRING`, `LIST`, `VECTOR` (bit-vector
  spellings included), `elementType` an `ArrayElementTypes` CODE (`T` for a general
  result), `length` -1 where the type spells none ([seq-conversion-runtime.md](seq-conversion-runtime.md)).
  **The code, not a width**: the packed representations are a closed code space
  and a second width field beside the integer one is what left the float widths with
  nowhere to be for months (`.todo/707`, 2026-09-06). Which representation a code names is
  asked of the representations -- `ConcatenateForms.packedIntWidth` (via
  `LispNames.unsignedByteWidth`) and `isPackedFloat` (via `LispFloatArray.prototypeFor`,
  i.e. the sealed umbrella's own permits). `ResultSpec.intWidth()` is a derived reader kept
  for its callers. `literalResultSpec`/`literalResultFamily` normalize the type AS WRITTEN
  (only a literal `(quote ...)`).
- `expand(cons, normalizeArguments)` is the compile-path lowering from
  `Jvm/WasmExprCompiler`'s `CONCATENATE` case; no per-backend emission. STRING -> a nested
  binary `%string-concat` chain (a lone argument concatenates with `""`, so the result is
  always fresh); LIST -> `(append (coerce a 'list) ... nil)`, the trailing `nil` being what
  makes `append` copy the LAST argument; VECTOR -> that list through `packedVectorCall`:
  `(%seq-int-vector ... width)` for a packed integer code, `(%seq-float-vector ... code)`
  for a packed float one, `(%seq-string ...)` for CHARACTER, `(coerce ... 'vector)` for
  everything else.
- The interpreter keeps its Java builtin over the same `resultSpec`.
- **A COMPUTED result type** (cxml's `` `(vector ,(array-element-type prev)) ``; refused on the
  compile paths until 2026-11-04) lowers to `(funcall #'concatenate TYPE ...)`, in `expand`, where
  the form is known to be a call. The gate is
  `FunctionDesignators.withDataCalledReferences`, which appends a top-level `#'concatenate` for any
  cons spelled `(concatenate NOT-A-QUOTE ...)`: a false positive (a parameter of that name) only
  brings a wrapper the shakers remove. Rewriting the call in that walk instead is not an option, it
  walks lists without knowing their position. A quoted designator naming no family is still refused
  at compile time.
- **`cons` and `null` are list families on every sequence constructor** (`make-sequence`, `map`,
  `concatenate`, `coerce`, literal and computed): `LispMacroExpander.checkedListResult` signals
  SBCL's `make-sequence` type-error over the length, `(integer 1)` for `cons` and `(eql 0)` for
  `null`, for a literal result type (`ConcatenateForms.isNullResultType`; the interpreter takes
  the same lowering for a literal `concatenate`). A computed one: `make-sequence` checks the length
  (`checkedListResult` over the head); `map`, `merge` and `concatenate` answer NIL for no elements and
  signal over the type for any. **Trap: the signal is `%operand-type-error`, not `(error 'type-error ...)`**
  -- the expansion runs after the whole-program gates, so a program with no condition class of its
  own failed to compile (`%OBJ-NEW reached the compiler`). SBCL answers a list for
  `(map 'null f '(1))`. A
  `coerce` to either checks its result as any other type
  ([seq-conversion-runtime.md](seq-conversion-runtime.md), "What `coerce` answers"). ci-spec
  `concatenate-result-families`.

## Direct copy when every argument is already a packed vector (2026-12-30)
- A literal `(concatenate '(vector (unsigned-byte 8|16|32)) ...)` lowers to
  `(%seq-int-vector-concat width (list args...))`, gated by
  `ConcatenateForms.needsSeqIntVectorConcat` (a subset of `needsSeqIntVector`, which
  still gates `%seq-int-vector` for the fallback and the coerce/map sites). When every
  argument is a packed vector of that width, the wrapper allocates the result once and
  copies each argument with `%replace-bulk` (wasm `array.copy`; JVM `_bulkCopy`'s bare
  packed arm: `byte[]`/`long[]` of the same width, `System.arraycopy` -- this also makes
  JVM `subseq` of a packed vector a bulk copy). Any other argument (list, general
  vector, string, another width, a remembered-width general array, a dotted tail) makes
  the helper fall back to the old list route `(append (coerce ... 'list) ... nil)` +
  `%seq-int-vector` with its type errors. The arguments are evaluated once, into the
  rest list's conses.
- The interpreter's `concatenateBuiltin` has the same direct path over `LispIntVector`
  arguments of the result width (`LispIntVector.copy`), else its old element walk.
- JVM literal `(concatenate 'string ...)` with the mutable-producer flip on compiles to
  `_strConcatMut(Object[])` (`JvmStringConcatCompiler.compileConcatenateMut`): every
  argument a quote-framed `String` or a length-4-header character vector builds one
  fresh character vector; a character vector's `int[]{cp}` elements are copied BY
  REFERENCE (characters are immutable values and every store replaces a slot). Anything
  else falls back to the `%string-concat` chain + `_toMutStr` over the same temporaries.
  Wasm and interpreter string lowering unchanged.
- Measured 2026-12-30 (64 cores, load 19-28; doubling 16 -> 16,777,216 elements, wall
  / peak RSS; base and new built in the same worktree; `--native` and the binary's
  interpreter before are the 2026-12-29 table's):

  | | octets before -> after | `'string` before -> after |
  | --- | --- | --- |
  | wasmtime | 8.49 s, 1.62 GB -> 0.08 s, 65 MB | 0.06 s, 62 MB -> 0.04 s, 51 MB |
  | `--native` | 5.6 s, 1.60 GB -> 0.04 s, 35 MB | 0.03 s, 34 MB -> 0.04 s, 35 MB |
  | JVM class | 5.96 s, 2.31 GB -> 0.17 s, 159 MB | 2.36 s, 1.60 GB -> 0.43 s, 405 MB |
  | the binary's interpreter | 2.8 s, 0.97 GB -> 0.07 s, 103 MB | 0.28 s, 0.26 GB -> 0.32 s, 246 MB |
  | the jar's interpreter | 2.61 s, 2.19 GB -> 0.87 s, 356 MB | 1.09 s, 525 MB -> 1.09 s, 520 MB |

  The `FetchSpecE2eTest` corpus (29 cases, `a-large-body-arrives-whole-across-chunks`
  included, four legs at once) peaked at 0.49 GB (interpreter), 0.66 GB (JVM), 1.11 GB
  (native executable) and 1.20 GB (component wasmtime), 2.69 GB together, in 9.4 s of
  test time at load 95 (`.kb/test-execution.md` had 2.1-2.9 GB per leg).

- Wasm fuel: 8 concatenations of 65536 octets ~242 M -> ~19 M (budget 64 M in
  `WasmLispCompilerIntegrationTest#concatenateKeepsThePackedElementType`).
- Size: hello-clack, httpbin Worker, spring-di (`--optimize=size`) and every
  size-report program (raw and gzip -9) are byte-identical; hello-ningle is +575 raw /
  +331 gzip (fast-http's multipart parser concatenates to `simple-byte-vector`, so it
  carries the copy helper).
- Pins: ci-spec `concatenate-packed-element-type` (direct widths, mixed args,
  fill-pointer, masking, type errors) and `concatenate-result-families` (string
  doubling, surplus code point, fill pointer, mutation isolation);
  `JvmLispCompilerTest#compileAndRunConcatenatePackedVectorsCopiesThroughTheBulkCopy`
  (bytecode shape: `$pctSEQ-INT-VECTOR-CONCAT` calls `_bulkCopy`, `SC-PROBE` calls
  `_strConcatMut`).

## Packed `(unsigned-byte 8|16|32)` vector results
ANSI requires the result to BE the requested type, so these build the PACKED representation
(`.kb/packed-integer-vectors.md`).

- `%seq-int-vector` (`LispNames.SEQ_INT_VECTOR`, `cl` internal, a `BuiltinFunctionWrappers`
  entry): `(coerce seq 'list)`, one of three LITERAL
  `(make-array (length l) :element-type '(unsigned-byte N))` allocations, then a `do` loop of
  `%aset`. The element type must be LITERAL for each backend's packed recognizer, hence three
  allocations. A CALL, not inline (`.kb/wasm-function-body-size.md`).
- Gate: `needsSeqIntVector(program)`. The same flag forces the JVM's `usesIntArray` gate on; wasm-GC
  needs no forcing.
- **Trap: element type is a SHAPE rule, not a position rule** -- `(vector T ...)` leads with
  it while `(simple-vector SIZE)` carries a SIZE, so reading position 1 unconditionally makes
  `(simple-vector 41)` a specialized request. Unsupported widths stay general vectors.

## `map` and a type known only at run time
- **`(map 'TYPE ...)`** reads the same `resultSpec`: `ConcatenateForms.resolvedMap`, asked first by the
  interpreter and both compilers, lowers a packed code to the helper over `(map 'list ...)`, and a `deftype`
  alias to its family's spelling (`map` refused an alias until 2026-11-05 and answered a general vector for
  `'(simple-array (unsigned-byte 8) (*))`; on wasm that vector then trapped in a function declaring the
  type, measured on fast-http's parser). `needsPackedVector` reads `map`'s designator too.
- **Every computed type** (`coerce`, `concatenate`, `map`, `merge`, `make-sequence`, and each taken as a
  function) asks `%make-array-et` for its vector ([seq-conversion-runtime.md](seq-conversion-runtime.md)). A
  miss is a general vector, not an error: a type built with no packed element type spelled in the source,
  `type-of` of a string in a program spelling no `character`.
- **An element type that is itself a `deftype` name** (`(vector octet)`) is what it names: at a literal type
  in `LispMacroExpander.sequenceTypeNamed`, which `resultSpec` reads the designator through, at a computed
  one in `%make-array-et-alias`.
- Pinned by ci-spec `map-and-coerce-build-the-vector-their-result-type-asks-for`, standalone because the
  concatenated corpus names every builder.

## Packed FLOAT vector results
`single-float` / `double-float` / `bfloat16` are members of the same code space, so the same
designator rule builds a packed float array (`.kb/vec.md`) -- landed 2026-09-06 (`.todo/707`);
before it, both operators answered a GENERAL vector from a list source and the ARGUMENT
UNCHANGED from an already-packed one, at every float width.

- `%seq-float-vector` (`LispNames.SEQ_FLOAT_VECTOR`, `cl` internal, a
  `BuiltinFunctionWrappers` entry): `%seq-int-vector`'s shape with the ArrayElementTypes
  CODE in place of the width -- `(coerce seq 'list)`, one LITERAL `(make-array (length l)
  :element-type '<name>)` per packed float code, then the same `do` loop of `%aset`. The
  arms are DERIVED (`packedFloatElementTypeCodes()` filters `specializedCodes()` through
  `ConcatenateForms.isPackedFloat`), so a fourth width is reachable here as soon as it is
  reachable from `make-array`.
- **Two helpers, not one over the whole code space**, so each rides its own gate
  (`needsSeqFloatVector` beside `needsSeqIntVector`) and a program asking for one packed
  family carries none of the other's allocations. On the JVM the float gate forces
  `usesFloatArray` exactly as the integer one forces `usesIntArray`.
- **bfloat16 is interpreter + JVM only** and the refusal reaches THIS path because the
  representation is chosen at the helper's `make-array`: on wasm-GC that arm compiles to
  `WasmArrayCompiler`'s call-time signal, so a program that never names the width is
  unaffected and one that does gets `UnsupportedFloatWidth`'s sentence at the call, the
  same one a literal `(make-array :element-type 'bfloat16)` gets (`.kb/bfloat16.md`).
  `--no-gc` has no `coerce` operator and refuses a non-string `concatenate` family, so it
  never reaches either helper.
- No fold: `PureBuiltinFolder` bakes a literal `(coerce '(...) '(vector (unsigned-byte N)))`
  into a packed literal and has no float twin -- a float table builds through the helper at
  run time on every backend.

## CHARACTER vector results build a STRING
Until 2026-09-06 (`.todo/714`) `character` was the one specialized code with no packed
vector arm: a `(vector character)` result stayed a GENERAL vector, so `array-element-type`
answered `t`, `typep` against `(simple-array character (*))` was false, and the value did
not print or `stringp` as a string -- SBCL answers `character` / `stringp` T / `"ab"` for
the same calls, because a `(vector character)` result IS a string in CL.

- The decided shape is what `make-array`'s `:element-type 'character` already builds: a
  mutable `LispString`, not an immutable value borrowed from the `'string` family. That
  keeps the designator meaning ONE thing everywhere it names `character` -- `make-array`,
  `coerce` and `concatenate` all answer the same representation for it.
- `packedVectorCall`'s CHARACTER arm is `(%seq-string elements)` -- the STRING family's own
  element-to-string builder, reused rather than re-derived, so `(coerce seq '(vector
  character))` and `(concatenate '(vector character) seq)` build the identical value from
  the identical elements.
- `Environment.concatenateBuiltin` -- the interpreter's own `concatenate`, which does NOT go
  through `ConcatenateForms.expand`/`packedVectorCall` at all (it re-derives the packed int
  and float arms directly over the same `resultSpec`) -- needed its own CHARACTER arm too:
  `charVector(fn, elements)`, the shared tail also used by the interpreter's `%seq-string`.
- `Environment.appendSequenceElements` ends its list walk at nil and signals `APPEND`'s
  `LIST` type-error for a dotted tail (`(concatenate 'list '(1 2 . e) '(3))`), as the
  compiled paths' `(append ...)` does.
- Gate: folded into `needsSeqString(program)` -- a `concatenate` / `coerce` whose result
  type asks for `(vector character)` always needs `%seq-string` (unlike the STRING family's
  own gate, which only fires for a non-literal-string argument), via the same
  `needsPackedVector` scan `needsSeqIntVector` / `needsSeqFloatVector` use.

## `coerce` shares those arms
- `resolvedCoerce(cons, closRegistry)`: same `resultSpec`, same helpers, same gates (widened to a
  `coerce` designator at index 2). The three coerce sites consult it BEFORE
  `LispMacroExpander.expandCoerce`, which has no registry: a `deftype` of ANY type becomes the `coerce` to
  what it names (an alias of `string` or `bit-vector` built a general vector, one of `double-float` left an
  integer), a length its check. A type spelled out that packs nothing -> null -> byte-identical output.
- Width test lives in `LispNames.unsignedByteWidth` / `packedVectorWidth` (root package)
  because `PureBuiltinFolder` asks from `macro`, which may not import `compiler`;
  `packedVectorElementType` is the SHAPE rule both of them and the float side read.

## A user deftype alias resolves through the class registry
`resultFamily(designator, closRegistry)` resolves a non-built-in designator through
`ClosRegistry.findDeftype`, transitively and depth-capped (fast-http's
`'simple-byte-vector`); registry-carrying entry points are `literalResultFamily`, `expand`,
`needsSeqString`. **Ordering**: the WASM compiler runs that scan AFTER
`expandTopLevelDefinitions` so the registry is populated. The interpreter builtin is
re-registered with the evaluator's registry (`Environment.concatenateBuiltin`). The
`#'concatenate` wrapper has no registry at run time and reads its type through `%deftype-alias`; a program
with no such alias keeps the wrapper's bytes.

## String family takes any character sequence (`%seq-string`)
`(concatenate 'string "a" '(#\b #\c) #(#\d) nil "e")` = `"abcde"` on every backend; a
non-character element is an error, not a silent `princ`. `%seq-string`
(`LispNames.SEQ_STRING`, `cl` internal) is `(lambda (x) (if (stringp x) x (coerce x 'string)))`
-- the loop emitted once, inside it.

Gate: `needsSeqString(program)` -- true when the PROGRAM ITSELF writes a
`(concatenate 'string ...)` with a non-literal-string argument, OR a `concatenate` /
`coerce` whose result type asks for `(vector character)` (which always needs the helper,
literal arguments included -- see "CHARACTER vector results build a STRING" above); the
flag rides `Ctx.usesSeqString` (which `WasmAsyncEmit.freshCtx` inherits). Correctness, not
optimization: `LispMacroExpander` emits `(concatenate 'string ...)` during CODEGEN long after
the scan, and wrapping those would call a helper the gate did not inject.

## First-class value, computed `coerce`, `--no-gc`
- `BuiltinFunctionWrappers.concatenateWrapper` (`REFERENCE_GATED_FUNCTIONS`, injected only on
  `(function concatenate)`) builds the string family itself and hands the list of the elements to
  `%list-as-sequence` for every other, as `map` and `merge` do. A `#'concatenate` reference gates
  `%seq-string` in (`usesSeqString`) for that arm, no packed helper.
- **The wrapper mirrors `expand`'s VALUES, not its shape, and must not FOLD** -- it is the
  arm `apply` reaches with a runtime argument list, so its argument count is the DATA's and
  not the program text's. Its string arm sizes the result once (`mapcar` normalize, a
  `reduce` for the total, `make-string`, a second `reduce` carrying the write offset into
  `replace`) and its list arm folds from the RIGHT (`:from-end t`); both used to fold left
  through `%string-concat` / `append`, which cost the sum of the prefixes
  (`.kb/string-accumulate-cost.md`). The call-position `stringChain` above keeps its binary
  chain on purpose, because there the argument count is written in the source.
- `LispMacroExpander.expandComputedCoerce` dispatches on the designator's head over the same
  families, each arm the SAME body the literal path emits, plus `t` as identity.
- `NoGcWasmCompiler.compileConcatenate` builds strings in linear memory, never through
  `expand`; a non-string family is a compile error (`.kb/no-gc-scalar-wasm.md`).

## Pinning
- ci-spec `concatenate-result-families`, `concatenate-packed-element-type`,
  `coerce-packed-element-type` (literal and computed side by side),
  `coerce-packed-float-element-type` (bfloat16 deliberately absent -- it is pinned per
  backend instead), `concatenate-coerce-vector-character-builds-a-string`.
- `LispEvaluatorTest#evalConcatenate*`, `#evalSeqIntVectorHelper`, `#evalSeqFloatVectorHelper`,
  `#evalCoerceKeepsThePackedElementType`,
  `#evalCoerceAndConcatenateKeepThePackedFloatElementType`,
  `#evalConcatenateAndCoerceToVectorCharacterBuildAString`.
- ci-spec `concatenate`, `concatenate-as-a-function-value-keeps-the-packed-element-type` (the
  computed type and its aliases too); `JvmLispCompilerTest#compileAndRunConcatenate*`,
  `#compileAndRunCoerceKeepsThePackedElementType`,
  `#compileAndRunCoerceAndConcatenateKeepThePackedFloatElementType`,
  `#compileAndRunCoerceAndConcatenateToVectorCharacterBuildAString`.
- `WasmLispCompilerIntegrationTest#concatenate{BuildsListAndVectorResultTypes,ResolvesADeftypeAliasResultType,KeepsThePackedElementType}`,
  `#coerceKeepsThePackedElementTypeAndBakesALiteralTable`,
  `#coerceAndConcatenateKeepThePackedFloatElementType` (carries the bfloat16 refusal text),
  `#coerceAndConcatenateToVectorCharacterBuildAString`.
- `eval/PackedFloatReachabilityTest#everyPermitIsReachableThroughCoerceAndConcatenate`,
  `#everySpecializedElementTypeCodeSurvivesCoerceAndConcatenate` (CHARACTER included, with
  a character literal in place of the integer every other width accepts) and
  `#theSpecializedCodeSpaceNamesExactlyThePackedFloatPermits` -- the third is what makes the
  second a pin rather than a shrinking loop.
- `IroncladE2eTest` (HKDF vector), `LackEcosystem*E2eTest` lack legs.
