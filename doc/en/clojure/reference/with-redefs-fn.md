# with-redefs-fn

`(with-redefs-fn binding-map func)`

`func` called with each var of the map bound to its value, restored after -- the
validations and notifications of `bindRoot`, like the oracle's. The root replaced is the
var's value cell, so a direct call sees it. A var with no cell to replace is refused
like `alter-var-root`'s, before any var of the map is bound: a `clojure.core` var, a
multimethod, record constructor or test, and in the REPL a `defn` an earlier input
defined without `^:redef`
(`with-redefs-fn of #'clojure.core/first is not supported: ...`, an
`UnsupportedOperationException`); the oracle rebinds it. As a value two arguments.

```clojure
(def doc-eg-r 1)
(println (with-redefs-fn {(var doc-eg-r) 99} (fn [] doc-eg-r))) ; 99
```
