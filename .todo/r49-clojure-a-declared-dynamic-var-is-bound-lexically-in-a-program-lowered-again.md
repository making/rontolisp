# Clojure: a `declare`d dynamic var is bound lexically in a program lowered again

Difficulty: Low

```clojure
(declare ^:dynamic *d*)
(defn rd [] *d*)
(binding [*d* 2] (prn *d* (rd)))
(def ^:dynamic *x* 1)
(binding [*x* 2] (println ((bound-fn [] *x*))))
(def ^:dynamic *y* 1)
```

prints `2 #<Unbound: #'user/*d*>` first on the interpreter, the JVM and wasm, the oracle `2 2`
(2027-01-01). A `bound-fn` with a dynamic `def` below it lowers the program again, seeded with the
dynamic vars of the pass before; `ClojureVarLowering.declareForm` takes the seed for an earlier
`declare` and leaves the `special` proclamation out, so the `binding` is lexical. An open program
the interpreter runs and a session proclaim it (`ClojureLowering.seededDynamicVars`).

The fix is to drop the `repointsRoots()` condition there. It adds a proclamation and a counter to
compiled programs of this shape, so their bytes change: measure the ones of the corpus.

Done when the program answers the oracle's line on all four backends, pinned in `clojure-spec.yaml`.
