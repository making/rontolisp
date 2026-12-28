# The argument check of an evaluated form brings the run-time packages into programs that spell no `defpackage`

Difficulty: Low

`%eval-counted` (`src/main/resources/am/ik/rontolisp/macro/eval-macros.lisp`) asks `(eql (car form) 'defpackage)`
since b62b986fac. A quoted symbol in a selected definition brings that operator's row (`EvalMacroRows.walk`), so
every program that judges argument counts (`EvalMacroRows.Needs.malformed`: its data holds a miscounted form, or it
evaluates forms it reads) carries `%eval-row-defpackage`, hence `%defpackage-run`, `make-package` and the run-time
package table, and `PackageResolver.runtimePackagesMutable` is true. `.kb/eval-runtime.md`, "Package directives",
says the opposite: a row only for a program whose data spells it, never for a form read at run time.

With the comparison made of the name as a string (`(equal (symbol-name (car form)) "DEFPACKAGE")`), 2026-12-28,
Preview 1, raw / `gzip -9`:

| program | now | without the row |
|---|---|---|
| ci-spec `eval-defun-then-call` | 316,697 / 115,192 | 180,811 / 58,921 |
| ci-spec `eval-reports-a-wrong-argument-count-as-the-interpreter-does` | 365,872 / 134,770 | 312,646 / 105,913 |
| `(print (eval (read)))` | 687,703 / 237,421 | 669,658 / 231,473 |

hello-clack and hello-ningle carry no such row (the same bytes).

To settle: `(print (eval (read)))` given `(defpackage :zz (:use :cl))` prints `:ZZ` now, as the interpreter does, and
`NIL` without the row, as before that commit.

## Plan

1. A failing assertion first, in an existing test of `EvalReferencesTest`: a program that judges argument counts and
   spells no `defpackage` carries no `%DEFPACKAGE-RUN`.
2. Leave the row out for the data the program holds, where no form can be a `defpackage`. For forms read at run time
   either leave it out too, or keep it on purpose, with its price written into `.kb/eval-runtime.md`.
3. The ci-spec case `a-package-directive-below-the-top-level-or-handed-to-eval` stays on the four backends. Look for
   other names of rows the helpers of `eval-macros.lisp` quote only to compare with.
