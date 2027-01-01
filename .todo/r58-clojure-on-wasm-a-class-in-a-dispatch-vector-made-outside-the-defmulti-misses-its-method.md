# Clojure: on wasm a class in a dispatch vector made outside the `defmulti` misses its method

Difficulty: Medium

```clojure
(def cy (let [n 3] (fn [x] [(class x) n])))
(defmulti m cy)
(defmethod m [String 3] [x] :s3)
(defmethod m :default [x] :d)
(println (m "a") (m 1))
```

prints `:s3 :d` on the oracle, the interpreter and the JVM, `:d :d` on wasm P1 and the component
(2027-01-02, the same before that day's dispatch changes). The function of a plain `(class x)`
(`(fn [x] (class x))`) in the same place dispatches right on all four, and so does the vector
when the `fn` stands in the `defmulti` itself, where `class` lowers in the dispatch mode.

Find what `(class x)` answers there and what the method's key `[String 3]` was stored as; the key
kinds are `.kb/clojure-frontend.md`, "Dispatch" and "Class chains" (`C%KEYWORD` of a class name
against a kind's class value).

Done when the program answers the oracle's line on all four backends, pinned in
`clojure-spec.yaml`, with no wasm output of the corpus larger.
