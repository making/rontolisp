# Condition system: what is left

Difficulty: Medium

Handlers, restarts and the conditions they belong to, the restarts of `check-type`/`assert`/`ccase`/`ctypecase`,
reports and the class hierarchy are there on every backend but `--no-gc` (`.kb/error-handling.md`). What is left,
from the ANSI `conditions` chapter of 2027-01-01 (suite `ca06bd9`; 657 / 673 on the interpreter, the JVM and wasm)
and probes against SBCL 2.2.9. In the order of what a program meets:

- **What a code walker makes of `check-type`, `assert`, `ccase` and `ctypecase` has no restart**
  (2026-12-30, on every backend): `macroexpand-1` answers the expansion outside restart mode
  (`LispMacroExpander.expandForWalker`), so inside iterate's `iter` the handler finds no restart. A form
  `foldNativeExpansion` turns back, with the place as code, would keep it as `%handler-bind` keeps a handler.
- **A compiled `eval` drops what `store-value` stores in a place that is no variable, and signals for ever** (JVM
  and wasm; not the interpreter): `(eval '(check-type (car x) string))` and `ctypecase` under a handler that calls
  `store-value`, in a program whose data spells no `(setf (car ...) ...)`. With one it works, and so does an evaluated
  `(incf (car x))` without: the `setf` a `%eval-correctable-NAME` row builds is probably not among the stores
  `EvalReferences` counts (not traced). ci-spec `eval-establishes-restarts`, compiled alone, hangs on it; in the
  corpus another case spells the `setf`.
- **`print-object` of a condition with `*print-escape*` nil writes the instance**, where `princ` writes the
  report: `condition-16`- to `condition-18-report.1`. The system method (`%pos-default`, or
  `LispMacroExpander.expandPrintObjectDefault` where there is no walk) has to ask `%condition-report-str` first.
  Every program with a `print-object` method carries it: only one that calls `print-object`, or
  `call-next-method` in a method of it, should pay.
- **A condition object with further arguments is signalled without a word** by `error`, `signal`, `warn` and
  `cerror` (`(warn c :x 1)`; `warn.14`): SBCL signals a `simple-type-error` whose datum is the arguments.
- **`invoke-restart`, `abort` and `muffle-warning` of no active restart signal a `simple-error`**, SBCL a
  `control-error` (`abort.5`, `muffle-warning.5`). `invoke-restart` is in every program with restarts: measure the
  Workers first.
- **A restart prints as its structure**, `(%RESTART FOO #<lambda> ...)`: SBCL's `~A` writes the report, or the name
  where there is none, `~S` `#<RESTART FOO {...}>`, and its `type-of` is `restart` (`restart-case.20`-`.22`,
  `restart-bind.16`). An instance with a `print-object` method would answer all of it, and would bring the
  printer's route into every program with restarts: measure hello-clack and hello-ningle first.
- `make-condition` takes a name only, no class and no `(or ...)` or `(and ...)` (`make-condition.2`-`.4`).
- `(handler-case form (:no-error (x) ...))` does not check the count of values (`handler-case.23`/`.24`);
  a `multiple-value-call` of the lambda does, with a `program-error`.
- The reader of a `define-condition` slot is no generic function (`condition-27-reader-is-generic`).
- `break`, `*break-on-signals*` and what reads `*debugger-hook*` need an interactive debugger.
