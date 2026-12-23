# fdefinition

`(fdefinition function-name)`

The function value of a function name: a symbol, like [`symbol-function`](symbol-function.md), or a `(setf name)` list naming the function `(defun (setf name) ...)` defines. An undefined name signals `undefined-function`, whose `cell-error-name` is the name, list included.

A value that is no function name signals a `type-error` naming the operator (`FDEFINITION: The value 5 is not of type (OR SYMBOL (CONS (EQL SETF) (CONS SYMBOL NULL)))`), as [`fboundp`](fboundp.md) does.

A quoted symbol literal (`(fdefinition 'car)`) resolves at compile time in the compilers; a runtime-computed symbol resolves late through the compiled name registry and answers the same function value -- like [`symbol-function`](symbol-function.md), with no deviations. A quoted `(setf name)` list is `#'(setf name)` on every backend. A list built at run time is taken too; on the compiled backends its function resolves where the program spells its place symbol, as a computed symbol resolves where the program spells it.

```lisp
(funcall (fdefinition 'car) '(1 2 3)) ; => 1
```

```lisp
(defun (setf fd-first) (value list) (setf (car list) value))
(let ((l (list 1 2)))
  (funcall (fdefinition '(setf fd-first)) 9 l)
  l) ; => (9 2)
```

```lisp
(defun (setf fd-second) (value list) (setf (cadr list) value))
(let ((l (list 1 2)))
  (funcall (fdefinition (list 'setf 'fd-second)) 9 l)
  l) ; => (1 9)
```

`fdefinition` is the same `setf` place as [`symbol-function`](symbol-function.md): `(setf (fdefinition 'name) fn)` installs `fn` as the symbol's global function definition, and `(setf (fdefinition '(setf name)) fn)` installs the `(setf name)` function. After a write of a quoted name, every reference to the name sees `fn`, in code compiled before the write too, on every backend. A value that is not a function signals a `type-error` naming the place (`setf FDEFINITION expects a function, got ~S`, as SBCL does) and stores nothing. The name may also be built at run time (`(list 'setf p)`, `(intern s)`): a direct call, a `setf` place, `#'name` and `fboundp` of a name only such a write (or `eval`'s `defun`) binds look it up when they run, on every backend. A name a `defun` also defines, written through a name built at run time, by `eval` or by `load`, answers the new definition for every reference too, until the next `defun` form of the name runs. In a program that evaluates no data the name has to be one a value of the program spells -- a quoted symbol, or beside `intern` a string: a name assembled out of computed strings reaches only a call through a name computed at run time.
