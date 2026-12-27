# assert

`(assert test-form [(place...) [datum args...]])`

Evaluates `test-form` and signals an error when it is false; returns nil when it is true. The optional datum and arguments work like `error`'s control string and arguments and replace the default "The assertion ... failed." message, which shows `test-form` as it is written, with no macro call in it expanded. In a program that uses the restart system, the failure is signalled inside a `store-value` restart: a [`handler-bind`](handler-bind.md) handler invoking [`store-value`](../functions/store-value.md) with a new value stores it into every place of the optional places list and re-evaluates `test-form`. No `continue` restart is established. A program that uses no restart system (or a call with no places) keeps the lite expansion, where the places list is accepted but ignored.

```lisp
(let ((x 1)) (assert (> x 0)) x) ; => 1
```

A failing assertion aborts execution, so it is shown statically:

```console
(let ((x 0)) (assert (> x 0) (x) "x must be positive, got ~a" x))
; error: x must be positive, got 0
```
