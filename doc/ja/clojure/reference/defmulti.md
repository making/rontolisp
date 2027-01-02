# defmulti

`(defmulti name docstring? dispatch-fn :default default?)`

multimethod を定義します。ディスパッチ値をキーとするメソッド表と、ディスパッチャの組です。`dispatch-fn` は `defmulti` が走るときに1度だけ評価され、得られた関数が呼び出しごとに走り、その結果がメソッドを選びます。省略可能な `:default` はフォールバックのディスパッチ値の名前です（オプションがなければ `:default` 自身）。`:hierarchy` はディスパッチ検索がグローバルの代わりに歩く階層値を取ります。呼び出しのたびに評価されます。名前は、各呼び出しのディスパッチ値を表へ適用する rest 引数の関数へ低レベル化されます。ディスパッチャはディスパッチ関数をすべての呼び出し引数に適用するので、キーワードディスパッチは2番目の呼び出し引数をデフォルトとして読みます（`(:k m dflt)` と同じ）——キーワードディスパッチの multimethod は複数の引数を取れます。集合とベクタのディスパッチ値も同じように余分な引数を取りますが、`class` は単一引数のままです。

デフォルトメソッドなしのミスは `No method in multimethod '<name>' for dispatch value: <value>` をシグナルします（nil のディスパッチ値は `null`）。ディスパッチ検索は完全一致の先を階層を通って広げます（`defmethod` を見てください）。

すでに multimethod を保持する名前への `defmulti` は、オラクルと同じく何も変えません。メソッド・ディスパッチ関数・デフォルトはそのまま残ります。その間に同じ名前の別の定義（`defn`・`def` 等）があれば、次の `defmulti` は再び定義します。

`class` ディスパッチはタグ（`:string`、`:map`、`:java.lang.Long`、…。メソッドが見つからないときのメッセージに現れます）
の上で走り、メソッドに書いたクラス名はそのタグとして格納されます。`String`、`Long`、`Double`、`Number`
（`Long` や `Double` は階層検索でここへ届きます）、`java.util.Map`
のようなドット名、`clojure.lang.IPersistentVector`、`nil` です。ディスパッチ関数がクラスそのものを
読む位置（条件、マップの要素、`str`）では、`class` はクラス値を答えます。`Object` メソッドは階層
検索を逃したものを、デフォルトの先に捕まえます。

```clojure
(defmulti area :shape)
(defmethod area :default [m] 0)
(println (area {:shape :x})) ; 0

(defmulti what "tags" (fn [x] (:t x)) :default :other)
(defmethod what :other [x] 99)
(println (what {:t :zzz})) ; 99

(defmulti w :shape)
(defmethod w :go [m & r] m)
(println (w {:shape :go} [1])) ; {:shape :go}

(defmulti printable class)
(defmethod printable String [s] (str "str:" s))
(defmethod printable nil [_] "was-nil")
(defmethod printable :default [x] "dflt")
(println (printable "a")) ; str:a
(println (printable nil)) ; was-nil
(println (printable :k)) ; dflt

(defmulti shape (fn [x] (if (= String (class x)) :text {:of (class x)})))
(defmethod shape :text [x] :text)
(defmethod shape {:of Long} [x] :number)
(println (shape "a") (shape 1)) ; :text :number
```
