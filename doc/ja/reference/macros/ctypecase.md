# ctypecase

`(ctypecase x (integer body...) (string body...))`

`typecase` の網羅的な変種です。同じ型指定子の集合に対して `x` の型でディスパッチしますが、デフォルト節を持ちません。`x` は place です。値にどの型もマッチしない場合、`ctypecase` は nil を返す代わりに `type-error`(`type-error-datum` は値、`type-error-expected-type` は節の型の `(or ...)`)を `store-value` リスタートの内側でシグナルします。[`handler-bind`](handler-bind.md) ハンドラが新しい値を渡して [`store-value`](../functions/store-value.md) を起動すると、その値は `x` に格納され、ディスパッチがやり直されます。リスタートシステムを使わないプログラムではライト展開のままとなり、`ctypecase` は `etypecase` と同じように動作します。`setf` で格納できない keyform や、局所関数を呼び出す keyform も同様です。

```lisp
(let ((x 42)) (ctypecase x (integer 'int) (string 'str))) ; => INT
(handler-bind ((type-error (lambda (c) (store-value "s"))))
  (let ((x 42)) (list (ctypecase x (string :str)) x))) ; => (:STR "s")
```
