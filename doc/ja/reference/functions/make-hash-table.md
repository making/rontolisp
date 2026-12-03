# make-hash-table

`(make-hash-table &key test size rehash-size rehash-threshold)`

新しい空のハッシュテーブルを作成して返します。既定の `:test 'equal` はキーを構造的に比較するため、リスト・文字列・数値・シンボル・文字のキーが値で一致します。構造体や CLOS インスタンスのキーはそれ自身とだけ一致し、後でスロットが変わっても見つかります。`:test 'equalp` はこれを広げます。テーブルは各キーを配置する前に大文字小文字を区別しない代表値へ畳み込むため、`"CS"` と `"Cs"` は1つのキーになります(何が畳み込まれ何が畳み込まれないかは[データ型](../data-types.md)を参照)。`:test 'eql` は数値を型と値で比較しますが集約(コンス・インスタンス)は同一性で比較し、`:test 'eq` は集約を同一性で比較します。同一性でキー付けされたエントリは、キーの後の変更を生き延びます。テストはシンボルか4つの関数のいずれか(`#'equalp`)で、リテラルでも実行時に計算した値でもかまいません。`:size`、`:rehash-size`、`:rehash-threshold` は受け付けて無視します。それ以外のキーワード (SBCL の `:weakness` や `:synchronized` のような処理系独自のもの) は `program-error` を通知します (`:allow-other-keys` が真の場合を除きます)。エントリは `(setf (gethash key table) value)` で格納し、`gethash` で読み出します。

```lisp
(let ((h (make-hash-table :test 'equalp)))
  (setf (gethash "x" h) 1)
  (gethash "X" h)) ; => 1
```
