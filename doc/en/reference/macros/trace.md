# trace

`(trace name...)` / `(trace)`

Traces each function named -- a symbol or a `(setf name)` list, not evaluated: a call
prints a line with the name and the arguments to `*trace-output*`, and one with the
values it returned, or `exited non-locally`. Each line starts with the depth of the
call among the traced ones and is indented by it. Every call is traced: a direct one,
one through a function value, and the function's own.

Returns the list of the names it traced; `(trace)` the list of every name traced,
oldest first. A name traced again is untraced first, with a warning. A name without a
function, a macro, a special operator and what is no name get a warning and no trace.

```lisp
(defun twice (x) (* x 2))
(trace twice) ; => (TWICE)
(twice 21) ; => 42
(trace) ; => (TWICE)
(untrace) ; => T
```

`(twice 21)` prints

```console
  0: (TWICE 21)
  0: TWICE returned 42
```

A definition of a traced name -- `defun`, `defmethod` -- is traced as the one before it
was. A function stored under the name, by [`setf`](setf.md) of
[`symbol-function`](../functions/symbol-function.md) or
[`fdefinition`](../functions/fdefinition.md), is not.

SBCL's options (`:report`, `:break`, ...) are not supported, and a macro's expansions
are not traced.

## Backend support

All four backends. Code a compiled program hands to [`eval`](../functions/eval.md)
cannot call `trace`. A program that does not call it is compiled unchanged.
