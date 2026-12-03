# gethash

`(gethash key table &optional default)`

`table` から `key` を検索し、対応する値を返します。キーがない場合は `default` (省略時は nil) を返します。キーはテーブルのテスト([`make-hash-table`](make-hash-table.md))で比較されます。別のテストを指定していなければ `eql` なので、実行時に作ったリストや文字列が内容の等しいキーと一致するのは `equal` か `equalp` のテーブルだけです。値を格納するには `gethash` を `setf` の場所として使います: `(setf (gethash key table) value)`。これは `incf`/`decf`/`push` とも連携します。place の `key`、`table`、`default` は左から右に評価され、値はその後に評価されます。書き込みの `default` は評価されますが格納されません。[`multiple-value-bind`](../macros/multiple-value-bind.md)（および他の多値コンシューマ）の下では、`gethash` 呼び出しは 2 番目の present-p 値も供給し、格納された nil とキーの不在を区別できます。関数オブジェクト `#'gethash` も同じ省略可能な default を受け取り、同じ 2 つの値を返します。`table` がハッシュテーブルでなければ、期待型を `hash-table` とする `type-error` を通知します: `GETHASH: The value 5 is not of type HASH-TABLE`。

```lisp
(let ((h (make-hash-table)))
  (setf (gethash 'a h) 1)
  (gethash 'a h)) ; => 1
```

```lisp
(let ((h (make-hash-table)))
  (setf (gethash 'a h) nil)
  (multiple-value-bind (v present-p) (gethash 'a h)
    (list v present-p))) ; => (NIL T)
```
