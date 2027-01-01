# Clojure: a JVM class `eval`ing a `defn` again keeps the old one in a dispatch function

Difficulty: Medium

```clojure
(defn ck [x] (class x))
(defmulti m (fn [x] (ck x)))
(defmethod m String [x] :s)
(defmethod m :new [x] :new)
(println (m "a"))
(eval '(defn ck [x] :new))
(println (m "a"))
```

prints `:s` and `:new` on the oracle and on the interpreter; compiled to a class the second line
is `:s` too (2027-01-02). A call inside a dispatch function of a `defn` whose body reads `class`
is inlined in the dispatch mode. An open program the interpreter runs tests first whether the
var's root is still the recorded definition (`ClojureDispatchLowering.recordClassDispatchFn` /
`recordRoot`, the `%recordedN` cells); a class lowering as it runs
(`ClojureLowering.carriesRuntimes`) does not. A `defn` with no `class` in it (`(fn [x] (d x))`)
follows the redefinition there.

Done when the class answers the oracle's lines (`ClojureClassFilesLoweringTest` or the JVM leg of
clojure-spec `the-interpreter-lowers-at-run-time`) and no other output changes.
