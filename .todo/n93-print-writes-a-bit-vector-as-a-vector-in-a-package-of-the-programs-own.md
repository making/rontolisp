# print writes a bit vector as a vector in a package of the program's own

Difficulty: Low

With `*package*` a package of the program's own, `print` (and so the REPL echo) writes a
bit vector as a general vector, on all four backends; `format ~a` and `cl-user` are right.

```lisp
(defpackage :app (:use :cl))
(in-package :app)
(print #*101)                     ; #(1 0 1)   SBCL: #*101
(print (format nil "~a" #*101))   ; "#*101"
(print (bit-and #*1100 #*1010))   ; #(1 0 0 0) SBCL: #*1000
```

Measured 2026-12-06 (interpreter, JVM, wasm, component agree on the wrong text).

## Plan

- Find where the printer's bit-vector case reads the package (likely a spelling of `bit`
  or `bit-vector` resolved in the current package rather than `cl`'s).
- Pin with a ci-spec case in a package of its own (SBCL agrees on `#*101`).
