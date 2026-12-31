# `position`, `find` and `parse-integer` are one function a program shares

**Invariant: on the JVM and wasm-GC compile paths, a program spelling two or more `position` /
`find` calls with no `:test`, `:test-not` or `:key` calls `%position-runtime` from each of
them, and one spelling two or more `parse-integer` calls calls `%parse-integer-runtime`; a
program of one such site compiles it in line, byte-identical to a build without the
helpers.** The answers are the in-line expansion's on all four backends.

## The mechanics
- `LispMacroExpander.positionRuntimeWrapper()` / `parseIntegerRuntimeWrapper()`, injected by
  `JvmLispCompiler` / `WasmLispCompiler` beside `%sort-runtime` ([sort.md](sort.md)); a site
  routes to a helper exactly when `ctx.functions` holds it
  (`expandPosition` / `expandFind` / `expandParseInteger` with `helperPresent`).
- **The call**: `(%position-runtime item seq start end from-end bounded find)` and
  `(%parse-integer-runtime string start end radix junk-allowed bounded)`. An absent keyword
  passes its default; `bounded` is t where the call spells `:start` or `:end`, so only a
  spelled bound is checked, as in line (`%check-bounds` on a list with a nil end walks it).
  A computed keyword value binds first, in the call's order (`KeywordTail`), as in line.
- **`%position-scan`** (`LispNames.POSITION_SCAN`) is the position helper's whole body, expanded
  by each compiler with its own array gate: built in Java with `arraysExist` true it would
  name `aref` in a JVM class whose gate is off. The scan reads the element once into a
  variable (its answer may be the element, chosen at run time); the type-error names `find`
  or `position` by the `find` argument. Spelled nowhere else.
- **The parse-integer helper** probes its radix (`digit-char-p` of `#\0`) unless it is 10, and
  answers both values by its tail's `values`: the `%mv-spill` channel the site's consumer
  reads, as the in-line expansion's literal `values` did ([multiple-values.md](multiple-values.md)).
  Its arguments are all evaluated before the string's `length`, where the in-line expansion
  took the length before `:radix` and `:junk-allowed`: only a non-sequence string with a
  side-effecting radix form could tell.
- **The gate counts the program's sites, not the wrappers'** (`sharesPositionRuntime`,
  `sharesParseIntegerRuntime`): every builtin wrapper is generated and few are reached, and a
  `#'parse-integer` alone spells two sites. A wrapper's site still calls a helper that is there.
- Not served, by the helper or by `%string-position`: `:test`, `:test-not`, `:key` (a literal designator is called
  directly in line),
  the `-if` / `-if-not` variants, `--no-gc` (`NoGcInternalForms` rewrites an exact module's
  `position` to its own search first), the interpreter.

## Numbers (2026-12-04, wasmtime 51, default level)
- **A site**, five against four in one defun (`WasmLispCompilerTest`): wasm `position` 815 -> 21,
  `find ... :start` 973 -> 21, `parse-integer ... :start` 2,429 -> 19; JVM class 616 -> 24,
  751 -> 26, 3,278 -> 26. The helpers: wasm 981 and 2,706 B, JVM 478 and 1,799 B of code.
  Per-site inline in a larger function was 0.9 to 1.3 KB (`.kb/java-frontend.md`, "What k82
  left").
- **Examples** (wasm / component / JVM class, B): `ring-hello` 598,579 -> 580,069 /
  1,358,304 -> 1,318,869 / 639,961 -> 626,466; `text.clj` 500,831 -> 491,403;
  `bundled-namespaces.clj` 2,378,814 -> 2,357,634; `http-client.clj` component 1,755,624 ->
  1,678,270; Starlark `targets.star` 223,290 -> 214,176. 83 of 113 corpus outputs (39
  programs, three targets) are byte-identical: no helper is injected there.
- **The one that grew**: `state.clj` on the JVM, 418,838 -> 419,800 (wasm 373,953 -> 373,835):
  its library spells two sites, one reached, so the helper serves one call. A gate after the
  shaker would need a second compile.
- **Fuel** (a loop over short strings): three `position`/`find` sites over strings 500.4 M ->
  421.7 M; two over lists
  110.6 M -> 117.0 M (+6%, the call); `parse-integer` 328.1 M -> 329.4 M. JVM wall time within
  run-to-run noise (20 M iterations, three rounds alternated).

## A character in a string, at the wasm speed levels (`%string-position`)
**Invariant: at the speed levels a scan by `eql` (no `:test`, `:test-not` or `:key`) whose item is a character and
whose sequence is no list asks `_str_position` first: the index, -1 where the string holds none, or nil for what it
does not decide. The checks and the walk run behind a nil alone, so every type-error is still theirs.** Not decided: a
character vector with storage of its own, a view, what is no string, a bound that is no fixnum or none of the string's.
The size levels and a defun declared `(speed 0)` never ask, and their modules are byte-identical.

- **Asked in front of `vectorp`, `length` and the bounds checks**, which an answer makes unnecessary. Behind them a
  module is 25-30 B smaller, and 150,000 misses in 8 characters take 26 ms where they take 16.
- **`characterp` of the item, then `listp` of the sequence, as the value of a variable**: the type fold
  ([wasm-ref-type-fold.md](wasm-ref-type-fold.md)) then drops question, variable and function from a program whose items
  are no characters or whose sequences are no strings, to the byte. `listp` first, or a block the answer leaves, kept
  3 to 13 B in programs over lists.
- **A character is one number**: its bytes are folded as they pass (the first with its sign, then 64 times that plus the
  next with its sign) and compared to the wanted code plus a constant of its width (`foldOffset`). No character's is
  another's or that of a longer one's first bytes (checked over every code), so the comparison need not ask where a
  character ends.
- **The walk ends at the character count, not at the closing quote**: every reader of octets decodes, so a string holds
  no malformed ones ([tcp-sockets.md](tcp-sockets.md)). A symbol's name is told by byte 0, which is always there
  ([symbol-runtime-api.md](symbol-runtime-api.md)).

CPU ms less the start-up (2026-12-31, wasmtime 51, the least of five; as many calls as pass some 3,000,000 characters,
150,000 at most), before -> now; `find` as `position`:

| string of | 8 | 64 | 1,000 |
|---|---|---|---|
| ASCII, no hit | 61 -> 16 | 115 -> 16 | 117 -> 14 |
| ASCII, the first | 20 -> 12 | 24 -> 14 | |
| ASCII, the middle one | 51 -> 13 | 99 -> 13 | 115 -> 11 |
| 3-byte characters, no hit | 92 -> 22 | 176 -> 32 | 167 -> 34 |
| `:from-end t`, the last / no hit | | | 110 -> 8 / 111 -> 9 |

Lists, general vectors, packed ones, buffers and views: unchanged. `(find c "eq,;")` asked for its value 153 -> 40 ns.
Whole programs: lines cut at commas by `position` and `subseq` 317 -> 192 ms, `bench-report/heldout/words.lisp`
437 -> 345.

Raw / `gzip -9` at the default level: the function 245-252 B, the question 53-64 (once, in `%position-runtime`, where a
program has two sites), so +244 to +357 for a program that looks for a character in a string: `words.lisp` 12,782 / 6,091
-> 13,074 / 6,237, httpbin 107,412 / 42,034 -> 107,717 / 42,182, hello-clack 241,298 / 98,133 -> 241,653 / 98,258,
hello-ningle 1,210,248 / 349,863 -> 1,210,605 / 350,032. Nothing for any other (`size-report`'s rows, a jzon parse and
stringify). At `--optimize=off`, which drops nothing, +379 for every module.

Tried and not taken: the wanted bytes compared as a word that rolls (+386 to +414 B, no faster); a walk for one-byte
characters alone (85 B less, a multi-byte string as slow as before). An arm for a character vector with storage would
be some 100 B; its elements are objects already, 20 ns each, as a list's.

## `elt` (2026-12-25)
- **On the wasm size levels an `elt` site is a call of `%elt-runtime`** (`LispMacroExpander.eltRuntimeWrapper`, body
  `%elt-read`: `(if (listp seq) (car (%elt-cell seq idx)) (aref seq (%elt-index seq idx)))`), injected whenever dead code is
  eliminated and shaken when no site is left. A speed level writes the dispatch in line; so does the JVM, whose
  `_eltCell` / `_eltIndex` are methods already. A string's element is read by `aref`, not a `char` arm of its own.
- **A declared simple array is an `aref` at the site** (`WasmArrayCompiler.declaresSimpleArray`): it has no fill
  pointer, and through the helper a `(simple-array (unsigned-byte 8) (*))` loop went from 57 to 277 ms.
- Sizes, with the index check included, raw / `gzip -9`: hello-clack 490,697 / 220,713 -> 488,398 / 219,990,
  hello-servlet 192,616 / 95,532 -> 192,316 / 95,412, hello-mvcfn 224,820 / 113,725 -> 224,534 / 113,534, httpbin
  112,991 / 53,091 -> 112,980 / 53,084; `(setf elt)`'s check added nothing to any. A one-line program over a
  list alone, `--optimize=size` and no handler, grows by 69 B (825 -> 894: the array arm's length walk).
- 5 M reads, ms, before -> after, wasm: vector 300 -> 235, string 640 -> 166, list 20 -> 25, a store 136 -> 155;
  the interpreter: vector 3,239 -> 2,255, list 487 -> 355, a store 2,819 -> 4,645 (one more call); the JVM unchanged.

## Pinning tests
- `WasmLispCompilerTest.aSequenceOperatorSiteDoesNotCarryItsOwnCopyOfTheSharedConversions`:
  the per-site budgets, and that a program looking for no character holds nothing of `%string-position`.
- `WasmLispCompilerIntegrationTest.aCharacterVectorIndexAgreesAcrossTheFourSpellings` (the fuel of a scan of a string),
  `#compileCharVectorEltAndCoerce` (every representation, bounds, both ends, a program's only site).
- ci-spec `position-find-and-parse-integer-decide-their-keywords-at-run-time`: `:from-end`,
  `:start` / `:end` and a nil `:end`, `find`'s element, the call's evaluation order, bounds and
  non-sequence type-errors, characters of one to four bytes, both values, a computed radix and `:junk-allowed` (checked
  against SBCL). Every other ci-spec case of the three runs through the helpers too: the corpus is one
  program.
