# invoke-restart-interactively

`(invoke-restart-interactively restart)`

リスタートを起動します。`restart` は [`invoke-restart`](invoke-restart.md) と同じく名前またはオブジェクトで指定し、引数には、そのリスタートの `:interactive` 関数([`restart-case`](../macros/restart-case.md))または `:interactive-function`([`restart-bind`](../macros/restart-bind.md))が返すリスト(典型的には利用者に尋ねた値)を渡します。どちらも持たないリスタートは引数なしで起動します。該当するリスタートがアクティブでない場合は `control-error` を通知します。

```lisp
(restart-case (invoke-restart-interactively 'use-other)
  (use-other (a b)
    :interactive (lambda () (list 1 2))
    (list :used a b))) ; => (:USED 1 2)
```
