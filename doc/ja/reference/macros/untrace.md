# untrace

`(untrace name...)` / `(untrace)`

名指した関数 (シンボルまたは `(setf name)` のリスト) のトレースを解除します。引数なしの
`(untrace)` はトレース中のすべての関数を解除します。`t` を返します。名前の関数は、その
時点の定義のままです。トレース中に定義し直したものも、
[`symbol-function`](../functions/symbol-function.md) への [`setf`](setf.md) で
入れたものも残ります。

トレースしていない名前と関数のない名前には警告を出します。

```lisp
(untrace) ; => T
```
