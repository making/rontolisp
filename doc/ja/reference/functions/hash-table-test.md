# hash-table-test

`(hash-table-test hash-table)`

そのテーブルの検索が実際に行っているテストを返します。`:test` なし、または `:test 'eql` で作ったテーブルでは `eql`、`:test 'eq` で作ったテーブルでは `eq` です(どちらも集約を同一性で比較します)。`:test 'equal` で作ったテーブルでは `equal`、`:test 'equalp` で作ったテーブル -- キーは大文字小文字と浮動小数点の違いを吸収した代表値に畳み込んでから配置されます -- では `equalp` です。

```lisp
(list (hash-table-test (make-hash-table))
      (hash-table-test (make-hash-table :test 'equalp))) ; => (EQL EQUALP)
```
