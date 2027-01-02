# macroexpand-1

`(macroexpand-1 form)`

Expands `form` once when its operator is a user macro (defined with [`defmacro`](../special-forms/defmacro.md)) or a built-in macro, and returns the form unchanged otherwise. Only the top-level operator is expanded; subforms are left alone. It expands exactly the operators [`macro-function`](macro-function.md) answers non-nil for: `(return 1)` expands to `(RETURN-FROM NIL 1)`, while `(typep x 'integer)` -- a function call -- comes back unchanged. `handler-case`, `handler-bind`, `restart-case`, `restart-bind`, `check-type`, `assert`, `ccase`, `ctypecase` and the definers rontolisp runs as special forms expand to internal forms that run as the original wherever a code walker emits them: `(handler-case f (error (c) c))` is `(%HANDLER-CASE F 'ERROR #'(LAMBDA (C) C))`, `(handler-bind ((error h)) f)` is `(%HANDLER-BIND 'ERROR H F)`, `(ccase p ((1 2) a))` is `(%CCASE P '(1 2) #'(LAMBDA NIL A))`, `(check-type p string)` is `(%CHECK-TYPE P 'STRING "The value of P")`, `(defun f (x) x)` is `(%DEFUN 'F #'(LAMBDA (X) (BLOCK F X)))`, and `defmacro`, `defvar`, `defparameter`, `defconstant`, `defclass`, `defgeneric`, `defmethod`, `defstruct`, `defsetf`, `deftype`, `defpackage`, `define-condition`, `define-symbol-macro`, `define-setf-expander`, `define-compiler-macro` and `in-package` are `(%DEFINITION 'form)`. `(multiple-value-list f)` is `(MULTIPLE-VALUE-CALL #'LIST F)`, `(nth-value n f)` is `(NTH N (MULTIPLE-VALUE-LIST F))`, and `multiple-value-bind` is the `multiple-value-call` of a `lambda` whose `&optional` parameters are its variables. `typecase` and `etypecase` test a type the program can define, or define a subtype of, with `typep`, so an `error` or `standard-object` clause a walker emits takes the program's conditions or classes; so is a type no standard predicate tests, such as `vector` or `pathname`. A `setf` of several places expands to one `setf` a place, and one no standard operators store in -- a slot, a property, a hash table, an element of an array -- to an internal form too: `(setf (slot-value o 'n) v)` is `(%SETF 'SLOT-VALUE O 'N V)`.

The second value is Common Lisp's `expanded-p` flag: `(multiple-value-list (macroexpand-1 '(unless c x)))` is `((IF C NIL X) T)`. A symbol naming a symbol macro expands to its expansion, the very object the binding holds, so a macro may write into it for a later macro to read. The environment argument is nil or what a macro's `&environment` parameter holds: the latter sees the [`symbol-macrolet`](../macros/symbol-macrolet.md) names in scope at that macro's call, the former only [`define-symbol-macro`](../special-forms/define-symbol-macro.md) names. A `macrolet` macro is found through either.

On the compilation path only a LITERAL quoted argument is folded to its expansion at compile time. A computed argument reaches a compiled program, which expands from the row table it carries: the macros defined while it runs (a [`(setf macro-function)`](macro-function.md), an evaluated `defmacro`), the built-in macros of `eval`'s table including `when`, `unless`, `cond`, `and`, `or`, `lambda` and `setf`, and a spliced library's macros a live library function evaluates or compiles quoted data spelling, or its quoted data spells when the program calls `macroexpand` or `macroexpand-1` at run time. Any other form comes back unchanged with `expanded-p` nil, and a call of any macro the table does not answer signals `macroexpand-1: a compiled program cannot expand a macro at run time`. That is the same answer [`macro-function`](macro-function.md)'s stub gives there, and it is what makes the usual "expand until it stops expanding" loop terminate on every backend.

What a built-in iteration macro expands to is standard operators a code walker reads: `dolist`, `dotimes`, `do`, `do*`, `loop` and `prog` answer `block` and `tagbody`. `*macroexpand-hook*` calls the expander it is given, for an expander that calls through it; the expansions here do not consult it.

```lisp
(macroexpand-1 '(unless c x)) ; => (IF C NIL X)
```

```lisp
(defmacro my-when (test &body body)
  `(if ,test (progn ,@body) nil))
(macroexpand-1 '(my-when (> 2 1) 'a 'b)) ; => (IF (> 2 1) (PROGN 'A 'B) NIL)
```

A non-macro form is returned as-is:

```lisp
(macroexpand-1 '(+ 1 2)) ; => (+ 1 2)
```
