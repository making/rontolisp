# ctypecase

`(ctypecase x (integer body...) (string body...))`

The exhaustive variant of `typecase`: it dispatches on the type of `x` over the same set of type specifiers, but has no default clause. `x` is a place. If no type matches the value, `ctypecase` signals a `type-error` (`type-error-datum` is the value, `type-error-expected-type` the `(or ...)` of the clause types) instead of returning nil, inside a `store-value` restart: a [`handler-bind`](handler-bind.md) handler invoking [`store-value`](../functions/store-value.md) with a new value stores it into `x` and retries the dispatch. A program that uses no restart system keeps the lite expansion, where `ctypecase` behaves like `etypecase`; so does a keyform that no `setf` can store, or one that calls a local function.

```lisp
(let ((x 42)) (ctypecase x (integer 'int) (string 'str))) ; => INT
(handler-bind ((type-error (lambda (c) (store-value "s"))))
  (let ((x 42)) (list (ctypecase x (string :str)) x))) ; => (:STR "s")
```
