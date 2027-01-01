# Clojure: a dispatch function's `class` is its tag outside the dispatch value

Difficulty: Medium

Inside a `defmulti`'s dispatch function `class` answers the tag a method's class spelling is
stored under, not a class value (`.kb/clojure-frontend.md`, "Dispatch", "two spellings"). Where
the tag is the answer, or an element of a vector that is, the dispatch reads it right; anywhere
else it shows. Measured 2027-01-02, the same on the interpreter, the JVM, wasm P1 and the
component, each called with `"a"`:

| Dispatch function | Method | Oracle | Here |
|---|---|---|---|
| `(fn [x] {:c (class x)})` | `{:c String}` | taken | the default |
| `(fn [x] #{(class x) 1})` | `#{String 1}` | taken | the default |
| `(fn [x] (if (= String (class x)) :s :o))` | `:s` | taken | `:o`'s |
| `(fn [x] (.getName (class x)))` | `"java.lang.String"` | taken | the default |
| `(fn [x] (str (class x)))` | `"class java.lang.String"` | taken | the default |
| `(fn [x] (get {String :s} (class x) :none))` | `:s` | taken | `:none`'s |

Each takes the method when the function is made outside the `defmulti`
(`(def f (let [_ 1] (fn [x] ...)))`), where `class` answers a class value.

Related, a class value or its tag elsewhere (`(def cls (class "a"))`):

- `(derive cls ::text)` derives nothing and `(remove-method m cls)` removes nothing.
- With `(defmethod m [String 3] ...)`, `(keys (methods m))` prints `[:string 3]` for
  `[java.lang.String 3]` and `(contains? (methods m) [String 3])` is false.
- A miss reads `No method in m for dispatch value: :java.lang.Long` (`[:java.lang.Long 3]`), the
  oracle `No method in multimethod 'm' for dispatch value: class java.lang.Long`
  (`[java.lang.Long 3]`).
- A list dispatch value, `(list (class x) 3)` from a function made outside, misses the vector key
  `[String 3]`, which it is `=` to.
- With `(defmulti m class :default String)`, a value of no method misses the `String` method, its
  default.
- `(extenders P)` of a protocol extended to `String` and `(descendants h ::text)` of
  `(derive (make-hierarchy) String ::text)` hold `:string`, so `(contains? (set ...) String)` is false.

Plan: mark the `class` calls the dispatch mode lowers, keep the tag where the lowered form is the
function's answer (a tail position, an element of a vector there) and lower a class value
elsewhere. Such a program grows by the class values; measure the corpus.

Done when each row answers the oracle's line on all four backends, pinned in `clojure-spec.yaml`,
and a program with none of these shapes is byte-identical.
