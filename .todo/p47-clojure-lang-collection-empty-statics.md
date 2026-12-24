# Clojure: `clojure.lang.PersistentHashMap/EMPTY` and the other collections' `EMPTY`

Difficulty: Low

`clojure.lang.PersistentArrayMap/EMPTY` lowers in place (`ClojureLangClasses.staticValue`); the
same field of the other collection classes is refused. Measured 2026-12-24 on the interpreter
(the oracle: `{}`, `[]`, `#{}`, `{:a 1}`):

```clojure
(println clojure.lang.PersistentHashMap/EMPTY)   ; No such class: clojure.lang.PersistentHashMap
(println clojure.lang.PersistentVector/EMPTY)    ; No such class: clojure.lang.PersistentVector
(println clojure.lang.PersistentHashSet/EMPTY)   ; No such class: clojure.lang.PersistentHashSet
(println (persistent! (assoc! (transient clojure.lang.PersistentHashMap/EMPTY) :a 1)))
```

specter 1.1.6 reaches it: `navs.cljc` extends its map transform to
`clojure.lang.PersistentHashMap` with `(transient clojure.lang.PersistentHashMap/EMPTY)`, and a
protocol extended to both map classes dispatches every map there, so
`(sp/transform [sp/MAP-VALS] inc {:x 1 :y 3})` (oracle `{:x 2, :y 4}`) and a `MAP-KEYS`
transform stop at the refusal, while `select` over the same path answers. The "Library probes"
row of specter in `.kb/clojure-frontend.md` says `=`: its probe has no map transform.

1. Lower the field of each core collection class to its empty value, as
   `PersistentArrayMap/EMPTY` is: `PersistentHashMap`, `PersistentVector`, `PersistentHashSet`,
   `PersistentList`, `PersistentTreeMap`, `PersistentTreeSet` (probe the oracle for each, and
   for what `PersistentQueue/EMPTY` already answers).
2. Pin them where the collection statics are pinned
   (`ClojureInteropTest#clojureLangCollectionStaticsLowerPortably`, or a clojure-spec case if
   no host is needed), on four backends.
3. Add the two specter transforms to the library probe and correct the row.

Done when the four lines above print the oracle's on four backends and the specter transforms
answer the oracle's.
