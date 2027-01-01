# Clojure: a `defmulti` evaluates its dispatch datum at every call

Difficulty: Medium

`(defmulti mm (let [n (atom 0)] (fn [x] (swap! n inc))))` with methods 1 and 2 prints
`:one :one` for `(println (mm 0) (mm 0))` on every backend, the oracle `:one :two`
(2027-01-01): the dispatcher holds the datum's form, not its value
(`ClojureDispatchLowering.dispatchFnValue`). Only an open program the interpreter runs and a
session evaluate it once, at the definition (`c%mm%dispatchfn`; `.kb/clojure-frontend.md`,
"Roots where the calls read them").

Holding the value everywhere costs a cell and a `funcall` where a dispatch function is called by
name today, and moves compiled bytes: take the cell only for a datum whose evaluation can answer
differently or do something -- no keyword, no `fn` that closes over nothing, no name of a
`defn`. Measure the corpora's sizes before and after.

Done when the program above answers the oracle's line on all four backends, pinned in
`clojure-spec.yaml`, and a program whose datums are of the plain shapes is byte-identical.
