# find-restart

`(find-restart identifier [condition])`

Returns the innermost active restart named `identifier` (symbol or keyword) as a first-class restart object, or `nil` when none is active; a restart object is found while it is active. The object can be passed to [`invoke-restart`](invoke-restart.md) and read with [`restart-name`](restart-name.md). With a `condition`, a restart associated with another condition ([`with-condition-restarts`](../macros/with-condition-restarts.md)) is not found; one associated with none is. Neither is a restart whose `:test` function returns false for `condition` (`nil` without one).

```lisp
(restart-case
    (let ((r (find-restart 'retry)))
      (list (null r) (restart-name r)))
  (retry () nil)) ; => (NIL RETRY)
```
