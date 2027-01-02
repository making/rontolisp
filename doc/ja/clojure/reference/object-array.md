# object-array

`(object-array size-or-seq)`

オブジェクトの配列を返します。数のときはその個数の `nil`、それ以外のときは seq の要素をそのまま持つ配列です。配列はここではベクターです（`make-array` の作るものと同じ）。[aget](aget.md) で読み、[aset](aset.md) で書き、[alength](alength.md) で測り、[aclone](aclone.md) で複製し、seq 動詞・`count`・`nth`・`get`・`=` はベクターと同じように受けます。`class` は `clojure.lang.PersistentVector` を答え、`str` と `pr` はベクターを印字し、`=` は要素を比べます。オラクルはクラスを答え、`#object` を印字し、同一性で比べます（[相違点](../deviations.md)）。`System/arraycopy` は二つの間でコピーし、`java.util.Arrays` の `copyOf`・`copyOfRange`・`sort`・`fill` も受け取ります。すべてのバックエンドで動きます。値としては 1 引数の関数です。

```clojure
(prn (vec (object-array [1 "a" nil])) (vec (object-array 2))) ; [1 "a" nil] [nil nil]
```
