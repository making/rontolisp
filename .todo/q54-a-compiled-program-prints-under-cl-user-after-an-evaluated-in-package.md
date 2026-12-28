# A compiled program prints under `cl-user` after an evaluated `in-package`

Difficulty: Medium

```lisp
(defpackage :ev-lib (:use :cl) (:export #:out))
(defpackage :ev-app (:use :cl) (:import-from :ev-lib #:out))
(defun show () (print '(ev-app::own ev-lib:out car mine)))
(eval '(in-package :ev-app))
(cl-user::show)
```

The interpreter prints `(OWN OUT CAR COMMON-LISP-USER::MINE)`, the JVM and both WASM outputs
`(EV-APP::OWN EV-LIB:OUT CAR MINE)`. The same of the form in text the program holds
(`(eval (read-from-string "(in-package :ev-app)"))`). With `*package*` spelled anywhere else in the program they agree.

`LispMacroExpander.printsUnderAPackage` is asked before the prelude's `%in-package-run`, which sets `*package*`, is
spliced: the only mention of the variable then is the quoted name `%in-package-run` in the row
`%eval-row-in-package` (`src/main/resources/am/ik/rontolisp/macro/eval-macros.lisp`). Counting that name in the gate
is the candidate. Such a program then carries the printer's table, so it grows.

## Plan

1. Extend the ci-spec case `a-package-directive-below-the-top-level-or-handed-to-eval`, or the standalone one that
   evaluates forms of the program's data, with the program above.
2. Count the row in the gate; the sizes of programs whose data spells `in-package`, before and after.
