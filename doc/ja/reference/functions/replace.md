# replace

`(replace sequence-1 sequence-2 &key start1 end1 start2 end2)`

`sequence-2`（`:start2`/`:end2` で範囲指定）の要素を `sequence-1`（`:start1`/`:end1` で範囲指定）にコピーし、その結果を返します。コピーされる要素数は 2 つの範囲長のうち小さい方です。nil の `:end1`/`:end2` は長さを意味します。それぞれのシーケンスの範囲外の境界 (負の数、整数でない値、長さを超える値、終端より後ろの開始位置) は、何もコピーする前に `type-error` を通知します。文字でない要素を文字列へ格納しようとした時点でも `type-error` を通知し、それより前の要素はコピーされたまま残ります。`sequence-1` がベクタの場合 — [`make-string`](make-string.md) や [`make-array`](make-array.md) の `:element-type 'character` で確保した文字列を含む — CL と同様にその場で書き換えられ、そのまま返されます。そのため「バッファを確保し、書き込み、返す」というイディオムはすべてのバックエンドで動作します。`sequence-1` がリストの場合も同様に、コンスセルを通じてその場で書き換えられます。文字列リテラルも `sequence-1` として使えます（cl-who が必要とするケース）が、リテラルが指すソース定数はどのバックエンドでも書き換えられません: コピーは新しい文字列に対して行われ、それが戻り値として返り、`sequence-1` 自身は元の内容のままです。`sequence-1` と `sequence-2` が同一オブジェクトで範囲が重なる場合、結果はコピー元の範囲をいったん一時領域へ写してからコピーしたのと同じになります。`--no-gc` を除くすべてのバックエンドで利用できます。

```lisp
(replace (make-string 5 :initial-element #\a) "XY" :start1 1) ; => "aXYaa"
(let ((v (vector 1 2 3 4 5))) (replace v v :start1 1 :end2 3)) ; => #(1 1 2 3 5)
```
