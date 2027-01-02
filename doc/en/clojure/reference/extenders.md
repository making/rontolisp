# extenders

`(extenders protocol)`

The classes the protocol was extended to, as a seq, like the oracle's: each once, as
the class value its name reads as, `nil` for an extension to `nil`, in the order they
were extended (the oracle's order is its hash map's past eight). A record or deftype
whose body implements the protocol is not among them. A value that is no protocol extends
to nothing (`nil`).

```clojure
(defprotocol Sip (sip [x]))
(defrecord Mug [size])
(extend-protocol Sip Mug (sip [x] :drunk) String (sip [x] :read))
(println (extenders Sip)) ; (user.Mug java.lang.String)
(println (contains? (set (extenders Sip)) String)) ; true
```
