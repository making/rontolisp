# ANSI conformance: what the suite says to fix next

Difficulty: Medium

This item is the READING of `ansi-test/results/interpreter.md`, `wasm.md` and `jvm.md`: which gap
is worth closing, in what order, and which todo owns it. The reports hold the numbers; this file
holds the ordering, the owner and the reason.

**Re-measure before you read.** `ansi-test/measure.sh` with no argument rewrites the checked-in
baseline; pass every chapter name instead and it writes `results/partial.md` (2027-01-02: 10 minutes
for the interpreter, 5 for the JVM and 8 for wasm, one at a time). Rank from `results/logs/*.log`, not
from the report's reason table -- see "How to count".

## Where it stands (2027-01-02, suite revision `ca06bd9`)

| backend | 2026-12-25 | 2027-01-02, before | 2027-01-02, after |
|---|---|---|---|
| interpreter | 19,527 / 21,894 (89.2%) | 21,278 / 21,933 (97.0%) | 21,337 / 21,934 (97.3%) |
| JVM | 20,442 / 21,922 (93.2%) | 21,118 / 21,933 (96.3%) | 21,173 / 21,935 (96.5%) |
| wasm (Preview 1) | 20,410 / 21,923 (93.1%) | 21,110 / 21,933 (96.2%) | 21,161 / 21,934 (96.5%) |

Between the last two columns stand `#n(` of the reader (6 rows of the interpreter's) and the causes no
todo owned: a class object as the result type of a sequence function (11), `subtypep` of `member` and
`eql` (8), `format`'s `~{` over an atom (7), the restarts of a taken package name and of an import conflict
(6), the datum of a call of a non-function (4), `step` (4), `symbol-macrolet` of a global's name (3), a
`tagbody` statement whose macro answers an atom (2), `sxhash` of a circular list (1, which hung its
chapter), an array handed to `eval` (1), and single checks (8).

**Every per-row figure in an older table is dead; do not carry one forward.**

## How to count

The report's "Most frequent failure reasons" table is TEST-level (`ERROR` lines); lost forms are in
their own tables and shared aux forms are counted once. Every number below is TEST-level
`ERROR`/`FAIL` lines from `results/logs/`.

- **First ask whether the row is the suite's.** Run one test of a family by hand, here and on SBCL.
  `loop.1.40`-`.43`, `format.f.5`/`.8`/`.45`/`.46`/`.46b`, `formatter.f.45`/`.46`/`.46b`, `map.48`,
  `map.error.11` and `symbolp.3` fail on SBCL the same way;
  `defun.4` calls a function the file defines behind it; `input-stream-p.4`, `output-stream-p.4` and
  `open-stream-p.3`/`.5` open a file of a directory `scratch/` the driver does not make.
- **Some rows are random**: `print.backquote.random.*`, `print.array.*`, `print.symbol.random.*` and
  the like pass or fail by the printer variables a run draws, one or two a run either way.
- **Blind upward**: a test that stops erroring often fails for a SECOND reason.
- **Blind downward**: a count sees only what is NAMED. A present-but-wrong operator is one row, or none.
- **Measure the effect as a DIFF of passing test NAMES, before and after**, and report fixed AND
  regressed. An ERROR-line census has disagreed with the real effect every time it was checked.
- **A right answer can lose a row**: `types.7c` passed while `(subtypep '(eql :cl) 'symbol)` was unknown,
  and fails since it is true, a package being a keyword.

## The ranking

What a valid program meets comes first, a silent wrong answer before a signalled error before an argument
that is not checked; the count is the interpreter's failing rows that are not decided.

| # | family | rows | owner |
|---|---|---:|---|
| 1 | the printer: the printer variables inside an array (~45), a symbol that reads back as a number of `*print-base*` (~18), `readtable-case` (13), the pprint dispatch table (14), `*print-circle*` (~14), a text a `formatter` writes that holds one of the layout's own markers, U+FDD0 to U+FDDF (`%pp-mark`) (5: `format.a.8`, `format.s.8`, `formatter.c.1a`/`.2a`/`.4a`), `print-unreadable-object` without a body (3) | 125 | `.todo/041` |
| 2 | the reader: `#nA` of contents that are no list (21), a symbol read from `\:`, which `find-symbol` does not find (3), `#p#.(...)`, `with-standard-io-syntax.23`, `peek-char.20`/`.21` | 28 | `.todo/h77` |
| 3 | an uninterned symbol is its spelling (`gensym`, `copy-symbol`, `make-symbol`) | 19 | `.todo/156` |
| 4 | `format`: `~:c` of a control character (3), the digits of `format.e.26` | 4 | `.todo/001` |
| 5 | docstrings of a variable, `apropos-list`'s keywords, `proclaim` | 12 | `.todo/042` |
| 6 | an anonymous class (`type-of.8`-`.10`), the element types of two float vectors (`upgraded-array-element-type.8`) | 4 | `.todo/035` |
| 7 | `print`'s leading newline and trailing space (`print.2`/`.3`) | 2 | `.todo/215` |
| 8 | singles without an owner, below | 22 | this item |

### The singles

Each is one cause. What is known of it (2027-01-02, SBCL 2.2.9), for whoever takes one:

- `symbol-function.error.4`: `(setf (symbol-function 10) f)` and `(setf (fdefinition 10) f)` are a
  `simple-error` on the interpreter and ACCEPTED by compiled code; SBCL signals a `type-error`, `SYMBOL`.
  Both are `%set-symbol-function`.
- `read-byte.error.5`: `(read-byte t)` and `(read-byte nil)` read standard input; SBCL refuses a designator.
- `file-length.error.3`: a synonym stream of no file is refused, with an expected type it is of.
- `values-list.error.4`, and `(apply f 1 2)`: a `simple-error`, `APPLY: last argument must be a list`, pinned
  as such in ci-spec, `WasmLispCompilerIntegrationTest` and `.kb/error-handling.md`. SBCL: a `type-error`
  whose datum is the tail.
- `make-pathname-error-*` (5): `directory` of `(:absolute :up)`, `(:absolute :back)` and of `:wild-inferiors`
  with `:up` behind it is a `file-error`.
- `load.17`: `*load-pathname*` and `*load-truename*` hold a string, not a pathname.
- `defstruct.error.3`/`.4`: `:predicate` beside `(:type ...)` without `:named` must be refused.
- `get-setf-expansion.1`: the store form should call `#'(setf f)`. `define-compiler-macro.4`: a compiler
  macro of a `(setf f)` name.
- `with-hash-table-iterator.9`, `loop-finish.error.1`: `macroexpand` and `macro-function` with the environment
  do not see the local macro, which is rewritten ahead.
- `flet.51`, `labels.26`: a local function `(setf t)` or `(setf nil)`.
- `modules.7`/`.8`: `require` with a pathname or a list of them (it takes a string; a compile splices the file).
- `random.error.3`: the expected type is `REAL`, which 0 satisfies.
- `no-extra-symbols-exported-from-common-lisp`: `while` is exported from `cl`.

## Decided against -- do not read these as gaps

- `(typep (find-class 'foo) 'structure-class)` of a structure is nil (`.kb/clos.md`): 48 rows of
  `structures` and three of `types-and-classes`.
- A float is a double and `single-float` a subset of its values (`doc/en/reference/data-types.md`), and no
  operation on one traps (`.kb/error-handling.md`): 97 rows of `numbers` and `misc`, and `subtypep.float.2`.
- A vector of element type `nil` is no string: 48 rows, and `equal.13`/`.14`, `intern.3`, `write-string.2`,
  `write-line.2`, `with-input-from-string.10`, `length.string.4`, `pprint-logical-block.7`.
- All that `objects` has left (60 rows on the interpreter; `.kb/clos.md`, "Out of scope"), and the four
  rows of `types-and-classes` on `standard-generic-function`.
- What `conditions` has left (3 rows; `.kb/error-handling.md`), and on the compile paths `warn.14`.
- `compile-file` and `compile-file-pathname`: 23 rows, `load.18`, `eval-when.1`, and the 14 of
  `make-load-form.order`. `load`'s `:verbose` and `:print` write nothing (`load.5` to `.13`, 7).
- A package's value is its name's keyword (`.kb/packages.md`): `rename-package.*`, `delete-package.*`,
  `packagep.1`, `find-symbol.4`, `import.5`, `package-name.13`, `type-of.1`, `types.7c`,
  `universe-elements-in-at-most-one-disjoint-type`: 27.
- A pathname is a flat namestring (`.kb/pathnames.md`), with no version and no device: `merge-pathnames.*` 5,
  `make-pathname.8`/`.11`, `wild-pathname-p.23`-`.25`, `open.error.17`, `pathname-device.7`,
  `pathname-match-p.4`.
- The interactive operators (`dribble`, `ed`, `inspect`, `break`, `*break-on-signals*`, `-`): 6.
- Extensions: `find-all-symbols` and `read-line` take what CL refuses, `equalp` compares two instances of a
  structure of another type (`find-all-symbols.error.2`, `read-line.error.2`/`.3`, `equalp.36`).
- A backslash before a character other than `"`, `\`, `n`, `t` and `r` stays in a string literal
  (`doc/en/reference/data-types.md`): `syntax.sharp-bar.8` to `.10`.
- `char-upcase` has a case for characters SBCL takes for caseless ones (`.kb/characters-code-points.md`):
  `char-lessp.3`, `char-greaterp.3`, `char-not-lessp.3`, `char-not-greaterp.3`.
- `fixnum` is 63 bits on wasm, `most-positive-fixnum` 2^30 - 1 there at run time.

## The compile paths (wasm-GC, JVM)

By a diff of passing NAMES the interpreter passes and the backend does not (2027-01-02): **180 on
wasm, 167 on the JVM** (219 and 201 on 2026-12-25). They share the frontend and the `_eval`
runtime, so most causes coincide; measure a fix on both.

| cause | wasm | JVM | owner |
|---|---:|---:|---|
| `set-syntax-from-char` of a pair of characters (74) and 7 other reader rows | 81 | 81 | `.todo/h77` |
| a definition of a form `eval` computes: `objects` 26, `environment` 18, `complement.9`, `psetf.35`, `rotatef.35` | 47 | 47 | stays out (`doc/en/guides/eval-limitations.md`, `.kb/clos.md`, "Out of scope") |
| `deftype` in such a form | 12 | 12 | `.todo/035` |
| `objects`, others: `change-class.error.4`, `make-instance.error.2`, `defgeneric.34`, `defgeneric.error.22`, `setf-class-name.2` | 5 | 5 | `.todo/n66` |
| `pprint-logical-block.error.*`: a `:prefix` that is no string shows a Java `NullPointerException` on the JVM and TRAPS on wasm; the stream `nil` of `pprint-indent`, `pprint-newline` and `pprint-tab` | 9 | 9 | `.todo/041` |
| `loop.4.7`/`.4.8`/`.5.error.3`/`.4`: `macroexpand` at run time | 4 | 4 | stays out |
| `misc.162`: a `labels` function of a form built at run time has an `&optional` parameter | 1 | 1 | stays out (`doc/en/guides/eval-limitations.md`) |
| `misc.176`: a `return-from` in the default of an `&optional` parameter, in a lambda `compile` is handed quoted, leaves the block with two values more than its own (below) | 1 | 1 | `.todo/n66` |
| `most-positive-fixnum` at run time (`case.5`, `incf.9`, `function.17`, ...) | 11 | 0 | decided |
| `print.backquote.random.12`, a random row | 1 | 0 | none |
| one each: `make-package.error.1` (the compile registers a literal name, so the first call never conflicts), `string.fold.1`, `load-pathname.1`, `load-truename.1`, `warn.14`; `adjust-array.basest.11`/`.string.11` on the JVM; `apply.4`, `misc.253a` and `listen.7` (`listen` refuses a file stream) on wasm | 8 | 7 | `.todo/n66` |

The other way round, `make-symbol.6` and `copy-symbol.4`/`.5` pass compiled and fail on the interpreter:
`.todo/156`.

`misc.176` in one line, `(5 NIL NIL)` for `(5)`: `(multiple-value-list (funcall (compile nil '(lambda (c) (block b
(flet ((g (x &optional (y (return-from b c))) x)) (multiple-value-call #'g (values 1)))))) 5))`. The same lambda written
in the program answers `(5)`, its lambda list being lowered ahead: `LispMacroExpander.exitPart` takes a lambda list for
names, so `settleExits` leaves the exits of its defaults alone.

**What the driver itself costs**: a refusal without a position is bisected, 6 to 8 compiles of the
chapter each. Such a form stands in the call of a user macro (the suite's `report-and-ignore-errors`);
the same form at the top level, in a `handler-case` or in another package names its line
(`.kb/source-positions.md`, "Phase 2").

## The second instrument: the _Practical Common Lisp_ corpus

Twelve ASDF systems, diffed byte for byte against SBCL (`.kb/asdf.md`, "The _Practical Common Lisp_
book corpus"): it ranks by WHETHER A PROGRAM RUNS AT ALL, while the suite ranks by TESTS LOST. **An
item both instruments name is the one to take first**, and there is one: `.todo/041`'s ordinary
printing operators, which lay no list out at the right margin (three systems differ by it).

## Reading caveat

A lost form hides the tests behind it, so a chapter that has one is measured optimistically: on every
backend `packages` (`find-all-symbols.1`, a loop quadratic in the symbols) and `printer`
(`print.cons.random.2`, `format.logical-block.circle.3`: `*print-circle*`).
Closing a gap can LOWER a chapter's rate by admitting tests -- that is progress.

`ansi-test/README.md`, "What the numbers are not": the suite tests full ANSI CL, which rontolisp
does not set out to be. A failing test is a statement about the standard, not automatically a bug
worth fixing. "Decided against" above is that filter.
