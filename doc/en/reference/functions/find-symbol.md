# find-symbol

`(find-symbol string [package])`

Like [`intern`](intern.md) but never creates: returns the symbol `package` -- the current package by default -- makes **accessible** under the name, nil otherwise. Accessible means a symbol **present** in the package (what [`intern`](intern.md), [`export`](export.md), [`import`](import.md), [`shadowing-import`](shadowing-import.md) and [`shadow`](shadow.md) recorded in its member table, or a definition made under it -- a `defun` is an interning), a symbol **inherited** from a package it uses (that package's exports), a standard name reached through `cl`, or a keyword. Reading a symbol interns it, as in Common Lisp: a name the source read under the package -- a parameter, a quoted datum, a `pkg::name` written elsewhere -- is present from the form that read it on (`:internal` unless exported), which is what a macro dispatching on `(find-symbol (string (car form)) pkg)` relies on. A name [`unintern`](unintern.md) took out is no longer the package's own. A designator that names no package (`nil` included) signals a `package-error` whose [`package-error-package`](package-error-package.md) is the designator, as in Common Lisp — a probe for an optional system guards on [`find-package`](find-package.md) first.

A value that is no string signals a `type-error` naming the operator (`FIND-SYMBOL: The value 5 is not of type STRING`). On the wasm-GC backends that needs a program with a catching form; without one the argument is not checked.

Deviations from Common Lisp: on the compiled backends (JVM/WASM) a package the program defines -- with a `defpackage` of its own or of a system it loads -- answers as on the interpreter, whatever spells the name and the package: the symbol for a name it has, and `nil` with a `nil` status for one it does not. It has what its source read under it (a parameter, a quoted datum, a `pkg::name` written elsewhere), what a definition derives without reading it (the constructor, copier, predicate and accessors of a `defstruct`), what it imports or inherits (a standard name through `cl` included: a program with such a lookup carries a table of the standard names), and what an [`intern`](intern.md) made while the program ran. The table a compiled program carries is the whole program's from the start, so a name a later form reads is found before that form runs. Elsewhere a name nothing answers is still **built** into a symbol. In `cl-user` a computed name always yields a symbol (`:internal`; so does one looked up in `cl` itself, `:external`, which is not checked against the standard's list), and a literal one is folded as the program compiles, against the `cl` symbols, what the program read and its own `defun`s -- a variable or a macro defined as the program runs is not seen there (the interpreter checks the live image). In a pre-seeded package (`uiop`, `bordeaux-threads`, `closer-common-lisp`) a computed name builds `PKG:NAME` (`:external`), or answers the internal symbol of that name the program holds, as [`intern`](intern.md) does. A package of the program's own is built into as well (`PKG::NAME`, `:internal`) where the compiler does not know everything it holds: in a JVM program whose classes are linked as it runs (a Clojure program that evaluates forms), and in a package that source of the implementation's own reads into. The one-argument form's status for a computed standard name stays `:internal` unless a multiple-value form reads it in place or the program carries the table of the standard names anyway. A package the program creates with [`make-package`](make-package.md) keeps its member table on every backend. A lookup in a macro body runs as the program compiles and sees what the interpreter sees. The function object `#'find-symbol` answers the same two values; on the compiled backends its arguments are computed ones.

With `common-lisp` (or `cl`) as the package, the answer is the **standard's** name list: CLHS 11.1.2.1 makes the package export all 978 standard names, so a name is found whether or not rontolisp implements an operator behind one. Being exported is not being defined — `fboundp`, `macro-function` and `special-operator-p` still answer `nil` for such a name, calling it still signals `undefined-function`, and a program may still `defun` it. A package that uses `cl` inherits those names the same way (`:inherited`), and `t` and `nil` come back as themselves.

A second value reports the ANSI accessibility status of the name in that package — `:external`, `:inherited`, `:internal`, or `nil` when the package does not provide it, so the two values are `nil` together:

```lisp
(multiple-value-list (find-symbol "CAR" 'common-lisp)) ; => (CAR :EXTERNAL)
```

```lisp
(multiple-value-list (find-symbol "CAR")) ; => (CAR :INHERITED)
```

```lisp
(find-symbol "car") ; => NIL
```

```lisp
(find-symbol "cond") ; => NIL
```

```lisp
(find-symbol "no-such-name") ; => NIL
```

```lisp
(defun greet (n) n)
(find-symbol "greet") ; => NIL
```

```lisp
(and (find-package :simple-date) (find-symbol "TIMESTAMP" :simple-date)) ; => NIL
```

```lisp
(handler-case (find-symbol "X" "NO-SUCH-PKG")
  (package-error (e) (package-error-package e))) ; => "NO-SUCH-PKG"
```

```lisp
(multiple-value-list (find-symbol "FUNCTION-KEYWORDS" 'common-lisp)) ; => (FUNCTION-KEYWORDS :EXTERNAL)
```

```lisp
(fboundp 'function-keywords) ; => NIL
```

```lisp
(defpackage :fs-demo (:use :cl))
(multiple-value-list (find-symbol "CAR" :fs-demo)) ; => (CAR :INHERITED)
(find-symbol "NEVER-INTERNED" :fs-demo) ; => NIL
(eq (find-symbol "T" :fs-demo) t) ; => T
```

```lisp
(defpackage :fs-read (:use :cl))
(in-package :fs-read)
(defun op-kind (form) (case (car form) (add :sum) (t :other)))
(in-package :cl-user)
(multiple-value-list (find-symbol "ADD" :fs-read)) ; => (FS-READ::ADD :INTERNAL)
```

```lisp
(defpackage :fs-own (:use :cl))
(in-package :fs-own)
(defstruct pt x)
(in-package :cl-user)
(defun fs-find (a b) (multiple-value-list (find-symbol (concatenate 'string a b) :fs-own)))
(fs-find "MAKE-" "PT") ; => (FS-OWN::MAKE-PT :INTERNAL)
(fs-find "MAKE-" "LINE") ; => (NIL NIL)
(multiple-value-list (intern "LINE" :fs-own)) ; => (FS-OWN::LINE NIL)
(fs-find "LI" "NE") ; => (FS-OWN::LINE :INTERNAL)
```

```lisp
(defpackage :fs-std (:use :cl))
(multiple-value-list (find-symbol (string-upcase "car") :fs-std)) ; => (CAR :INHERITED)
```

```lisp
(defpackage :fs-lib (:use) (:export #:helper))
(defpackage :fs-app (:use :cl :fs-lib))
(multiple-value-list (find-symbol "HELPER" :fs-app)) ; => (FS-LIB:HELPER :INHERITED)
(eq (intern (string-upcase "helper") :fs-app) 'fs-lib:helper) ; => T
```
