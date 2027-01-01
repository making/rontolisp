# alter-var-root

`(alter-var-root v f & args)`

var `v` のルートを `(apply f root args)` に置き換え、新しいルートを返します。
`alter-var-root` が `#'f` で名前を挙げた `defn` は var 経由で呼び出されるので、`with-redefs`
の対象と同じく、すべての呼び出し元が新しいルートを見ます。計算で得た var（ローカル、値としての
`alter-var-root`）を変更するプログラムでは、`#'` で var を取り出したすべての `defn` が var 経由で
呼び出されます。REPL と、実行中に評価を行いうるファイルをインタプリタで実行したとき（[defn](defn.md) 参照）は、
var をどう見つけたかによらず、すべての `defn` がそうです。[`with-local-vars`](with-local-vars.md) のセルは自分のルートを持ち、呼び出しは
範囲が束縛している値の下にあるそのルートを置き換えます。セル（またはセルを返す関数の戻り値）を
変更しても、プログラムのほかの var の扱いは変わりません。

`clojure.core` の var、マルチメソッド、レコードのコンストラクタ、テストは置き換えるルートを
持たないので、名前を挙げて拒否します。JVM のクラスが実行中に評価するフォームでは、それより前に
定義したプロトコルメソッドと `^:redef` なしの `defn` も拒否します。var でない値は
`ClassCastException`、`nil` は `NullPointerException` です。

仕様との差異: `^:dynamic` な var の `binding` の内側では、その var の `alter-var-root` は
ルートではなく束縛を変更します。

```clojure
(def counter 1)
(println (alter-var-root #'counter + 10) counter) ; 11 11
(defn greet [] "hello")
(defn welcome [] (greet))
(alter-var-root #'greet (fn [old] (fn [] (str (old) "!"))))
(println (welcome)) ; hello!
```
