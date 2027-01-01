# make-sequence

`(make-sequence result-type size &key initial-element)`

指定した型とサイズのシーケンスを作成します。文字列型 (`string`、`simple-string`、`base-string`、`simple-base-string`) は [`make-string`](make-string.md) と同様に文字列を、`list` は [`make-list`](make-list.md) と同様にリストを (`cons` と `null` も同様で、`cons` はサイズ 0、`null` は 0 以外のサイズで `type-error` を通知します)、ベクタ型は [`make-array`](make-array.md) と同様に配列を作成します。`vector` と `simple-vector` は一般のベクタ、`bit-vector` はビットベクタ、`(vector (unsigned-byte 8))` のように要素型を指定した型はその要素型のベクタです。`:initial-element` を省略すると、要素は下位のコンストラクタの既定値 (`nil`、ゼロ、空白) になります。[`deftype`](../macros/deftype.md) の名前と、引数を取る `deftype` の `(name args...)` は、要素型に書いた場合も含めて、その展開先と同じ意味です。`(find-class 'vector)` のようなクラスオブジェクトは、その名前と同じ意味です。実行時に計算された `result-type` は、呼び出しでも `#'make-sequence` 経由でも、同じ型をリテラルで書いた場合と同じ意味です。シーケンスの型でなければ、呼び出しの実行時に `type-error` を通知します。`(string 3)` のように長さを書いた型では、`size` がその長さと異なると `type-error` を通知します。

```lisp
(length (make-sequence 'simple-string 5)) ; => 5
```

```lisp
(make-sequence 'list 3) ; => (NIL NIL NIL)
(make-sequence '(vector (unsigned-byte 8)) 3 :initial-element 1) ; => #(1 1 1)
(handler-case (make-sequence '(string 2) 3) (type-error (e) (type-error-datum e))) ; => 3
```
