# Clojure: `with-redefs` of a qualified name under a local of that name stores into the local

Difficulty: Low

```clojure
(defn f [x] [:f x])
(defn g [x] [:g (f x)])
(println (let [f 5] (with-redefs [user/f (fn [x] [:shadow x f])] (g 1))) (g 1))
```

prints `[:g [:f 1]] [:g [:f 1]]` on the interpreter, the JVM and wasm, the oracle
`[:g [:shadow 1 5]] [:g [:f 1]]` (2027-01-01): a `user` var's cell has the local's symbol, so the
store and the saved root are the local's (`ClojureVarLowering.withRedefsOf`). The read already goes
through a function outside the scope (`rootOfKey`); the store needs one too. An open program the
interpreter runs and a session answer the oracle's line, their stores naming a quoted cell.

Done when the program answers it on all four backends, pinned in `clojure-spec.yaml`.
