# `slot-definition-type` answers a `cl-user` symbol, or `t` for a compound type

Difficulty: Medium

```lisp
(asdf:load-system "closer-mop")
(defpackage :lib (:use :cl) (:intern #:t1))
(defpackage :app (:use :cl) (:import-from :lib #:t1))
(in-package :app)
(deftype t1 () 'integer)
(deftype t2 () 'integer)
(defclass c1 () ((s1 :type t1) (s2 :type t2) (s3 :type (or t2 null)) (s4 :type integer)))
(dolist (slot (closer-mop:class-direct-slots (find-class 'c1)))
  (let ((type (closer-mop:slot-definition-type slot)))
    (print (list type (eq type 't1) (eq type 't2) (if (symbolp type) (symbol-package type))))))
```

2026-12-28, printed symbol / its package:

| slot | SBCL 2.2.9 (`sb-mop`) | the interpreter | JVM, P1, component |
|---|---|---|---|
| `s1` | `T1`, `LIB`, `eq` to `'t1` | `COMMON-LISP-USER::T1`, `CL-USER`, not `eq` | `T1`, `CL-USER`, not `eq` |
| `s2` | `T2`, `APP`, `eq` to `'t2` | `COMMON-LISP-USER::T2`, `CL-USER`, not `eq` | `T2`, `CL-USER`, not `eq` |
| `s3` | `(OR T2 NULL)` | `T` | `T` |
| `s4` | `INTEGER` | `INTEGER` | `INTEGER` |

`ClosRegistry.SlotSpec.type` is a string, the option's name without its package (`"t"` if it is no name). clsql and
jzon (`src/test/resources`) read the type of a slot for what to convert to.

## Plan

1. Extend `closerMopShimAnswersOverClassMetaobjects` (interpreter, JVM, wasm) with the table above, SBCL's column.
2. Keep the type specifier as it is read in `SlotSpec`, quoted where the metaobject is made.
3. A program with no slot metaobject stays byte-identical; measure one that has them (clsql's, jzon's).
