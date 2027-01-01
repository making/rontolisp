# untrace

`(untrace name...)` / `(untrace)`

名指したトレース中の関数 (シンボルまたは `(setf name)` のリスト) を、`trace` が
包む前の定義に戻します。引数なしの `(untrace)` はすべてのトレース中の関数を戻します。
`t` を返します。

```lisp
(untrace) ; => T
```
