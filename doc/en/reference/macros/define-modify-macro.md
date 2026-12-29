# define-modify-macro

`(define-modify-macro name (parameter...) function [documentation])`

Defines a macro `name` so that `(name place argument...)` stores `(function place argument...)` in `place` -- a read-modify-write of `place` through `function`. The subforms of `place` are evaluated once, then the arguments, and `place` is read behind them. A trailing `&rest` parameter is spliced into the call. The optional documentation string is ignored. A definition below the top level, or one a compiled program evaluates, works as the [`defmacro`](../special-forms/defmacro.md) it expands to does.

```lisp
(define-modify-macro maxf (lo) max) ; => MAXF
```
