# room

`(room &optional x)`

`*standard-output*` にメモリ情報の 1 行を出力して `nil` を返します。`x` は任意の値を
受け取って無視します (CLHS はその意味を実装定義にしています)。

```lisp
(room) ; => NIL
```
