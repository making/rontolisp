# The class tag of a `make-load-form` creation form is read into the current package

Difficulty: Low

A compiled `find-symbol` answers nil for a name a program package lacks only where the compile knows the
package whole (`.kb/packages.md`, "A package known whole"). A creation form a `make-load-form` method of
`cl-user` answers spells its class bare (`BOX`); spliced into a form below an `(in-package :mlf)`, the
compilers' resolver reads it as `MLF::BOX`, a name the macro-time reader never read there. The package is then
not known whole, and a lookup builds the symbol it was asked for.

```lisp
(defclass box () ((v :initarg :v :accessor box-v)))
(defmethod make-load-form ((b box) &optional env)
  (declare (ignore env))
  (list 'make-instance ''box :v (box-v b)))
(defpackage :mlf (:use :cl))
(in-package :mlf)
(defmacro splice () (make-instance 'cl-user::box :v 1))
(defun held () (splice))
(print (cl-user::box-v (held)))
(defun look (name) (multiple-value-list (find-symbol (string-upcase name) :mlf)))
(print (look "absent"))
```

Measured 2026-12-27: the interpreter prints `(NIL NIL)`, as SBCL does; the JVM, Preview 1 (default and
`--optimize=size`) and the component print `(ABSENT :INTERNAL)`. The object itself is right everywhere.

`-Drontolisp.debug.unlisted-reads=true` names the first such read of each package (`MLF BOX` here). Of the 409
ci-spec cases that name a symbol, a package or a read, this is the one shape left that marks a package so:
`make-load-form-literal-object` (`MLF-PKG MLF-BOX`).

## Plan

1. Spell the symbols of a creation form with their package where `LoadFormSubstituter` splices it, as an
   expansion's are: a `cl-user` name is not the current package's.
2. Pin it with a line of `StandardNameLookupFixture` (all four backends). No program without a
   `make-load-form` method changes a byte.
