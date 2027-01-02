# descendants

`(descendants tag)`
`(descendants h tag)`

階層 -- グローバルのもの、2 引数形式では `h` -- における `tag` のすべての子孫を、推移的に含むセットを返します。子孫がなければ nil です。`tag` から派生したクラスはそのクラス値です。クラスの子孫はオラクルと同じく拒否で、`UnsupportedOperationException` を投げます。

```clojure
(derive :c :p)
(derive :d :p)
(println (count (descendants :p))) ; 2
(derive String ::text)
(println (descendants ::text)) ; #{java.lang.String}
```
