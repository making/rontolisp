# A setq through a symbol macro of a local traps in compiled code

Difficulty: Medium

```lisp
(defun f () (let ((x 5)) (symbol-macrolet ((y x)) (setq y "s")) (typecase x (string :string) (otherwise :other))))
(print (f))
```

prints `:STRING` on SBCL, on the interpreter and at `--optimize=size`; on wasm the default level ends in `unreachable`
and `off` in a cast failure (2027-01-01, release 20261229 and `a6603b9817` alike; the JVM not tried). `x` is taken for an
integer that nothing assigns: what reads a body for its assignments does not see one a symbol macro spells.

Beside it, `(funcall #'(setf symbol-value) v name)`: the function is undefined on every backend.

## Plan

1. Find who decides the representation of a local and ask it of the expanded body; `setf`, `incf`, `multiple-value-setq`
   and `psetq` through a symbol macro, a nested one, one a macro makes, over an integer, a float and a character local.
   Four backends, every level; every other program the same bytes.
2. `#'(setf symbol-value)` and the other standard `setf` functions a program can name.
