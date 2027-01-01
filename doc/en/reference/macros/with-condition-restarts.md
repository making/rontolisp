# with-condition-restarts

`(with-condition-restarts condition restarts body...)`

Evaluates `body...` with each restart of the list `restarts` associated with `condition`, and returns its values. While a restart is associated with a condition, [`find-restart`](../functions/find-restart.md), [`compute-restarts`](../functions/compute-restarts.md) and the functions named after a restart ([`continue`](../functions/continue.md), [`store-value`](../functions/store-value.md), ...) do not find it for another condition; without a condition argument they find it as before. [`restart-case`](restart-case.md) over a call of `error`, `cerror`, `signal` or `warn` does this by itself for the condition that call signals. Supported on every backend except `--no-gc`.

```lisp
(let ((mine (make-condition 'error)) (other (make-condition 'error)))
  (restart-case
      (with-condition-restarts mine (list (find-restart 'retry))
        (mapcar (lambda (c) (if (find-restart 'retry c) :found :none))
                (list mine other nil)))
    (retry () nil))) ; => (:FOUND :NONE :FOUND)
```
