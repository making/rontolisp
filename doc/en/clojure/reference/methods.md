# methods

`(methods multifn)`

Answers the multimethod's method table as a map from dispatch value to method lambda. The map is
a copy: a later `defmethod` or `remove-method` does not reach it. A row is keyed by the dispatch
value its `defmethod` took, a class by the class value, and the `nil`, `Object` and default rows are
in it. The argument is the multimethod's name, like `get-method`'s.

```clojure
(defmulti f :t)
(defmethod f :a [x] 1)
(defmethod f :b [x] 2)
(println (sort (keys (methods f)))) ; (:a :b)
(println ((get (methods f) :b) {})) ; 2

(defmulti g class)
(defmethod g String [x] 1)
(println (keys (methods g)) (contains? (methods g) String)) ; (java.lang.String) true
```
