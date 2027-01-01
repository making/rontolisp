# trace

`(trace name...)` / `(trace)`

Wraps each literal function name (`f` or `(setf f)`) so that every call prints a
line `depth: (name args)` to [`*trace-output*`] before the call and
`depth: name returned values` after it, then calls the original function and
returns its values. Both direct calls the compiler resolved and calls through a
function value are wrapped, and recursion prints nested depths. `(trace)` with no
arguments returns the list of currently traced names, oldest first.

```lisp
(defun twice (x) (* x 2))
(trace twice)
(twice 21) ; => 42
(trace) ; => (TWICE)
(untrace) ; => T
```

## Backend support

All four backends. A program that never names `trace` or `untrace` is compiled
unchanged.
