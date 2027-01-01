# ANSI conformance: what the suite says to fix next

Difficulty: Medium

This item is the READING of `ansi-test/results/interpreter.md`, `wasm.md` and `jvm.md`: which gap
is worth closing, in what order, and which todo owns it. The reports hold the numbers; this file
holds the ordering, the owner and the reason.

**Re-measure before you read.** `ansi-test/measure.sh` with no argument rewrites the checked-in
baseline; pass every chapter name instead and it writes `results/partial.md` (2026-12-25, 64 cores
at load ~80: 10 minutes for the interpreter, 11 for wasm and 6 for the JVM). Rank from
`results/logs/*.log`, not from the report's reason table -- see "How to count".

## Where it stands (2026-12-25, suite revision `ca06bd9`)

| backend | before | after |
|---|---|---|
| interpreter | 19,527 / 21,894 (89.2%) | not run again as a whole; `objects` 644 -> 803 (2027-01-01; JVM and wasm 719 -> 773), `types-and-classes` 493 -> 607 (2027-01-01; JVM 497 -> 595, wasm 496 -> 594), `structures` 1,141 -> 1,344, `data-and-control-flow` 1,350 -> 1,378, `eval-and-compile` 263 -> 282 |
| wasm (Preview 1) | 19,256 / 21,920 (87.8%, the report of 2026-12-23) | 20,410 / 21,923 (93.1%) |
| JVM | 19,269 / 21,920 (87.9%, the report of 2026-12-23) | 20,442 / 21,922 (93.2%) |

"After" is this day's work: `find-method` of a `defmethod`'s method (491 tests stood behind one form
of `universe.lsp`), `format`'s `~^` and its parameters (176), `defstruct` options, the standard type
names in a package of its own, `(cadr x y)`, and the driver running the suite as the suite runs
itself (`ansi-test/README.md`, "How a run works").
What landed beside it the same day (the second round of `.todo/n66`, the result types of the sequence
functions) is in the JVM's numbers and in the wasm ones of `objects`, `structures` and
`data-and-control-flow`; the other wasm chapters are half a day older. The daily report gives the
interpreter's total.

**Every per-row figure in an older table is dead; do not carry one forward.**

## How to count

The report's "Most frequent failure reasons" table is TEST-level (`ERROR` lines); lost forms are in
their own tables and shared aux forms are counted once. Every number below is TEST-level
`ERROR`/`FAIL` lines from `results/logs/`.

- **First ask whether the row is the suite's.** Run one test of a family by hand, here and on SBCL.
  2026-12-25 about 150 rows were the driver's own (the package, `deftest`'s properties, the data
  files), and a dozen more fail on SBCL the same way (`loop.1.40`-`.43`, `format.f.5`/`.8`,
  `subtypep.member.17`).
- **Blind upward**: a test that stops erroring often fails for a SECOND reason.
- **Blind downward**: a count sees only what is NAMED. A present-but-wrong operator is one row, or
  none: the wrong answers ranked first below are 1 to 11 rows each.
- **Measure the effect as a DIFF of failing test NAMES, before and after**, and report fixed AND
  regressed. An ERROR-line census has disagreed with the real effect every time it was checked.

## The ranking

By what a valid program meets, a silent wrong answer before a signalled error before an argument
that is not checked; the count (failing rows on wasm) orders within a class.

| # | family | rows | owner |
|---|---|---:|---|
| 3 | small wrong answers: `#'bit` of another rank, a modify macro's order, `sort` and `subseq` of a dotted list (the ~75 rows counted 2026-12-25 are answered but `gensym`'s five, `.todo/156`'s; the suite not run again) | - | `.todo/p84` |
| 4 | types: `deftype` under a compiled `eval` (12), a class without a name (3), a class object as the type of `coerce` (1); the other 17 of the chapter are decided (2027-01-01) | 16 | `.todo/035` |
| 5 | logical pathnames as files (11), `close` of a composite stream (4), a wild name where one file is named (7), the version of a pathname (12) | ~40 | `.todo/p58` |
| 7 | the printer: the printer variables inside an array (47), `*print-circle*` (13), `readtable-case`, a symbol that reads back as a number; and a list the ordinary operators lay out on one line | ~130 | `.todo/041` |
| 8 | `loop`: a name bound twice is not refused (33), a dotted `append`, the zero of a typed `sum` | 51 | `.todo/029` |
| 9 | the reader on the compile paths: `set-syntax-from-char` of a character pair (81) and what a compiled `read` refuses | 120, 39 on the interpreter too | `.todo/h77` |
| 10 | names without a definition: `trace` 15, `disassemble` 14, `file-author` 11, `time`'s stream 8, `room` 5 | ~85 | `.todo/042` |
| 11 | `format`: a ratio under `~b`, `~/name/`'s parameters, `~w,dF` | 29 | `.todo/001` |
| 12 | the compile paths' residue | ~60 | `.todo/n66` (what no test of the suite shows) |

## Decided against -- do not read these as gaps

- `(typep (find-class 'foo) 'structure-class)` of a structure is nil (`.kb/clos.md`): 48 rows, all but two
  of `structures`.
- A float is a double and `single-float` a subset of its values (`doc/en/reference/data-types.md`):
  about 100 rows of `numbers`, the trigonometric functions over a `float` prototype most of all.
- A vector of element type `nil` is no string: about 45 rows, most of what `strings` has left.
- All that `objects` has left (60 rows on the interpreter, 2027-01-01; `.kb/clos.md`, "Out of scope"):
  `(type-of #'g)` of a generic is a function, `ensure-generic-function` checks nothing, an initarg
  nothing declares is accepted, and the smaller ones listed there.
- What `conditions` has left (2027-01-01; `.kb/error-handling.md`): `condition-27-reader-is-generic`,
  `make-condition.3`/`.4`, a `type-error` in SBCL too, and on the compile paths `warn.14`.
- `slot-value` as a first-class function. It is in `CL_MACROS` by design.
- `compile-file` and `compile-file-pathname`: 24 rows and the 14 of `make-load-form.order`.
- A package's value is its name's keyword (`.kb/packages.md`): `rename-package.*`, `delete-package.*`, about 20.
- `deftype` answers nil (documented).
- `char-upcase` has a case for characters SBCL takes for caseless ones (`.kb/characters-code-points.md`):
  `char-lessp.3`, `char-greaterp.3`, `char-not-lessp.3`, `char-not-greaterp.3`.
- `fixnum` is 63 bits on wasm, `most-positive-fixnum` 2^30 - 1 there at run time.

## The compile paths (wasm-GC, JVM)

By a diff of passing NAMES the interpreter passes and the backend does not (2026-12-25): **219 on
wasm, 201 on the JVM** (2,624 and 2,604 on 2026-12-02). They share the frontend and the `_eval`
runtime, so most causes coincide; measure a fix on both.

| cause | wasm | JVM | owner |
|---|---:|---:|---|
| `set-syntax-from-char` of a pair of characters | 81 | 81 | `.todo/h77` |
| `objects`: a definition (27) or a call (2) of a form `eval` computes, two literal `defgeneric`s (2027-01-01) | 31 | 31 | stays out (`doc/en/guides/eval-limitations.md`, `.kb/clos.md`, "Out of scope") |
| a definition made of data the program computes (`documentation.*` in `environment`) | 20 | 20 | stays out (`.kb/eval-runtime.md`) |
| an `eval`'d `defgeneric` or `defclass` of a computed name (`complement.9`, `psetf.35`, `rotatef.35`; the `defsetf` and `constantp` rows of this line pass, 2026-12-27) | 3 | 3 | stays out (`doc/en/guides/eval-limitations.md`) |
| `misc.162`/`.175`/`.176`/`.280`/`.527`/`.530`/`.533`: random `(compile nil lambda)` forms | 7 | 7 | none: find the causes first |
| `most-positive-fixnum` read at compile time (`case.5`, `incf.9`, `function.17`, ...) | 12 | 0 | decided |
| `always`/`thereis` beside an accumulation refuses the build | 6 | 6 | `.todo/029` |
| `user-homedir-pathname` without a `HOME` | 3 | 0 | `.todo/042` |
| the rest, one to three rows a chapter | 14 | 11 | `.todo/p84` |

The other way round, `make-symbol.6` and `copy-symbol.4`/`.5` pass compiled and fail on the interpreter:
`.todo/156`.

**What the driver itself costs**: a refusal without a position is bisected, 6 to 8 compiles of the
chapter each. No form of `objects` is one any more: the chapter takes 30 s on the JVM and 50 s on wasm
(2027-01-01). Such a form stands in the call of a user macro (the suite's `report-and-ignore-errors`);
the same form at the top level, in a `handler-case` or in another package names its line
(`.kb/source-positions.md`, "Phase 2").

## The second instrument: the _Practical Common Lisp_ corpus

Twelve ASDF systems, diffed byte for byte against SBCL (`.kb/asdf.md`, "The _Practical Common Lisp_
book corpus"): it ranks by WHETHER A PROGRAM RUNS AT ALL, while the suite ranks by TESTS LOST. **An
item both instruments name is the one to take first**, and there is one: `.todo/041`'s ordinary
printing operators, which lay no list out at the right margin (three systems differ by it).

## Reading caveat

A lost form hides the tests behind it, so a chapter that has one is measured optimistically: on every
backend the loops over random symbols that do not end (`hash-tables`, `packages`, `printer`).
Closing a gap can LOWER a chapter's rate by admitting tests -- that is progress.

`ansi-test/README.md`, "What the numbers are not": the suite tests full ANSI CL, which rontolisp
does not set out to be. A failing test is a statement about the standard, not automatically a bug
worth fixing. "Decided against" above is that filter.
