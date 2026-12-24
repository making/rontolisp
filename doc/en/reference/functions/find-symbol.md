# find-symbol

`(find-symbol string [package])`

Like [`intern`](intern.md) but never creates: returns the symbol `package` -- the current package by default -- makes **accessible** under the name, nil otherwise. Accessible means a symbol **present** in the package (what [`intern`](intern.md), [`export`](export.md), [`import`](import.md), [`shadowing-import`](shadowing-import.md) and [`shadow`](shadow.md) recorded in its member table, or a definition made under it -- a `defun` is an interning), a symbol **inherited** from a package it uses (that package's exports), a standard name reached through `cl`, or a keyword. Reading a symbol interns it, as in Common Lisp: a name the source read under the package -- a parameter, a quoted datum, a `pkg::name` written elsewhere -- is present from the form that read it on (`:internal` unless exported), which is what a macro dispatching on `(find-symbol (string (car form)) pkg)` relies on. A name [`unintern`](unintern.md) took out is no longer the package's own. A designator that names no package (`nil` included) signals a `package-error` whose [`package-error-package`](package-error-package.md) is the designator, as in Common Lisp — a probe for an optional system guards on [`find-package`](find-package.md) first.

A value that is no string signals a `type-error` naming the operator (`FIND-SYMBOL: The value 5 is not of type STRING`). On the wasm-GC backends that needs a program with a catching form; without one the argument is not checked.

Deviations from Common Lisp: on the compiled backends (JVM/WASM) only a **literal** string can answer `nil` for a read/compile-time package — the check is folded at compile time against the compile-time view (cl symbols plus the program's own `defun`s), so runtime-defined variables and macros are not visible there (the interpreter checks the live image, including global variables and `defmacro` macros). A computed name is interned instead, so it always yields a symbol, and its status is read off the spelling that lowering builds rather than from the image: in a `defpackage` of the program a name it does not export is built `PKG::NAME` (`:internal`, `eq` to its double-colon literal) and an exported one answers `PKG:NAME` (`:external`); a bare one is `:internal`. What the package itself records or reaches from another package answers as on the interpreter, literal or computed: a symbol it imports (`:import-from`, a re-export), a symbol it inherits through `:use` (the used package's symbol, `:inherited`), and a member its `defpackage` records (`:shadow`, `:intern`). So does a standard name a package reaches through `cl` -- the `cl` symbol, `:inherited` -- under a computed name or package as under a literal one: a program with such a lookup carries a table of the standard names. Two corners keep the built answer: a computed designator naming a pre-seeded shim package (`uiop`, `bordeaux-threads`, `closer-common-lisp`) builds `PKG:NAME` (or answers the internal symbol of that name the program holds, as [`intern`](intern.md) does), and the one-argument form's status for a computed standard name stays `:internal` unless a multiple-value form reads it in place or the program carries the table anyway. A package the program creates with [`make-package`](make-package.md) is the exception: its member table is consulted on every backend, so `nil` before an intern and the symbol after hold there whatever the arguments. A name the program only read is not in the tables a compiled program carries: a lookup of it at run time answers the built spelling like any other name, while one in a macro body runs as the program compiles and sees it as the interpreter does. The function object `#'find-symbol` answers the same two values; on the compiled backends its arguments are computed ones.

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
(defpackage :fs-std (:use :cl))
(multiple-value-list (find-symbol (string-upcase "car") :fs-std)) ; => (CAR :INHERITED)
```

```lisp
(defpackage :fs-lib (:use) (:export #:helper))
(defpackage :fs-app (:use :cl :fs-lib))
(multiple-value-list (find-symbol "HELPER" :fs-app)) ; => (FS-LIB:HELPER :INHERITED)
(eq (intern (string-upcase "helper") :fs-app) 'fs-lib:helper) ; => T
```
