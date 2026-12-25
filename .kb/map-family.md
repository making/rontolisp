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
  dotted tail is the operator's type-error, as in call position. `mapcan`/`mapcon` over N lists collect their
  pieces and are the one-list call over them; `#'car` there would put the name in every module's data (`projection`).
- Wrappers are injected UNGATED; `--optimize` strips unreferenced ones. **Never gate them on
  `referencesFunctionValue`**: a missed reference then answers one list silently. Interpreter
  built-ins ARE the function objects, so `maplist`/`mapcon`/`mapl` also need `defineFunction`
  registrations, else `#'maplist` is undefined while both compile backends wrap it happily.

## Errors
A non-list argument and a dotted list's tail
are the operator's catchable `type-error`, `<NAME>: The value X is not of type LIST`, on every
backend (wasm-GC: EH mode; a trap outside it); `nil` is a valid empty list
(`.kb/error-handling.md`, "A wrong-type argument names its operator"). The check sits at the walk's
END, so it costs no loop a test. **A `mapcan`/`mapcon` piece is never checked**: it becomes the cdr of what stands
before it, an atom too, as `nconc` has it (`(mapcan (constantly 1) '(a))` is 1, ANSI `mapcan.11`, `mapcon.4`). `(mapcan #'list)`
-> `<NAME> expects at least 2 arguments` (`LispEvaluator.requireMapLists`, `expandMapFamily`, and
an `UnsupportedOperationException` from the emitter -- a compile error, the count is static).

## `map` is a different lowering
`expandMap` reads operands by INDEX (it serves vectors and strings), its list read carrying a cons
cursor with the indexed read as fallback (`.kb/seq-coerce-runtime.md`). `(map 'string ...)` collects
its characters in a list, each through `(%check-character c nil)` -- an element that is none is an
unnamed `CHARACTER` type-error -- and builds the result ONCE: one call of the shared
`%reversed-chars-to-string`, a proper list of characters in reverse, the accumulator's order. Its
answer is the kind of string the backend makes in one pass: on wasm (`_rev_chars_to_string`) a
MUTABLE one, a character vector made at its size and filled from its end; on the JVM
(`_revCharsToString`) an immutable one, which the program-written forms still wrap; the
interpreter's strings are mutable. The conversions to a string (`coerce`, `concatenate`'s arguments,
the sequence operators) call the same helper ([seq-conversion-runtime.md](seq-conversion-runtime.md)).
Open defect: `make-string` yields a mutable character VECTOR whose `(char v i)` renders the whole
vector per access -- quadratic in the READ (`.kb/adjustable-arrays.md`, `.kb/geom.md`).

A high surrogate followed by a low one in the list is the ONE character the pair spells wherever a
module joins pairs: the interpreter and the JVM join as they build, wasm when the vector is next read
as UTF-8 (`_charvec_to_str`, `pairsJoined`: a Java program). java-spec
`a-string-has-its-everyday-surface-and-two-constants-of-a-text-are-one` (`String.replace` of a char
beside its other half).

### Speed (2026-12-24)
400,000 elements, ms, median of 25 (5 runs x 5 rounds after a warm-up call, ONE SHAPE PER PROCESS),
arms interleaved, load 30-90. Before: a string of each element, joined pairwise.

| | wasm before | after | component before | after | JVM before | after |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `(map 'string #'code-char v)` | 136 | 29 | 145 | 31 | 451 | 81 |
| `(map 'string #'identity l)`, `l` characters | 106 | 38 | 116 | 37 | 329 | 87 |
| `(coerce l 'string)` | 115 | 31 | 92 | 33 | 180 | 67 |
| `(coerce v 'string)` | 140 | 40 | 142 | 37 | 156 | 46 |
| `(map 'string #'char-upcase s)` | 294 | 90 | 285 | 91 | 314 | 83 |
| `(concatenate 'string "a" l)` | 139 | 74 | 158 | 70 | 162 | 46 |
| `(coerce s 'list)` | 50 | 17 | 49 | 16 | 19 | 10 |
| `(coerce s 'vector)` | 85 | 27 | 83 | 24 | 70 | 61 |
| `(reverse s)` | 228 | 65 | 209 | 65 | 191 | 60 |
| `(remove #\a s)` | 176 | 54 | 186 | 64 | 196 | 77 |
| `(map 'vector #'code-char v)` (reference) | 36 | 31 | 35 | 31 | 117 | 106 |

The interpreter, 5 runs, before -> after: 2,610 -> 570, 4,638 -> 1,216 and 37 -> 40 for the first
three (its `coerce` has a native arm of its own).

**Trap: one process running several shapes in a row is not a measurement of the later ones.** In a
probe that ran `map 'string` first, the BEFORE arm's later `map 'list`/`map 'vector` rows read 2-3x
faster than the AFTER arm's with the same code -- the before arm's string loop allocated enough
garbage to leave wasmtime's GC heap larger and the JVM's JIT warmer. Compile one shape per program
and give each a warm-up call.

### Size (2026-12-24)
**Trap: a string builder must not bring a UTF-8 encoder of its own.** One that wrote the immutable
bytes straight from the list was 364 B, inlined into `concatenate 'string`'s argument conversion,
which nearly every module holds: 21 of the size report's 39 modules GREW, by 7-301 B. Filling a
character vector takes 81 B and leaves the encoding to `_charvec_to_str`, which a module with a
mutable string has already. Those 21 and three Spring Workers, raw / `gzip -9`:

| | before | after |
| --- | ---: | ---: |
| zlib, `--optimize` | 129,424 / 38,452 | 126,960 / 38,141 |
| zlib, `--optimize=size` | 67,626 / 29,888 | 67,152 / 29,581 |
| httpbin's Worker | 126,502 / 55,412 | 125,820 / 55,358 |
| hello-clack's | 638,889 / 266,479 | 637,145 / 266,120 |
| hello-ningle's | 1,265,873 / 499,890 | 1,263,049 / 499,337 |
| `examples/java/http/Server.java` | 165,348 / 77,796 | 164,625 / 77,696 |
| hello-servlet | 212,779 / 101,231 | 212,020 / 101,383 |
| hello-mvcfn-spring's Worker | 652,898 / 394,758 | 651,906 / 394,665 |
| spring-boot-webmvc's | 3,322,637 / 1,916,855 | 3,246,430 / 1,865,033 |
| spring-boot-rest-client's | 3,394,457 / 1,953,815 | 3,317,132 / 1,902,279 |

The other fourteen are 476-2,115 B smaller raw; hello-servlet's is the one `gzip` that grew. Of the
report's other 18, httpbin-ningle's Worker is 2,854 B smaller, the four `--optimize=off` modules
4,118-4,513, and the rest are the same raw size.

Small programs lose more: `(concatenate 'string "Hello, " x)` alone 8,120 -> 6,079, `(reverse s)`
9,455 -> 7,138, `(coerce l 'string)` 7,728 -> 4,725. Of 54 of them two grew: `(map 'string f l)` under
a `handler-case` by 37-44 B, for the type-error (it was a `simple-error`), and `(coerce l 'vector)` by
4 B at the default level. Their JVM classes went from 1,446,541 to 1,375,243 B, none larger.

## Divergences from CL
`mapcan`/`mapcon` use non-destructive `append`, not `nconc` (documented). `every`/`some` are a
separate SEQUENCES family, N-ary via `LispMacroExpander.expandEverySomeFamily` +
`BuiltinFunctionWrappers.everySomeWrapper`; no lowering shared.

## The wrapper's `apply` and the emission gates
`mapFamilyWrapper` bodies call `apply`, and the wrappers are injected after the scan of the SOURCE that
opens the apply tier: against WASM's stub a call answers nil. `BuiltinFunctionWrappers.APPLY_USING_FUNCTIONS`
lists such wrappers -- **any new wrapper whose body calls `apply` must join it** -- for that scan (`#'mapcar`)
and for the JVM's injection; what a name in quoted data, a fold or `intern` reaches, WASM decides after Pass 2
([eval-runtime.md](eval-runtime.md), "Gating").

## Tests
ci-spec `mapcar-as-a-first-class-value-over-many-lists`,
`{mapc,mapcan,maplist,mapcon,mapl}-over-many-lists`; `LispEvaluatorTest`,
`JvmLispCompilerTest` and `WasmLispCompilerIntegrationTest` `#mapFamily*`/`#mapcarAsValue*` cases,
plus `WasmLispCompilerIntegrationTest#applyUsingWrapperReachedByFuncallCompilesAndRuns` -- each
assertion of the last must be the ONLY form in its program.
