# alter-var-root

`(alter-var-root v f & args)`

Replaces the root of the var `v` with `(apply f root args)` and answers the new root.
A `defn` named as `#'f` by an `alter-var-root` is called through its var, so every
caller sees the new root, like a `with-redefs` target. In a program that alters a var
it computes (a local, `alter-var-root` as a value), every `defn` whose var it takes
with `#'` is called through its var. In the REPL, and in a file the interpreter runs that
may itself evaluate as it runs (see [defn](defn.md)), every `defn` is, however the var is
found. A [`with-local-vars`](with-local-vars.md) cell
carries a root of its own, which the call replaces under the value its extent binds;
altering one -- the cell, or the answer of a function answering a cell of its own --
changes nothing for the program's other vars.

A `clojure.core` var, a multimethod, a record constructor and a test have no root to
replace and are refused by name, as is, in a form a JVM class evaluates as it runs, a
protocol method or a `defn` without `^:redef` defined before that form. A value that is no
var is a `ClassCastException`, `nil` a `NullPointerException`.

Deviation: inside a `binding` of a `^:dynamic` var, `alter-var-root` of that var changes
the binding instead of the root.

```clojure
(def counter 1)
(println (alter-var-root #'counter + 10) counter) ; 11 11
(defn greet [] "hello")
(defn welcome [] (greet))
(alter-var-root #'greet (fn [old] (fn [] (str (old) "!"))))
(println (welcome)) ; hello!
```
