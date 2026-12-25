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
- Not served: `:test`, `:test-not`, `:key` (a literal designator is called directly in line),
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
  the per-site budgets.
- ci-spec `position-find-and-parse-integer-decide-their-keywords-at-run-time`: `:from-end`,
  `:start` / `:end` and a nil `:end`, `find`'s element, the call's evaluation order, bounds and
  non-sequence type-errors, both values, a computed radix and `:junk-allowed` (checked against
  SBCL). Every other ci-spec case of the three runs through the helpers too: the corpus is one
  program.
