# ccase

`(ccase key (k1 body...) ...)`

Like `ecase`, `ccase` dispatches on `key` with `eql`, and `key` is a place. When no clause matches, it signals a `type-error` (`type-error-datum` is the value, `type-error-expected-type` the `(member ...)` of the clause keys) inside a `store-value` restart: a [`handler-bind`](handler-bind.md) handler (or other code at the signal point) invoking [`store-value`](../functions/store-value.md) with a new value stores it into `key` and retries the dispatch. A program that uses no restart system keeps the lite expansion, where `ccase` behaves like `ecase`; so does a keyform that no `setf` can store, or one that calls a local function.

```lisp
(let ((x 1)) (ccase x (1 'one) (2 'two))) ; => ONE
(handler-bind ((error (lambda (c) (store-value 7))))
  (let ((x "x")) (list (ccase x (7 :seven)) x))) ; => (:SEVEN 7)
```
