# defmulti

`(defmulti name docstring? dispatch-fn :default default?)`

Defines a multimethod: a method table keyed by dispatch value plus a dispatcher. `dispatch-fn`
is evaluated once, where the `defmulti` runs; the function it answers runs on every call and its
answer picks the method. The optional `:default` names the fallback
dispatch value (`:default` itself without the option). `:hierarchy` takes a hierarchy value the
dispatch search walks instead of the global one, evaluated on every dispatch. The name lowers to
a rest-args function applying each call's dispatch value to the table. The dispatcher applies
the dispatch function to every call argument, so a keyword dispatch reads with the second call
argument as its default, like `(:k m dflt)` -- a keyword-dispatched multimethod takes several
call arguments; set and vector dispatch values take extra arguments the same way, while `class`
stays single-argument.

A miss with no default method signals `No method in multimethod '<name>' for dispatch value: <value>` (`null` for a nil dispatch value). The
dispatch search widens past exact hits through the hierarchy (see `defmethod`).

A `defmulti` of a name that already holds a multimethod changes nothing, like the oracle's: the
methods, the dispatch function and the default stay. Another definition of the name in between
(`defn`, `def`, ...) lets the next `defmulti` define again.

A `class` dispatch runs over tags (`:string`, `:map`, `:java.lang.Long`, ...; a miss names one),
which the class spellings of its methods are stored as: `String`, `Long`, `Double`,
`Number` (which a `Long` or a `Double` reaches through the hierarchy search), dotted
names like `java.util.Map`, `clojure.lang.IPersistentVector`, and `nil`. Where the dispatch
function reads the class itself (a test, a map's element, `str`), `class` answers the class
value. An `Object` method catches what the hierarchy search misses, ahead of the default.

```clojure
(defmulti area :shape)
(defmethod area :default [m] 0)
(println (area {:shape :x})) ; 0

(defmulti what "tags" (fn [x] (:t x)) :default :other)
(defmethod what :other [x] 99)
(println (what {:t :zzz})) ; 99

(defmulti w :shape)
(defmethod w :go [m & r] m)
(println (w {:shape :go} [1])) ; {:shape :go}

(defmulti printable class)
(defmethod printable String [s] (str "str:" s))
(defmethod printable nil [_] "was-nil")
(defmethod printable :default [x] "dflt")
(println (printable "a")) ; str:a
(println (printable nil)) ; was-nil
(println (printable :k)) ; dflt

(defmulti shape (fn [x] (if (= String (class x)) :text {:of (class x)})))
(defmethod shape :text [x] :text)
(defmethod shape {:of Long} [x] :number)
(println (shape "a") (shape 1)) ; :text :number
```
