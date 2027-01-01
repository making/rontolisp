# Clojure: where no library body waits for its first name

Difficulty: High

The interpreter lowers a library's go block where a form first names the function around it
(`.kb/clojure-frontend.md`, "Late bodies"). Two kinds of program still take every one of them
in place. Measured 2027-01-01 (load 25-50) on the one-line probe of core.async 1.6.681, which
starts in 10.1 s and allocates 2.5 GB on the main thread:

1. **A program altering a var no `#'x` names.** `ClojureLowering.rootSetters` then gives every
   function whose var is taken a value cell, a mapping takes every var, and
   `ClojureLateBodies.waiting` finds no plain function. With
   `(defn step [n] (inc n)) (defn picked [] #'step) (alter-var-root (picked) (fn [f] (comp f f)))`
   above it the probe starts in 27.9 s and allocates 8.7 GB. One pass of that is a second open
   one: the pre-scan takes `(picked)` for a call that may answer a `with-local-vars` cell
   (`ClojureLowering.mayBeFreshVar`), and the lowering turns the setters on once it met a var a
   site names. Two ways: a body that waits together with the store of its cell, or no value
   cells in an open program the interpreter runs, an alter re-pointing the cells its calls name
   (`ClojureLowering.repointed`) as a run-time `defn` does. The second would also lift a
   session's refusal of a `with-redefs` of a function called directly
   (`ClojureControlLoweringTest`).
2. **A JVM class** compiles the bodies no form names (1 min 36 s, 43 class files, 15.2 MB for
   the probe on 2026-12-25). It lowers again as it runs, so a body could go to the fragment of
   the first call naming it (`.kb/jvm-run-time-lowering.md`). The JVM output's size and speed
   come after the wasm side's, so this is last.

Done when the program of 1 starts within half as much again as the plain probe with the
oracle's output, compiled output byte-identical, and 2 is done or dropped with its numbers in
`.kb`.
