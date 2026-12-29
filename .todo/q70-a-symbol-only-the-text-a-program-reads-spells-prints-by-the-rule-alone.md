# A symbol only the text a compiled program reads spells prints by the structural rule alone

Difficulty: Medium

```lisp
(defpackage :ev-lib (:use :cl) (:export #:out))
(defpackage :ev-app (:use :cl) (:import-from :ev-lib #:out))
(defun run () (eval (read-from-string "(print '(own out car cl-user::mine))")))
(run)
(eval '(in-package :ev-app))
(cl-user::run)
```

The second line, 2026-12-29: the interpreter and SBCL 2.2.9 print `(OWN OUT CAR COMMON-LISP-USER::MINE)`, the JVM and
both WASM outputs `(OWN EV-LIB:OUT CAR MINE)`. The same under a `*package*` the text or the program binds or sets.

The printer's table (`PackageResolver.symbolPrintTable`) takes its corrections and its `cl-user` symbols from what the
resolved program quotes. Of text the program holds, `EvalReferences` quotes at the head the names a gate must see and
the `in-package` forms, not the symbols of its data.

## Plan

1. Extend the ci-spec case `eval-names-what-the-text-the-program-holds-spells` with the program above.
2. Quote the symbols the forms of such a text quote, those whose spelling the table can have wrong: a qualified one and
   one that is not `cl`'s. The runtime reader resolves an unqualified name in the package that is current, so the name
   as read in `cl-user` alone does not name an imported one spelled without its qualifier.
3. The quote is seen by every gate that asks what the program spells (the baked symbol tables of `do-symbols` and
   `find-symbol`, the pruner). A program that holds text and prints in `cl-user` alone keeps its bytes.
