# with-redefs-fn

`(with-redefs-fn binding-map func)`

マップの各 var を値に結び直して `func` を呼ぶ。終われば戻す。`bindRoot` の検査と通知つき。oracle と同じ。置き換えたルートは [alter-var-root](alter-var-root.md) と同じくすべての呼び出し元に見える。置き換えるルートのない var は `alter-var-root` と同じく拒否する。対象は `clojure.core` の var、マルチメソッド、レコードのコンストラクタ、テスト、JVM のクラスが実行中に評価するフォームではそれより前に定義したプロトコルメソッドと `^:redef` なしの `defn`。拒否はマップのどの var も結び直す前に起き、`with-redefs-fn of #'clojure.core/first is not supported: ...` の `UnsupportedOperationException` を投げる（oracle は結び直す）。値としては 2 引数を取る。

```clojure
(def doc-eg-r 1)
(println (with-redefs-fn {(var doc-eg-r) 99} (fn [] doc-eg-r))) ; 99
```
