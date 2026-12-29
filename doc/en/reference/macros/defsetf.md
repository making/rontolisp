# defsetf

`(defsetf access-fn update-fn)`

Registers a `setf` expansion for `access-fn`. The **short form** above makes `(setf (access-fn args...) value)` expand to `(update-fn args... value)`. The **long form** `(defsetf access-fn (lambda-list) (store-var...) body...)` evaluates its body at expansion time -- the lambda list, which may have `&optional`, `&rest` and `&key` parameters, bound to temporaries for the argument forms (a keyword argument stands for itself) and the store variables bound to the new-value temporaries -- and must return the store form; the body is inside a block named `access-fn` and in the lexical environment the `defsetf` appears in, so it sees the local functions, the local macros, the symbol macros and the `let` bindings around the definition (on the compiled backends, which run it at compile time, only the bindings whose value is a constant the program never assigns). For the full five-value protocol use [`define-setf-expander`](define-setf-expander.md), whose page lists where such a place can stand. Works on every backend.

```lisp
(defun ref-value (box) (car box))
(defsetf ref-value rplaca)
(let ((box (list 1)))
  (setf (ref-value box) 42)
  box) ; => (42)
```
