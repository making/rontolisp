# make-hash-table

`(make-hash-table &key test size rehash-size rehash-threshold)`

新しい空のハッシュテーブルを作成して返します。既定のテストは ANSI Common Lisp と同じ `eql` です。数値と文字は型と値で一致し、シンボルはそれ自身と一致します。集約(コンス・文字列・ベクタ・インスタンス)は同じオブジェクトとだけ一致するため、格納後にキーの中身を書き換えてもエントリは見つかります。`:test 'eq` も集約を同一性で比較します。`:test 'equal` はキーを構造的に比較するため、リストや文字列のキーが値で一致します。構造体や CLOS インスタンスのキーはそれ自身とだけ一致し、後でスロットが変わっても見つかります。`:test 'equalp` はこれを広げます。テーブルは各キーを配置する前に大文字小文字を区別しない代表値へ畳み込むため、`"CS"` と `"Cs"` は1つのキーになります(何が畳み込まれ何が畳み込まれないかは[データ型](../data-types.md)を参照)。テストはシンボルか4つの関数のいずれか(`#'equalp`)で、リテラルでも実行時に計算した値でもかまいません。`:size`、`:rehash-size`、`:rehash-threshold` は受け付けて無視します。それ以外のキーワード (SBCL の `:weakness` や `:synchronized` のような処理系独自のもの) は `program-error` を通知します (`:allow-other-keys` が真の場合を除きます)。エントリは `(setf (gethash key table) value)` で格納し、`gethash` で読み出します。

実行時に作ったキー(リストや、入力から読んだ文字列)で、同じ内容の別のオブジェクトをキーにして格納したエントリを引けるのは、`equal` か `equalp` のテーブルだけです。(プログラムに書いた同じ内容の文字列リテラルは1つのオブジェクトなので([`eq`](eq.md) を参照)、リテラルのキーはどのテストでもリテラルで引けます。)

```lisp
(let ((by-identity (make-hash-table))
      (by-contents (make-hash-table :test 'equal)))
  (setf (gethash (list 1 2) by-identity) 'a)
  (setf (gethash (list 1 2) by-contents) 'a)
  (list (gethash (list 1 2) by-identity)
        (gethash (list 1 2) by-contents))) ; => (NIL A)
```

```lisp
(let ((h (make-hash-table :test 'equalp)))
  (setf (gethash "x" h) 1)
  (gethash "X" h)) ; => 1
```
