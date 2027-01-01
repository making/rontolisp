# untrace

`(untrace name...)` / `(untrace)`

Restores each named traced function (a symbol or a `(setf name)` list) to the
definition it had before `trace` wrapped it; `(untrace)` with no arguments
restores every traced function. Returns `t`.

```lisp
(untrace) ; => T
```
