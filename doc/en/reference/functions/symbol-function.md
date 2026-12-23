# symbol-function

`(symbol-function symbol)`

Returns the function value bound to `symbol` in the function namespace -- the same value `#'name` denotes. The result can be passed to `funcall`/`apply` or stored. Because rontolisp is a Lisp-2, this looks only in the function namespace, never at a variable of the same name. A quoted symbol literal (`(symbol-function 'car)`) resolves at compile time in the compilers; a runtime-computed symbol resolves late through the compiled name registry and answers the same function value -- `functionp` is true of it, it prints its registered name, and `(eq (symbol-function s) #'name)` is true on every backend -- and an undefined name (`nil`, `t`, keywords and a name [`fmakunbound`](fmakunbound.md) retired included) signals `undefined-function` at `symbol-function` itself, catchable by that class on every backend. A special operator or a macro (built-in or `defmacro`) answers a function too, one per name, that signals `undefined-function` naming the operator when called, as SBCL's `(:macro or)` does; it is not the expander [`macro-function`](macro-function.md) answers.

A value that is no symbol, a `(setf name)` list included, signals a `type-error` naming the operator (`SYMBOL-FUNCTION: The value 5 is not of type SYMBOL`); [`fdefinition`](fdefinition.md) takes the list. On the wasm-GC backends that needs a program with a catching form; without one the argument is not checked.

```lisp
(funcall (symbol-function 'car) '(1 2 3)) ; => 1
```

```lisp
(let ((fn (symbol-function (car (list 'car)))))
  (funcall fn '(1 2 3))) ; => 1
```

`symbol-function` is also a `setf` place: `(setf (symbol-function 'name) fn)` installs `fn` as the symbol's global function definition -- defining an alias for an existing function, or replacing one. After a write of a quoted name every reference sees `fn`, on every backend ([`fdefinition`](fdefinition.md) has the case of a computed name); a name bound ONLY this way is fully late-bound: before the assignment runs, a call, `#'name`, `symbol-function` and `fdefinition` signal `undefined-function` naming it and `fboundp` answers false, on every backend; afterwards `#'name` is the installed function itself. A value that is not a function signals a `type-error` naming the place (`setf SYMBOL-FUNCTION expects a function, got ~S`, as SBCL does) and stores nothing.

```lisp
(defun double (x) (* x 2))
(setf (symbol-function 'twice) #'double)
(twice 21) ; => 42
```
