# ccase

`(ccase key (k1 body...) ...)`

`ecase` と同様に、`ccase` は `eql` を使って `key` でディスパッチし、`key` は place です。どの節にも一致しない場合、`type-error`(`type-error-datum` は値、`type-error-expected-type` は節のキーの `(member ...)`)を `store-value` リスタートの内側でシグナルします。[`handler-bind`](handler-bind.md) ハンドラ(またはシグナル点で動く他のコード)が新しい値を渡して [`store-value`](../functions/store-value.md) を起動すると、その値は `key` に格納され、ディスパッチがやり直されます。リスタートシステムを使わないプログラムではライト展開のままとなり、`ccase` は `ecase` と同じように動作します。`setf` で格納できない keyform や、局所関数を呼び出す keyform も同様です。

```lisp
(let ((x 1)) (ccase x (1 'one) (2 'two))) ; => ONE
(handler-bind ((error (lambda (c) (store-value 7))))
  (let ((x "x")) (list (ccase x (7 :seven)) x))) ; => (:SEVEN 7)
```
