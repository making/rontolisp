# ANSI conformance: what the suite says to fix next

Difficulty: Medium

This item is the READING of `ansi-test/results/interpreter.md`, and of `wasm.md`
and `jvm.md` against it ("The compile paths"): which gap is worth closing, in what
order, and which todo owns it. The numbers live in those reports and are not
duplicated here -- only the ordering, the owner and the reason.

**Re-measure before you read.** `ansi-test/measure.sh` with no argument rewrites
the checked-in baseline; pass every chapter name instead and it writes
`results/partial.md` (a full run is ~8 minutes on 64 cores). Rank from
`results/logs/*.log`, not from the report's reason table -- see "How to count".

## Baseline (re-measured 2026-09-19, suite revision `ca06bd9`)

**15,090 / 19,472 tests pass (77.5%)** -- 1,707 wrong values, 2,675 signalled,
453 top-level forms lost. Against the 13,810 / 19,485 (70.9%) when this file
was last re-ranked, the suite gained ~1,280 tests as the number, byte-array,
stream-constructor and reader-syntax items below landed.

**Every per-row figure in an older table is dead; do not carry one forward.**

## How to count

The report's "Most frequent failure reasons" table is TEST-level (`ERROR`
lines); lost forms are in their own tables and shared aux forms are counted
once. **Every number below is TEST-level `ERROR`/`FAIL` lines from
`results/logs/`.**

Even then a count is an UPPER bound, and it is blind in both directions:

- **Blind upward**: a test that stops erroring often fails for a SECOND reason.
- **Blind downward**: it can only count what is NAMED. A present-but-wrong
  operator is invisible.
- **Measure the effect as a DIFF of failing test NAMES, before and after**, and
  report fixed AND regressed. An ERROR-line census has disagreed with the real
  effect every time it has been checked.

## The ranking

### 1. The `universe.lsp` cascade is still ONE link, and it is out of scope

442 tests (256 `*MINI-UNIVERSE*` + 186 `*UNIVERSE*`) sit behind exactly one form,
still the largest single row on the board:

```lisp
(defparameter *methods*
  (list (find-method #'meaningless-user-generic-function-for-universe nil
                     (mapcar #'find-class '(integer integer integer)))))
```

`find-method` is **decided against** (`.kb/clos.md`, "Out of scope": classes are
compile-time-static and the dispatch tables depend on it). Revisit only if MOP
reflection is ever reopened -- and note that closing it ADMITS ~442 tests that
may then fail.

### 2. In-scope families, ranked by tests billed (2026-09-19)

| family | tests (per-test-name) | owner |
|---|---:|---|
| the stream surface: `open` 142 (`:direction` 49, `:if-exists` 42, `:element-type` 20, `cannot open` 6), residual composite constructors (`make-concatenated-stream` 18, `make-echo-stream` 12, `make-two-way-stream` 11), `clear-input` 11, `file-length` 16 / `file-position` 10 / `file-string-length` 6 | ~200 | `.todo/906` (file-stream residue; `.todo/387` closed with the constructors) |
| `subtypep` valid-p (still under-claiming for compound heads) | 140 | `.todo/214` (secondary values) / `.todo/035` (type system) |
| the printer surface: `print` 126, `write` 58, the `pprint-*` family 153 | ~200 | `.todo/041` (layout + `pprint-*` operators) |
| the array surface: `adjust-array` 96 (`:displaced-to` 40, non-adjustable 18), `make-array` 10 | ~100 | `.todo/905` (`:displaced-to`/adjustability residue; `.todo/043`/`.todo/180` closed without covering it) |
| `loop` | 97 | `.todo/029` (134 names left: validation ~30, dotted `append`, typed init) |
| the reader surface: `read-preserving-whitespace` 27, `set-syntax-from-char` 12, `get-macro-character` 9, `name-char` 9 | ~60 | `.todo/214`, h53 |
| the runtime packages' missing MEMBER table -- `use-package` 21, `intern` 17, `with-package-iterator` 16, `unintern` 16, `find-symbol` 15, `shadowing-import` 13, `shadow` 12, `import` 14, all behind one cause | ~120 | `.todo/917` (`.todo/904` closed 2026-09-20 taking `packages` 35.2% -> 55.1% and measuring the rest down to this) |
| the sequence surface: `make-sequence` 39, `write-sequence` 33, `read-sequence` 29, `fill` 23 | ~120 | `.todo/006` / `.todo/031` |
| compile/loader introspection: `make-load-form` 41, `compile-file` 23, `disassemble` 14, `trace` 15 | ~90 | `.todo/042` |
| condition restarts: `restart-case` 19, `with-condition-restarts` 8 | ~30 | `.todo/039` |
| `copy-structure` (31 by reason -- the failing tests are named `STRUCT-TEST-*`, not `COPY-STRUCTURE`) | 31 | `.todo/907` |
| `upgraded-array-element-type` 11, `formatter` 10, `pathname-match-p` 14 (`boole` 13 implemented 2026-10-31, unmeasured) | ~35 | various |
| `#:test-not` keyword, `:allow-other-keys`, arity (`expects 1 argument, got N`) | ~60 | `.todo/006`, `.todo/031` |

### 3. Decided against -- do not read these as gaps

- MOP reflection: `find-method` (and the 442 above), `compute-applicable-methods`,
  `ensure-generic-function`, `add-method`, `remove-method`,
  `define-method-combination`. `.kb/clos.md`, "Out of scope".
- `slot-value` as a first-class function (53). It is in `CL_MACROS` by design;
  `SLOT-VALUE is a macro or special operator` is the model working.
- `compile-file`/`compile-file-pathname` (30): "no file compiler -- a program
  is compiled whole".
- (`class-precedence-list-foo` was listed here as read-eval and was wrong: one
  unknown specializer lost the whole `defgeneric`. Closed 2026-12-09,
  `.kb/clos.md`; `set-up-packages` was wrong the same way, `.todo/904`.)
- The driver skipping `(in-package ...)` costs one test now (`ansi-test/README.md`,
  "`in-package`"); the `packages` rate is a capability measurement.

## The compile paths (wasm-GC, JVM)

Re-measured 2026-12-02, suite `ca06bd9`, all chapters on each backend (`partial*.md`, the
checked-in series untouched): interpreter 18,781 / 21,780, wasm 16,229 / 21,569, JVM 16,246 /
21,573. The tests the interpreter passes and the backend does not, by a diff of passing NAMES
("How to count"): **2,624 on wasm, 2,604 on the JVM**. Both share the frontend and the `_eval`
runtime, so the causes and counts nearly coincide; rank on both, measure a fix on both.
Re-measure with `ANSI_BACKEND=wasm|jvm ansi-test/measure.sh <every chapter>` (`ansi-test/README.md`;
wasm took 30 minutes, the JVM 25, beside a full test run on the same 64 cores) and bucket from
`results/logs/*-wasm.log`, `*-jvm.log` and `results/work/*/trace.log`.

| # | cause | wasm | JVM | owner |
|---|---|---:|---:|---|
| 1 | a definition made by `eval` (`defstruct-with-tests`, `define-condition-with-tests`, `objects`' `(eval '(defgeneric ...))`): `structures` 918, `conditions` 382, `objects` 125, `environment` 30 (computed names), 17 elsewhere; plus `misc`'s `(compile nil '(lambda ...))` 44 | 1,516 | 1,516 | closed 2026-12-03: a literal form the compiled `eval` cannot run is compiled ahead (`.kb/eval-runtime.md`, "Literal forms compiled ahead"), measured as a name diff over every chapter: wasm 16,464 -> 17,868 (+1,416 / -12), JVM 16,478 -> 17,882 (+1,413 / -9); `structures` 113 -> 996, `conditions` 218 -> 600, `objects` 444 -> 541 / 540, `misc` 692 -> 724 / 690 -> 722; what was left closed 2026-12-05 (a method on `class-name`, a class-allocated slot's dispatch past the JVM's 64 KB): `objects` 556 / 553 -> 568; the computed 30 stay out |
| 2 | `signals-error` evaluates its form through `_eval`, whose application of a built-in checks no keyword list (about 150 of these) | 230 | 231 | `.todo/n62` (done); a literal form the compiled `eval` runs stays its own, so these stay `_eval`'s |
| 3 | the compiled run-time reader (`*read-suppress*` alone 155), plus 84 / 80 tests lost with their forms | 338 | 339 | `.todo/n63`; 2026-12-03 the `reader` chapter went wasm 218 -> 433, JVM 217 -> 432 passing (gap 129 / 130, 80 of them cause 4's) |
| 4 | a top-level `loop` that `eval`s a built `deftest` (a user macro at run time): `cons` 132, `arrays` 66 | 198 | 198 | closed 2026-12-06 (`.kb/eval-runtime.md`, "A macro of the program"): JVM `cons` 1,626 -> 1,794 and `arrays` 1,265 -> 1,332 passing (counts, against the checked-in `results/jvm.md`, same suite revision; the gap to the interpreter is 1 and -34); wasm not re-measured |
| 5 | packages made below the top level or at run time (`set-up-packages` alone 53) | 145 | 145 | closed 2026-12-03 (`.kb/packages.md`, "Run-time packages on the compile paths"): `packages` 298 -> 429 / 499 on both; the 14 left are `.todo/n66`'s packages row and 3 of `.todo/n65`'s closures |
| 6 | refusals of valid programs and compiler crashes (194 / 195 refused tests, 74 lost forms; the `(defparameter x (defmethod ...))` crash costs 118 bisecting compiles of `objects`) | ~55 | ~57 | `.todo/n65` (done); its compiler crashes closed 2026-12-03, the free-variable refusal and the nested `defmacro` 2026-12-04 (`environment` + `eval-and-compile` refused 38 -> 6 on both); 2026-12-06 every chapter, refused 77 / 76 -> 35 / 34, passing names wasm 18,831 -> 18,874 (+43, none fewer), JVM 18,846 -> 18,887 (+42, one `print.backquote.random` swing); 2026-12-07 `streams`, `conditions`, `strings`, `data-and-control-flow` +7 passing names on both, none fewer; 2026-12-09 every chapter, refused 27 -> 24 on both, +78 passing names on each backend and the interpreter (66 `*-CPL`), none fewer but random-input tests; closed 2026-12-24: 19 of the 24 compile (`loop` 14, `restart-case` / `with-simple-restart` 2, macro lambda lists 2, `defgeneric.31`), as do the class, structure and method-combination forms below the top level; of the rest 3 are `trace` (`.todo/042`) and 2 (`macroexpand.3`, `macroexpand-1.3`) read a variable that is unbound on the interpreter too |
| 7 | the residue: evaluation order, `formatter` through `_eval`, `open` element types, a valid program that ends a wasm run, ... | ~140 | ~125 | `.todo/n66` |
| 8 | an erroneous program that traps on wasm instead of signalling | 12 | 1 | `.todo/n40` |

**The order.** 1, 2 and 5 are done (2026-12-03). Then 3 and 4 by size, 6 before 7 because a
refusal costs a whole build, and 8 last (an erroneous program).

**What the driver itself costs**: the `eval`-a-`deftest` loops end a compiled run and the next
run resumes; a `def-syntax-test` (`reader`) is not recognized as a test, so a trap in one costs a
form; a refusal that names no position (the `defmethod`-value crash) is bisected. The first two
are counted above (cause 4, cause 3's lost forms); none changes the ranking.

## The second instrument: the _Practical Common Lisp_ corpus

Peter Seibel's book code -- twelve ASDF systems, diffed byte for byte against
SBCL. Standing verdict in `.kb/asdf.md`, "The _Practical Common Lisp_ book
corpus": it ranks by WHETHER A PROGRAM RUNS AT ALL, while the suite ranks by
TESTS LOST. **An item both instruments name is the one to take first.**

As of 2026-09-08 the corpus needs no shim and names exactly one live gap:
**`.todo/041`'s missing right margin**, which three systems still differ by --
and which the suite independently ranks high (`printer`). On the corpus's axis
it is the last item standing.

## Reading caveat

453 top-level forms are still lost, so every chapter is measured optimistically;
`streams` (56) and `printer` (48) most of all. Closing a gap can LOWER a
chapter's rate by admitting the tests behind it -- that is progress.

`ansi-test/README.md`, "What the numbers are not": the suite tests full ANSI CL,
which rontolisp does not set out to be. A failing test is a statement about the
standard, not automatically a bug worth fixing. Section 3 above is that filter.
