# assert

`(assert test-form [(place...) [datum args...]])`

Evaluates `test-form` and signals an error when it is false; returns nil when it is true. The optional datum and arguments work like `error`'s, a control string and its arguments or a condition type and its initargs, and replace the default "The assertion ... failed." message, which shows `test-form` as it is written, with no macro call in it expanded. In a program that uses the restart system, the failure is signalled inside two restarts: a [`handler-bind`](handler-bind.md) handler invoking [`continue`](../functions/continue.md) re-evaluates `test-form`, and one invoking [`store-value`](../functions/store-value.md) with a new value first stores it into every place of the optional places list. `continue` prompts for no new values, and a call with no places has no `store-value` restart. A program that uses no restart system keeps the lite expansion, where the places list is accepted but ignored.

```lisp
(let ((x 1)) (assert (> x 0)) x) ; => 1
(let ((x 0))
  (handler-bind ((error (lambda (c) (setq x 5) (continue c))))
    (assert (> x 0))
    x)) ; => 5
```

A failing assertion aborts execution, so it is shown statically:

```console
(let ((x 0)) (assert (> x 0) (x) "x must be positive, got ~a" x))
; error: x must be positive, got 0
```
