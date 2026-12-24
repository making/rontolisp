# use-package

`(use-package packages &optional package)`

Adds `packages` (a package designator or a list of them) to the use list of `package` (the current package by default), so the **external** symbols of the used packages are visible unqualified afterwards. Returns `t`. Using a package twice, or in itself, changes nothing. A package that does not exist signals a catchable `package-error`, and nothing is added then; in a literal top-level call it stops the compile (`No such package: NOSUCH`), unless the program makes packages at run time. `KEYWORD` cannot use a package: that is a `package-error` too. It is the runtime form of the [`defpackage`](../special-forms/defpackage.md) `:use` clause.

Packages are resolved at read/compile time here (see [Packages](../packages.md)), so a literal top-level call is consumed at compile time like `in-package` and takes effect for the forms that follow it — which is what makes it work on every backend. A runtime-computed call (a designator built at run time, or the name of a package the program makes as it runs) takes effect on the interpreter, and on every backend for a `package` the program created with [`make-package`](make-package.md); for any other `package` the compiled backends check that the packages exist and answer `t`. Internal symbols are never inherited: only what the used package `:export`s becomes visible.

```lisp
(defpackage #:greeter (:use #:cl) (:export #:hello))
(in-package #:greeter)
(defun hello () "hi")
(in-package #:cl-user)
(use-package '#:greeter)
(hello) ; => "hi"
```
