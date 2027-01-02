# extenders

`(extenders protocol)`

プロトコルが拡張されたクラスの seq。oracle と同じく、それぞれを 1 度ずつ、名前が値の位置で読まれるクラス値で、拡張した順に並べる（oracle は 8 個を超えるとハッシュマップの順になる）。`nil` への拡張は `nil` になる。本体でプロトコルを実装するレコードや deftype は含まない。プロトコルでない値には `nil` を返す。

```clojure
(defprotocol Sip (sip [x]))
(defrecord Mug [size])
(extend-protocol Sip Mug (sip [x] :drunk) String (sip [x] :read))
(println (extenders Sip)) ; (user.Mug java.lang.String)
(println (contains? (set (extenders Sip)) String)) ; true
```
