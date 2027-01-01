# Clojure: a `defmulti`'s `:hierarchy` takes a value where the oracle takes a reference

Difficulty: Low

```clojure
(def h (derive (make-hierarchy) :a :b))
(defmulti m identity :hierarchy #'h)
(defmethod m :b [x] :isb)
(println (m :a))
```

prints `:isb` on the oracle and ends here, on every backend, with
`The value (:C%VAR "user/h" ...) is not of type HASH-TABLE` (2027-01-02). The oracle takes a var,
an atom or a ref, evaluates the option once where the `defmulti` runs (after `:default`'s), and
reads the reference at every dispatch: a `def` of `h` again, or a `swap!` of the atom, shows in
the next call, and a `def` of the var that held the atom does not. A hierarchy value itself, the
one thing accepted here, and a `delay` are its `ClassCastException` (`... cannot be cast to class
clojure.lang.IRef`).

`ClojureDispatchLowering.defmultiForms` lowers the option's form into every dispatch and
`get-method`. Hold what it answers beside the dispatch function and read it through `deref`; of a
literal `#'h` the var's root stays readable in place. Keep the value form as a documented
deviation or refuse it like the oracle; the documented text is `defmulti.md`, `derive.md` and
`make-hierarchy.md` (en and ja), the cases clojure-spec `h08c` and
`ClojureLoweringTest` (`:hierarchy h`).

Done when the lines above and the `swap!` shape answer the oracle's on all four backends, pinned
in `clojure-spec.yaml`, and a program without the option is byte-identical.
