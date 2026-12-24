# The `map*` family over N lists

**Invariant**: `mapcar`/`mapc`/`mapcan`/`maplist`/`mapcon`/`mapl` take a function plus ANY number
of lists, on all four backends, in call position AND as a value; one arg per list; stop at the
SHORTEST list; zero lists is an error, never a one-list call.

**Trap**: the count is static in call position, so a backend compiling only `(op f l)` emits a
plausible WRONG list, not an error.

## Implementations
- `LispMacroExpander.expandMapFamily` (`maplist`/`mapcon`/`mapl`). Axes: `tails` (cdrs, not cars),
  `MapAccumulation` `COLLECT`/`CONCATENATE`/`DISCARD` (`DISCARD` answers the FIRST list). Lowering:
  `let` (function, then lists, left to right), `do` ending on `(or (atom #c0) (atom #c1) ...)`
  whose result forms `%check-list` every cursor first; `do` steps before testing, so `cdr` never
  sees the atom.
- Inline emitters `Jvm/WasmMapcarCompiler`, `Jvm/WasmMapcCompiler`, `Jvm/WasmMapcanCompiler`: slot
  per list, exit when ANY cursor is not a cons, then check every cursor is a list,
  `_invoke_<nLists>`/`dispatch_<nLists>`.
  **`ctx.indirectCallArities` must get `nLists`, not 1** -- a stale `1` trapped a two-list `mapc`
  on WASM. A literal `#'name`/`'name` of matching arity is called DIRECTLY via
  `Wasm/JvmDesignatorCall`, registering no arity (`.kb/optimize-dead-code-elimination.md`).
- Interpreter `LispEvaluator.mapFamilyValues` + `mapValues`/`mapForEffect`/`mapcanValues` --
  **the reference the compile backends are diffed against; widen it first.**
- `BuiltinFunctionWrappers.mapFamilyWrapper` (value path, RUNTIME count): one
  `(lambda (f l &rest more) ...)` for all six. Every cursor is `%check-list`ed as it is taken (the
  initial lists and each `cdr` step), so **`(member nil ls)` is exhaustion** and a non-list or
  dotted tail is the operator's type-error, as in call position.
- Wrappers are injected UNGATED; `--optimize` strips unreferenced ones. **Never gate them on
  `referencesFunctionValue`**: a missed reference then answers one list silently. Interpreter
  built-ins ARE the function objects, so `maplist`/`mapcon`/`mapl` also need `defineFunction`
  registrations, else `#'maplist` is undefined while both compile backends wrap it happily.

## Errors
A non-list argument, a dotted list's tail and a non-list PIECE a `mapcan`/`mapcon` function answers
are the operator's catchable `type-error`, `<NAME>: The value X is not of type LIST`, on every
backend (wasm-GC: EH mode; a trap outside it); `nil` is a valid empty list
(`.kb/error-handling.md`, "A wrong-type argument names its operator"). The check sits at the walk's
END, so it costs no loop a test. `(mapcan #'list)`
-> `<NAME> expects at least 2 arguments` (`LispEvaluator.requireMapLists`, `expandMapFamily`, and
an `UnsupportedOperationException` from the emitter -- a compile error, the count is static).

## `map` is a different lowering
`expandMap` reads operands by INDEX (it serves vectors and strings), its list read carrying a cons
cursor with the indexed read as fallback (`.kb/seq-coerce-runtime.md`). `(map 'string ...)` collects
its checked characters in a list and builds the result ONCE: one call of the shared
`%reversed-chars-to-string` (a proper list of characters in reverse, the accumulator's order, sized
before the first write and written backwards -- JVM `_revCharsToString`, wasm
`_rev_chars_to_string`, interpreter `Environment`). **Every literal `(coerce x 'string)` runs
`coerceToStringBody`**, a `(map '%seq-string-result #'identity ...)`. Open defect: `make-string`
yields a mutable character VECTOR whose `(char v i)` renders the whole vector per access --
quadratic in the READ (`.kb/adjustable-arrays.md`, `.kb/geom.md`).

### The result is built once (2026-12-24)
The string arm used to build a string of each element and join the pieces pairwise (inline at every
site, O(n log n) in the total length). Measured 400,000 elements, ms, median; wasm and JVM 5 runs x 5
rounds (one warm-up call first, ONE SHAPE PER PROCESS), interpreter 5 runs x 1 round; load 110-140,
before/after from one tree interleaved:

| | wasm before | wasm after | component before | component after | JVM before | JVM after | interp before | interp after |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `(map 'string #'code-char v)` | 212 | 77 | 179 | 75 | 382 | 120 | 2610 | 570 |
| `(map 'string #'identity l)` (characters) | 167 | 90 | 214 | 87 | 415 | 78 | 4638 | 1216 |
| `(coerce l 'string)` | 161 | 87 | 209 | 85 | 137 | 70 | 37 | 40 |
| `(map 'vector #'code-char v)` (reference) | 52 | 55 | 53 | 52 | 156 | 134 | 1218 | 1281 |

Exit (within twice `(map 'vector ...)` on the compiled backends): wasm 77 vs 55, component 75 vs 52,
JVM 120 vs 134 (medians; mins 53/36, 49/45, 61/58). The interpreter's `coerce` has its own native
fast arm, so it moved with nothing.

**Trap: one process running several shapes in a row is not a measurement of the later ones.** In a
probe that ran `map 'string` first, the BEFORE arm's later `map 'list`/`map 'vector` rows read 2-3x
faster than the AFTER arm's with the same code -- the before arm's string loop allocated enough
garbage to leave wasmtime's GC heap larger and the JVM's JIT warmer. Compile one shape per program
and give each a warm-up call.

### Size
`%reversed-chars-to-string` is one function (JVM `_revCharsToString`, wasm `_rev_chars_to_string`,
interpreter `Environment`). Wasm raw / `gzip -9 -n`, 2026-12-24, before -> after: `(map 'string
#'identity l)` 10,749 -> 8,443 (4,866 -> 4,066 gz), `(coerce l 'string)` 10,421 -> 8,388, the
ci-spec corpus as one module 11,382,610 -> 11,371,433 (gz 1,981,900 -> 1,980,396). A program with one `concatenate 'string` normalizer
(`%SEQ-STRING`, whose body is `coerceToStringBody`) GROWS: zlib `--optimize=size` 67,842 -> 68,017
(+175), `--component` 70,051 -> 70,226, clack 651,387 -> 651,786 (+399), ningle 1,293,752 ->
1,294,051 (+299). The old inline pairwise join was only 184 B of wasm; the new UTF-8 encoder is
364 B (written compactly: width as 1 + three compares, one continuation loop; the unrolled ladder
was 486 B and +297/+521/+421), inlined into the single caller `%SEQ-STRING`; clack/ningle also pay
~100-220 B of call-index LEB growth from the one added function in the bulk block. The programs
that build through a program-written `map 'string`/`coerce` shrink (their `PRINT_VAL` also loses
the print-object arms `%princ-piece` used to pull in); a program without either is byte-identical
but for the build-info strings.

## Divergences from CL
`mapcan`/`mapcon` use non-destructive `append`, not `nconc` (documented). `every`/`some` are a
separate SEQUENCES family, N-ary via `LispMacroExpander.expandEverySomeFamily` +
`BuiltinFunctionWrappers.everySomeWrapper`; no lowering shared.

## The wrapper's `apply` and the WASM emission gate
`mapFamilyWrapper` bodies call `apply`; WASM's `_apply` is gated on `usesEval`, which scans the
SOURCE, and wrappers are injected AFTER that scan -- `#'mapcar` as a value in a program with no
other `apply` got a nil-answering stub. `BuiltinFunctionWrappers.APPLY_USING_FUNCTIONS` lists such
wrappers and `referencesApplyingWrapper` answers for them; `WasmLispCompiler.usesEval` consults
it. **Any new wrapper whose body calls `apply` must join that set.**

## Tests
ci-spec `mapcar-as-a-first-class-value-over-many-lists`,
`{mapc,mapcan,maplist,mapcon,mapl}-over-many-lists`; `LispEvaluatorTest`,
`JvmLispCompilerTest` and `WasmLispCompilerIntegrationTest` `#mapFamily*`/`#mapcarAsValue*` cases,
plus `WasmLispCompilerIntegrationTest#applyUsingWrapperReachedByFuncallCompilesAndRuns` -- each
assertion of the last must be the ONLY form in its program.
