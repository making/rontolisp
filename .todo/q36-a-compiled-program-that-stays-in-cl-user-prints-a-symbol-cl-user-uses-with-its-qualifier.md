# A compiled program that stays in `cl-user` prints a symbol `cl-user` uses with its qualifier

Difficulty: Medium

Probed 2026-12-27; the interpreter prints `FOO` (as SBCL does), the JVM, Preview 1 and the component
`LIB:FOO`:

```lisp
(defpackage :lib (:use :cl) (:export #:foo))
(use-package :lib)
(print 'foo)
```

Right already, on all four: the same with `(import 'lib:foo)` in the place of the `use-package`, with
`*package*` read anywhere in the program, and in a package the program enters (`(in-package :p)`).
Built-in packages are the same: `(use-package :uiop) (print 'getenv)` prints `UIOP/OS:GETENV`.

## Where

`LispMacroExpander.printsUnderAPackage`: only a program that enters another package or reads `*package*`
carries the package half of the printer, since one that never leaves `cl-user` "can never print a
qualified symbol bare". It can once `cl-user` uses a package (`.kb/pretty-printer.md` has the tables).

## Plan

1. Where the packages of `cl-user`'s use list are literal, the answer for a quoted symbol is known at
   compile time: prefer a spelling baked there over linking the printer's package half into a program that
   only calls `use-package`.
2. Extend a ci-spec case that stands alone (the corpus enters other packages) or the standalone cases of
   `CiSpecE2eTest`; hello-clack and hello-ningle raw and gzip -9 must not grow.
