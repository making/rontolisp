# fboundp

`(fboundp function-name)`

Returns `t` when `function-name` names something callable or expandable: a function (built-in or `defun`), a macro (built-in or `defmacro`), a special form, or a `car`/`cdr` composition like `cadr`. This matches Common Lisp, where `fboundp` is true of macros and special operators too. A `(setf name)` list is a function name too, quoted or built at run time: `t` when a `(setf name)` function is defined, by the program or for a [standard accessor](../macros/setf.md).

A value that is no function name signals a `type-error` naming the operator (`FBOUNDP: The value 5 is not of type (OR SYMBOL (CONS (EQL SETF) (CONS SYMBOL NULL)))`), its expected type that list. On the wasm-GC backends that needs a program with a catching form; without one the argument is not checked.

On the compiled backends a **literal** quoted argument is decided at compile time, but for a name only the running program defines; a computed argument is checked when it runs, against the functions, then [`special-operator-p`](special-operator-p.md) and [`macro-function`](macro-function.md), so `(fboundp (intern "COND"))` is `t` on every backend, for the program's own `defmacro` too.

Every standard function rontolisp implements answers `t` before its first call, including those defined in Lisp and loaded on first use (`alphanumericp`, `equalp`, `string<`, the `uiop` functions); a standard name with no implementation behind it (`invalid-method-error`) answers `nil`. On the compiled backends a computed argument answers `t` only for a function the program carries. A program carries a built-in it names in quoted data (`'((aref x) (cadr x))`) whenever it can call a computed designator, so `aref`, `typep` and the `car`/`cdr` compositions held as data answer `t` and `funcall` reaches them; a name only built at run time reaches such a built-in where the program also names it as `#'aref`, in data, or in a string literal -- spelled as `intern` takes it (`(intern "AREF")`), or in the text a literal `read-from-string` reads (`(read-from-string "aref")`). A name assembled from computed pieces does not.

As a function value (`#'fboundp`, as in `(mapcar #'fboundp names)`) it is a computed probe on every backend, with the run-time answers above; the eval runtime is pulled in only for a program that names `#'fboundp`.

`t`, `nil` and keywords are symbols that name no function, so the answer is `nil` for them on every backend.

A name retired by [`fmakunbound`](fmakunbound.md) answers `nil` again, at a literal call site too.

A function a [`defun`](../special-forms/defun.md#below-the-top-level) below the top level defines is bound once that definition has run: a literal or computed argument answers `nil` before and `t` after on every backend.

```lisp
(fboundp 'car) ; => T
```

```lisp
(fboundp 'cond) ; => T
```

```lisp
(defun greet (n) n)
(fboundp 'greet) ; => T
```

```lisp
(fboundp 'no-such-fn) ; => NIL
```

```lisp
(defun (setf fb-first) (value list) (setf (car list) value))
(list (fboundp '(setf fb-first)) (fboundp '(setf fb-none))) ; => (T NIL)
```
