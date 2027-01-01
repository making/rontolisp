# compute-restarts

`(compute-restarts [condition])`

Returns a list of every active restart record, innermost first (clauses of one [`restart-case`](../macros/restart-case.md) in their written order). Each element answers to [`restart-name`](restart-name.md), is of type `restart`, and can be passed to [`invoke-restart`](invoke-restart.md). The list leaves out what [`find-restart`](find-restart.md) does not find for the same `condition`: a restart associated with another condition, and one whose `:test` function returns false.

```lisp
(restart-case
    (restart-case (mapcar (function restart-name) (compute-restarts))
      (aaa () nil)
      (bbb () nil))
  (ccc () nil)) ; => (AAA BBB CCC)
```
