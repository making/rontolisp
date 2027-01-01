# with-condition-restarts

`(with-condition-restarts condition restarts body...)`

リスト `restarts` の各リスタートを `condition` と関連付けた状態で `body...` を評価し、その値を返します。リスタートがあるコンディションと関連付けられている間、[`find-restart`](../functions/find-restart.md)、[`compute-restarts`](../functions/compute-restarts.md)、およびリスタートと同名の関数([`continue`](../functions/continue.md)、[`store-value`](../functions/store-value.md) など)は、別のコンディションを渡されてもそれを見つけません。コンディション引数がなければこれまでどおり見つけます。`error`、`cerror`、`signal`、`warn` の呼び出しを包む [`restart-case`](restart-case.md) は、その呼び出しがシグナルするコンディションについてこれを自動で行います。`--no-gc` を除くすべてのバックエンドでサポートされます。

```lisp
(let ((mine (make-condition 'error)) (other (make-condition 'error)))
  (restart-case
      (with-condition-restarts mine (list (find-restart 'retry))
        (mapcar (lambda (c) (if (find-restart 'retry c) :found :none))
                (list mine other nil)))
    (retry () nil))) ; => (:FOUND :NONE :FOUND)
```
