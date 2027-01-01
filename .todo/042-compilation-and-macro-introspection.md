# Introspection: docstrings, and what `trace`, `proclaim`, `apropos-list` and random-states leave

Difficulty: Medium

Passed rows, measured 2027-01-02 (ANSIC `ca06bd9`; in parentheses the checked-in report of 2027-01-01,
before the first round):

| chapter | interpreter | JVM | wasm |
|---|---|---|---|
| `environment` (210) | 200 (157) | 182 (139) | 182 (134) |
| `eval-and-compile` (318) | 307 (298) | 307 (298) | 306 (297) |
| `files` (87) | 87 (63) | 87 (63) | 87 (63) |
| `numbers` (1,444) | 1,351 (1,345) | 1,351 (1,345) | 1,346 (1,340) |

Done: `trace` / `untrace`, `time`, `file-author`, `yes-or-no-p` and `y-or-n-p` on `*query-io*`,
`disassemble`, `room`, `proclaim`'s error rows, a generator in each random-state,
`user-homedir-pathname` without a `HOME` (`.kb/time-environment-builtins.md`, `.kb/random.md`).

The other 18 `environment` rows the compile paths fail are `defgeneric`, `defclass`, `defstruct`,
`deftype` and `define-method-combination` in a computed `eval`, not `documentation`.

## Left: `documentation` answers a definition's docstring

`(defun f (x) "Doc of f." x) (documentation 'f 'function)` is nil on all four backends; SBCL answers the
docstring. Storing it where the interpreter defines, and a compile-time table of the top-level
docstrings read by name, was tried on 2027-01-01 and taken out. Each fault is a test to start from, 1
to 3, 6 and 7 on the compile paths:

1. `(defpackage :lib (:use :cl) (:export #:f)) (defun lib:f (x) "Doc of f." (* x 2)) (print
   (documentation 'lib:f 'function))` did not compile (`No such package: LIB`); cl-csv neither.
2. After `(in-package :lib) (defun f (x) "Doc of f." x)`, `'lib:f` answered nil and cl-user's `'f`
   the docstring.
3. A definition a macro writes, a nested one and one in an `eval` had none; a docstring was there
   before its definition ran.
4. A redefinition without a docstring kept the old one (SBCL: nil), and so did `fmakunbound`.
5. A docstring behind a `declare` was not seen.
6. `#'(setf documentation)` stored nothing.
7. Programs that only store a docstring, or have a variable named `documentation`, grew: btc-ticker
   +19,580 bytes (+15,873 gzip), httpbin-clack in one source +19,687 (+16,085).

Plan: decide after macro expansion, from the READS of `documentation` alone (a call, `#'documentation`,
or the name where `eval` / `funcall` can reach it); a program with none keeps its bytes. With one, each
definition form, nested ones too, is followed by a store of its docstring, or of nil where it has none,
under the name the reader gave it; a consumed `defmacro` leaves such a store in its place. The
interpreter stores at each definition.

## Left: smaller

- `apropos-list.4`-`.7`: the one-argument form must list keywords too; `KEYWORD` has no member table
  (`.kb/packages.md`).
- `proclaim.1`: a computed `(special #:g)` must reach a form evaluated later, on all four backends
  (`(proclaim (list 'special 'x))` too: SBCL binds `x` dynamically in the forms behind it).
- A random-state prints as `#<RANDOM-STATE>`; CLHS 22.1.3.10 wants it readable.
- On the compile paths `(funcall #'random 10 nil)` draws (SBCL and the interpreter: a type-error), and a
  nested `defun` form's value is the function, not the name.
- `(apply #'format *query-io* ...)` on the compile paths writes to standard output where `*query-io*`
  holds `t` and `*terminal-io*` is bound (`.kb/time-environment-builtins.md`).

Out of scope: `inspect`, `dribble`, `ed`, `step`, `break` and `*break-on-signals*` (interactive);
`compile-file` and `compile-file-pathname` (a program is compiled whole).
