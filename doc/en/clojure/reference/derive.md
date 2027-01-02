# derive

`(derive tag parent)`
`(derive h tag parent)`

Records `tag` as a child of `parent`. The two-argument form rewrites the global hierarchy and
answers `nil`; the three-argument form answers an updated hierarchy value, leaving the argument
untouched -- `defmulti`'s `:hierarchy` dispatches through such a value. A class as `tag`, spelled or computed, stands for the class
of its values, as in `isa?`, so deriving a throwable class reaches every subclass.

```clojure
(derive :circle :shape)
(println (isa? :circle :shape)) ; true
(def h (derive (make-hierarchy) :p :q))
(println (isa? h :p :q)) ; true
(derive ::sparrow ::bird)
(println (isa? ::sparrow ::bird)) ; true
(derive Exception ::failure)
(println (isa? (class (ex-info "m" {})) ::failure)) ; true
```
