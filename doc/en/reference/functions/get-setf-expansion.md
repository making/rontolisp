# get-setf-expansion

`(get-setf-expansion place &optional environment)`

Returns the five setf-expansion values for `place`: a list of temporary variables, the list of value forms they bind, the list of store variables, the writer form, and the reader form. A variable place expands to a `setq` writer with no temporaries; an accessor form `(f args...)` binds one temporary per argument and writes through `setf`. A place [`defsetf`](../macros/defsetf.md) or [`define-setf-expander`](../macros/define-setf-expander.md) defines, a symbol macro of `environment` that stands for one, and a `getf`, `the`, `ldb`, `mask-field` or `values` place have the expansion `setf` stores through. Lite: a compiled program knows those while macros expand and for a quoted `place`; a call that computes `place` at run time treats it as an accessor form, unless the program evaluates forms that can store in a place of its `setf` expanders. Consume the values with `multiple-value-bind`, as in the portable `incf`-style macro idiom.

```lisp
(multiple-value-bind (vars vals stores writer reader)
    (get-setf-expansion 'x)
  (list vars vals (length stores) reader)) ; => (NIL NIL 1 X)
```
