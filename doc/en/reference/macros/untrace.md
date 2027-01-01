# untrace

`(untrace name...)` / `(untrace)`

Ends the trace of each function named (a symbol or a `(setf name)` list), or with no
arguments of every traced one, and returns `t`. The name keeps the function it has by
then: a definition made while it was traced, and one stored over the trace by
[`setf`](setf.md) of [`symbol-function`](../functions/symbol-function.md).

A name that is not traced or has no function gets a warning.

```lisp
(untrace) ; => T
```
