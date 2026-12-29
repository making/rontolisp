# Condition system: what is left

Difficulty: Medium

Handlers, restarts, the `store-value` restarts of `check-type`/`assert`/`ccase`/`ctypecase`, reports and
the class hierarchy are there on every backend but `--no-gc` (`.kb/error-handling.md`). What is left,
from the ANSI `conditions` chapter of 2026-12-25 (suite `ca06bd9`; 614 / 673 on the interpreter, 615
on wasm) and probes against SBCL 2.2.9. In the order of what a program meets:

- **`ecase` and `etypecase` signal a `simple-error`** where CL (and SBCL's `case-failure`) has a
  `type-error`, so `(handler-case (ecase x ...) (type-error () ...))` does not see it (`ecase.2`-`.5`/`.9`/
  `.12`/`.15`-`.19`, `etypecase.2`/`.15`: 13 rows of `data-and-control-flow`). The error is a call at every
  site of every program, so the class comes from one shared function or not at all; that function may
  well make the sites smaller. Measure the Workers' raw size first.
- **`assert` without places offers no `continue` restart**, and none reads its `:datum` argument as a
  condition type (`(assert x () 'type-error)` signals a `simple-error`): `assert.3`/`.3a`/`.7`-`.9`.
- **What a code walker makes of `check-type`, `assert`, `ccase` and `ctypecase` has no `store-value` restart**
  (2026-12-30, on every backend): `macroexpand-1` answers the expansion outside restart mode
  (`LispMacroExpander.expandForWalker`), so inside iterate's `iter` the handler finds no restart. A form
  `foldNativeExpansion` turns back, with the place as code, would keep it as `%handler-bind` keeps a handler.
- **A restart is not associated with a condition**: `with-condition-restarts` does not exist (21 rows,
  most of them the second argument of `abort`, `continue`, `muffle-warning`, `store-value`,
  `use-value`), `restart-case` around a call of `error`, `signal`, `warn` or `cerror` associates nothing
  (`restart-case.25`-`.31`), and `find-restart`, `compute-restarts` take the condition and drop it. A
  `:test` function is not asked (`restart-case.19`, `restart-bind.21`/`.22`).
- **`invoke-restart-interactively`** does not exist (`:interactive` is stored): 5 rows.
- **A restart prints as its structure**, `(%RESTART FOO #<lambda> ...)`: SBCL's `~A` writes the report, `~S`
  an unreadable object (`restart-case.20`/`.22`, `restart-bind.16`, `compute-restarts.9`).
- **`print-object` of a condition with `*print-escape*` nil writes the instance**, where `princ` writes the
  report: `condition-16`- to `condition-18-report.1`.
- `make-condition` takes a name only, no class and no `(or ...)` (`make-condition.2`-`.4`); `(handler-case
  form (:no-error (x) ...))` does not check the count of values (`handler-case.23`/`.24`); `warn` of a
  condition object takes further arguments silently (`warn.14`).
- `break`, `*break-on-signals*` and what reads `*debugger-hook*` need an interactive debugger.
