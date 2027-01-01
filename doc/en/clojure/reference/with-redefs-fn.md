# with-redefs-fn

`(with-redefs-fn binding-map func)`

`func` called with each var of the map bound to its value, restored after -- the
validations and notifications of `bindRoot`, like the oracle's. Every caller sees the root
it replaces, as for [alter-var-root](alter-var-root.md). A var with no root to replace is
refused like `alter-var-root`'s, before any var of the map is bound: a `clojure.core` var,
a multimethod, record constructor or test, and in a form a JVM class evaluates as it runs
a protocol method or a `defn` without `^:redef` defined before that form
(`with-redefs-fn of #'clojure.core/first is not supported: ...`, an
`UnsupportedOperationException`); the oracle rebinds it. As a value two arguments.

```clojure
(def doc-eg-r 1)
(println (with-redefs-fn {(var doc-eg-r) 99} (fn [] doc-eg-r))) ; 99
```
