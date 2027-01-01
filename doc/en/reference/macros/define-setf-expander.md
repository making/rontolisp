# define-setf-expander

`(define-setf-expander name lambda-list body...)`

Defines how `(setf (name args...) value)` expands. The body (a macro-style form builder, usually with backquote) is run at expansion time with the lambda list bound to the place's argument forms, and must return the five setf-expansion values with [`values`](../functions/values.md): the temporary variables, their value forms, the store variables, the store form, and the access form; the body is inside a block named `name` and in the lexical environment the definition appears in, so it sees the local functions, the local macros, the symbol macros and the `let` bindings around it (on the compiled backends, only the bindings whose value is a constant the program never assigns). The lambda list is a macro's: `&whole` is the whole place, and a parameter may be a pattern. An `&environment` parameter holds the symbol macros in scope at the place, for [`get-setf-expansion`](../functions/get-setf-expansion.md) to expand a sub-place in. Works on every backend (the compilers run the expander at compile time). `setf` template symbols resolve in the defining package, like a [`defmacro`](../special-forms/defmacro.md). When `name` is also a macro, `setf` takes the expander, not the macro's expansion, and so does a `setf` of a [`symbol-macrolet`](symbol-macrolet.md) name whose expansion is such a call. A local function or macro of that name comes before the expander.

Every standard operator that stores into a place takes one `name` makes: [`setf`](setf.md), [`psetf`](psetf.md), [`shiftf`](shiftf.md), [`rotatef`](rotatef.md), [`incf`](incf.md), [`decf`](decf.md), [`push`](push.md), [`pushnew`](pushnew.md), [`pop`](pop.md), [`remf`](remf.md) and a [`define-modify-macro`](define-modify-macro.md), also where it stands inside a `getf`, `the`, `ldb`, `mask-field` or `values` place. So do `uiop:appendf` and `uiop:latest-timestamp-f`, and the `store-value` restart of [`ccase`](ccase.md), [`ctypecase`](ctypecase.md), [`check-type`](check-type.md) and [`assert`](assert.md). They read it through the access form, so the place needs no function of the same name; only `check-type` calls one, since it evaluates the place as a form.

```lisp
(defun my-first (x) (first x))
(define-setf-expander my-first (place)
  (let ((store (gensym)))
    (values '() '() (list store)
            `(progn (rplaca ,place ,store) ,store)
            `(my-first ,place))))
(let ((lst (list 1 2 3)))
  (setf (my-first lst) 99)
  lst) ; => (99 2 3)
```
