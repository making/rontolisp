# proclaim

`(proclaim declaration)`

A no-op like `declaim`, except that the argument is evaluated, `proclaim` being a function in Common Lisp: the form evaluates to nil. Only a quoted declaration, as below, proclaims its variables `special`; a computed one, or one passed to `#'proclaim`, proclaims nothing. A declaration that is not a proper list (a dotted one such as `(optimize . foo)`) signals an error when it runs.

```lisp
(proclaim '(special *state*)) ; => NIL
```
