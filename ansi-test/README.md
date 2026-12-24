# ANSI conformance measurement

Runs the [ANSI Common Lisp test suite](https://gitlab.common-lisp.net/ansi-test/ansi-test)
against the rontolisp **interpreter** and writes `results/interpreter.md`, or compiles each
chapter to **wasm-GC** or the **JVM** and writes `results/wasm.md` or `results/jvm.md`.

```bash
ansi-test/fetch.sh      # clone the suite at the pinned revision into suite/ (git-ignored)
ansi-test/measure.sh    # run every chapter, rewrite results/interpreter.md
ansi-test/measure.sh cons numbers   # one or more chapters only
ANSI_BACKEND=wasm ansi-test/measure.sh   # the same on wasm-GC: results/wasm.md
ANSI_BACKEND=jvm ansi-test/measure.sh    # the same on the JVM: results/jvm.md
```

The report names the suite revision it measured; bump it in `fetch.sh`.

## Who runs the whole suite

`.github/workflows/ansi-report.yaml`, daily, and it commits the refreshed
`results/interpreter.md`, `results/wasm.md` and `results/jvm.md` with `[skip ci]` when --
and only when -- a count moved.
The checked-in report is therefore a series measured by one machine with one
stall window, which is what makes a moved number mean something. Run the
workflow by hand (`workflow_dispatch`) after a change expected to move it.

Locally, measure a chapter at a time: a subset run writes `results/partial.md`
(`partial-wasm.md`, `partial-jvm.md`) and leaves the baseline untouched, so it cannot overwrite the series with a
number taken on a different machine.

## How a run works

`AnsiCompliance` (parent) starts one child JVM per chapter (`AnsiChapterRunner`), which
loads `rt-shim.lisp` and then the chapter's files in the order the suite's own `load.lsp`
loads them, preceded by the aux files `gclload1.lsp` loads. A nested loader
(`printer/format/load.lsp`) is replaced by the files it loads, which are relative to the
chapter directory, as the suite's own `*default-pathname-defaults*` makes them. A file a
test file loads itself (`(compile-and-load "roman-numerals.lsp")`) runs ahead of it, once.

The run must be the suite's own, or a row says nothing about rontolisp. Three things around
the tests decide hundreds of results:

- **The package.** `rt-shim.lisp` defines the suite's `REGRESSION-TEST` and `CL-TEST` and
  leaves `CL-TEST` current, where each chapter's `(in-package :cl-test)` keeps it. A test names
  its package (`CL-TEST::X`, `(find-package "CL-TEST")`), so in any other one it compares
  symbols of two packages.
- **The properties.** `(deftest name :notes (...) form value...)`: the form comes after them.
- **The files.** The suite runs in its `sandbox/`, whose data files the tests open, so each
  chapter's scratch directory starts as a copy of it.

Two properties of the driver decide what the numbers mean:

- **A form is the unit, not a file.** Each top-level form is split out of the source
  (`TopLevelSplitter`), read, and evaluated on its own under `catch (Throwable)`. A form
  the reader rejects, or one that leaves a raw Java exception or a `StackOverflowError`,
  costs exactly that form -- without this, one such form early in a 700-test file would
  hide every test behind it and the chapter would score zero for one gap. When the failing
  form is itself a `deftest`, a raw exception the shim's own `handler-case` cannot catch
  (an `UnsupportedOperationException`, or a condition type it does not recognize as
  `error`) is attributed to that one test as an `error` line, exactly like a caught one --
  it costs nothing beyond the test it came from. Only a non-`deftest` form (an aux
  `defparameter`/`defun`) that fails this way still costs every test behind it, since the
  driver has no test name to charge it to.
- **A hang is the only thing that costs more than one form.** The child prints a progress
  marker per form; when the parent sees no output for `-Drontolisp.ansi.stall` seconds
  (45 by default) it kills the child, reads the form index off the last marker, and
  re-runs the chapter with that form skipped.

Each chapter runs in its own scratch directory under `results/work/` (git-ignored, like
`results/logs/`): the `files` and `streams` chapters create, rename and delete files in the
working directory, and a run must not leave that in the repository root.

## How a compiled run works

`ANSI_BACKEND=wasm` or `jvm` starts `AnsiCompiledChapterRunner` instead (`CompiledBackend`
names the two). It writes the same forms, each preceded by a progress marker, as ONE
program, compiles it in its own JVM and runs it in the chapter's scratch directory: `-o
chapter.wasm` (the Preview 1 backend) under `wasmtime run --dir .`, the directory preopened,
or `-o chapter.jar` under `java -jar chapter.jar` with the JVM's default stack and heap. The
compile path takes a program whole, so the interpreter's per-form guard has two
counterparts:

- **A form the compiler refuses is taken out, and the chapter compiled again.** A
  refused `deftest` is a `refused` test; any other refused form is a lost form. The
  compiler reports one refusal per compile, so a chapter costs one compile per refused
  form. A refusal that names no position, or a wrong one (the same refusal survives the
  named form's removal, and does not first appear at the form it names next), is found by
  bisecting the chapter's forms.
- **A form that ends the run ends every form behind it** -- a raw trap, a condition no
  handler takes, an exit, a stall. On the JVM a `StackOverflowError` inside a test is
  the test's own `handler-case`'s, an `error`, where wasm traps: 2 tests ended the run on
  the JVM, 39 on wasm (2026-12-01). A `deftest` so lost is an `ended the run` test and is skipped at
  run time on the next run (`*ansi-skip*`, read from standard input), which costs a run,
  not a compile; any other form is taken out and the chapter compiled again. The next run
  resumes there (`*ansi-resume*`): the forms before it run again, their tests do not, and
  the earlier run's results for them are kept. A test whose body leaves state a later test
  reads would see the difference; on the eight chapters whose runs resumed past tests
  (arrays, cons, data-and-control-flow, numbers, pathnames, reader, strings, symbols)
  every test's result was the same with and without the resume (2026-12-01).

Runtime `eval` of a `deftest` (a chapter that builds its tests in a `loop` around `eval`)
expands the shim's macro as the interpreter does (`doc/en/guides/eval-limitations.md`), so the
tests such a form defines run.

A full wasm run took 21 minutes with 12 chapters at a time on 64 cores (2026-12-01): 1,847
compiles and 235 runs, `objects` alone 475 compiles and most of the wall time. A full JVM run took
25 minutes with 8 at a time (2026-12-01): 1,845 compiles and 185 runs, `objects` 481. Each
chapter's `results/work/<chapter>-<backend>/trace.log` says what each compile and run answered.
To measure a few chapters at a time and render the whole report from their logs, run the
chapters in groups and then
`ANSI_BACKEND=wasm ANSI_REUSE_LOGS=1 ansi-test/measure.sh` (or `jvm`): a chapter with a log in
`results/logs/` is parsed from it instead of run.

`rt.lsp` itself is not loaded -- see the comment at the top of `rt-shim.lisp` for why. The
shim supplies `deftest` and the RT specials the aux layer reads; everything else the tests
call comes from the suite's real `auxiliary/*.lsp`.

## Reading the report

- `pass` / `fail` / `error` count TESTS: a test that returned the wrong values fails, one
  that signalled counts as an error. The distinction is worth keeping -- a wrong value is a
  semantics bug, a signalled error is usually a missing operator.
- `refused` / `ended the run` (compiled backends only) count TESTS the compile path lost:
  the compiler refused the test's form, or the form ended the program. Both are in the
  `tests` denominator. The report's gap table ranks the chapters by passing tests the
  interpreter has and the backend does not, which is the ranking input for compile-path
  work.
- `top-level forms lost` counts FORMS of the chapter's own files the driver could not read,
  could not evaluate (on a compiled backend: could not compile, or ended the run), or had to
  skip. Every test such a form would have defined is missing from the other columns, so a
  chapter with a high count is measured optimistically.
- The auxiliary files every chapter loads (`SuiteLayout.PREFIX`) hold forms that fail
  identically in all of them. They are counted ONCE, in the `shared auxiliary files` row and
  the `Shared auxiliary forms lost` table, not once per chapter. They hold no `deftest`:
  the three `deftest` forms of `auxiliary/ansi-aux.lsp` are inside backquoted macro
  templates, so no prefix file contributes a result line (0 of 21,890, 2026-12-06).
- The reason tables never mix units: `Most frequent failure reasons` is one row per TEST,
  `Top-level forms lost` one row per FORM. A form that cannot be loaded is a count of
  forms, not of the tests behind it.

## What the count is

The denominator counts EXECUTED `deftest` forms -- a macro that generates several tests
(`do-tests`-style, or a `dotimes` around a template) counts each one, not the one static
`deftest` call in the source. That is why a chapter's `tests` column runs well above a
plain `grep -c '(deftest' <chapter>/*.lsp` of its source: at the pinned revision
(`ca06bd919661af162c67407c9d994e881870bdb3`) `structures` holds 147 static `deftest` forms
but executes 1,007, `reader` 167 static / 575 executed, `conditions` 321 static / 673
executed -- a factor of up to seven.

**This figure is not comparable with another implementation's published ANSI number.**
Beyond how much of the standard each implementation actually gets right, the two counts
differ in ways that have nothing to do with conformance:

- a different suite revision -- the suite has no numbered releases, so "the ANSI test
  suite" means whatever commit was checked out; this repo pins one commit and prints it in
  every report;
- a different unit -- the suite's own RT framework keys its test database by name, so a
  redefinition (a duplicate `deftest` name) REPLACES an entry rather than adding one; a
  per-form report like this one counts every execution (deliberately: one duplicate name in
  the whole suite, `reader` 670 executions over 669 names, 2026-12-06);
- macro-generated tests, per the paragraph above -- a chapter that unrolls its `deftest`
  macro more aggressively reports a denominator many times another driver's, independent of
  how much of the chapter passes.

## What the numbers are not

The suite tests full ANSI CL, which rontolisp does not set out to be. A failing test is a
statement about the standard, not automatically a bug worth fixing; the value of the report
is the ranked list of what is missing, and the ability to see it move.
