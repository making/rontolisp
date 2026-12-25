# Clojure: core.async's go blocks run through deps.edn

Difficulty: High

`{:deps {org.clojure/core.async {:mvn/version "1.6.681"}}}` runs real go blocks from the jars
as they are: the 12-line probe below prints the oracle's 12 lines on the interpreter and as a
JVM class (`.kb/clojure-frontend.md`, "core.async and tools.analyzer.jvm (g87)" and its
"Library probes" row). A program requiring it lowers once, in half a minute since 2026-12-25
(the same section, "Cost" and "Where the open pass went"). Neither cljw (blocked on
`Long/getLong`) nor babashka (which maps `go` to `thread`) runs tools.analyzer.jvm. Scope:
interpreter and JVM; on WASM, `go` blocks over a single-threaded scheduler is a separate
decision. Every blocker is infrastructure, never special-cased.

What is left, in order:

1. **The one pass is half a minute, most of it the analyzer's own.** Measured 2026-12-25 (a
   shared machine, load 60-90; the oracle 11.5 s wall, 48 s CPU): the one-line probe
   `(let [c (a/chan)] (a/go (a/>! c 1)) (println (a/<!! c)))` is 37 s wall and 103 s CPU on
   the interpreter, its open pass 24.5 s of the lowering thread's CPU (72-84 s the same day,
   before the macro-time evaluator kept the multimethod searches and shared a mapping's core
   vars); the 12-line probe 35 s wall and 99 s CPU; requiring `impl.ioc-macros` alone 12.6 s
   wall. Sampled by the function the evaluator runs, the 24.5 s are the analyzer (`validate`
   8%, `uniquify-locals` 6%, `members` 5%, the scheduling of its passes when the namespace
   loads 6%), the searches that still run (8%) and the mapping rebuilds (10%). Beside the
   pass: a closed pass of 5 s that stops where tools.reader opens the program, and 6 s after
   the lowering (the interpreter loading the 2,976 forms and running them). The instrument:
   `.todo/artefacts/g87-clojure-core-async-loads/` (`mkprof.sh`).
   - The searches: 1,476 of 15,794 still run, 1.4 ms each, three quarters of it the scan of
     the 67 class rows by a call per row (`%clojure-class-row`). Measured and not made:
     `assoc :test #'equal` there is 5-10 times the scan on the interpreter and +41 B of wasm
     in a class-dispatch module (94,532 -> 94,573 B). The count of definitions moves at every
     hand-over (169 in the probe), so an answer is seldom kept across two top-level forms: a
     count moved only by what defines a class would keep it.
   - The mappings: 168 rebuilds in 2.5 s. A namespace's own part is lowered and evaluated
     again at each definition, the parts are merged by a call per entry (950 entries), and
     each of the 5,200 asks builds the state string (0.3 s).
   - `LispString.equals` and `hashCode` build a Java string of each side per call
     (`StringUTF16.compress` was 4.5% of the lowering thread's JFR samples before the two
     rules): every string compare and every string key of the interpreter pays it.
   - `-o P.class` was not measured again (2 min 36 s wall and 5 min 21 s CPU for the
     one-line probe on 2026-12-25 before the rules, 42 class files of 15.6 MB): its
     minute and a half past the interpreter's is the class's 15.6 MB.
   - A capture standing where it is called still lowers the program again: a `^:dynamic`
     var declared below a `bound-fn*` or a `future` (`ClojureLowering.capturedDynamics`).
     Reading every capture through the frame function (`c%thread-bindings%frame`, defined
     when the pass ends) would take that pass and shrink a program with several capture
     sites; one with a single site grows by a call and a function header -- measure both
     as wasm before choosing.
   - An `(alter-var-root (f) g)` over a program function answering a var a site names is
     found by the lowering, not the pre-scan (`ClojureLowering.mayBeFreshVar`): one pass
     more for such a program, none in the corpus. A pre-scan reading the required
     namespaces' makers first would take it.
2. **A member declared to answer a `Throwable` answers the twin** (`.getCause`,
   `.getSuppressed`) where Java made the exception holding it (`.kb/clojure-frontend.md`,
   "Host exceptions"). Measured 2026-12-25 on the interpreter (the oracle
   `true true {:k 1} boom true`, here `false false {:k 1} boom false`):

   ```clojure
   (let [e (ex-info "boom" {:k 1}) f (java.util.concurrent.CompletableFuture.)]
     (.completeExceptionally f e)
     (try (.get f)
          (catch java.util.concurrent.ExecutionException w
            (println (identical? e (.getCause w)) (= e (.getCause w)) (ex-data (.getCause w))
                     (.getMessage (.getCause w)) (identical? e (ex-cause w))))))
   ```

   A wrapper the program itself builds is no case: `(identical? e (.getCause
   (ExecutionException. "x" e)))` is true on the interpreter and as a JVM class, and so is
   one read back out of an `ArrayList`. Wrapping the member's answer in
   `%clojure-host-answer` costs the next site of a chain its static receiver
   (`(.getMessage (.getCause e))`); measure that before choosing.
3. **`(isa? clojure.lang.Var clojure.lang.IDeref)` is false** (the class has no kind and is no
   chained class, `ClojureClassBases.isChained`), so a class dispatch finds a row of
   `clojure.lang.Var` itself and none of its supers. Measured 2026-12-25 on the interpreter:
   `isa?` of the class is false against `IDeref`, `ARef` and even `Object` (the oracle's
   true), and `(defmulti m class) (defmethod m clojure.lang.IDeref ...)` takes `:default`
   for a var where an atom takes the `IDeref` row; `(supers clojure.lang.Var)` and `bases`
   already answer the oracle's, `instance?` too. Read 2026-12-25, not changed: the class
   value reaches `%clojure-class-isa` (a program naming no `java:` operator) with no row
   among `C%H-SUPERS`, and the function answers nil there; the host walk
   (`%clojure-host-class-isa`, a program naming one) asks the stub class's supers and should
   already answer. What is missing is an arm of the class-designator family in
   `%clojure-class-isa` for a class value of no row -- `Object`, else `c%h-isa?` of each of
   `%clojure-bases` -- which a program making no class value folds
   (`ClojureArms.Family.CLASS_DESIGNATOR`); on the interpreter the value is a host class
   object, which `%clojure-designator-p` does not answer. Measure the class-dispatch wasm
   modules before and after.
4. Compiling with the native binary was not tried: its image holds class designators and
   answers only registered reflection (`RT/baseLoader`'s `Thread.getContextClassLoader` among
   the calls).

Done when item 1's remaining costs are cut or shown to be the analyzer's, with the numbers
in `.kb/clojure-frontend.md`; items 2 to 4 closed or moved to items of their own.

The probe (oracle: `1`, `3`, `[1 2 3]`, `[nil false]`, `[boom {:k 1}]`, `:bound`, `42`,
`[1 2 3]`, `[2 3 4]`, `:x :x`, `7`, `ABC2`):

```clojure
(require '[clojure.core.async :as a :refer [go go-loop <! >! <!! >!! chan timeout alts! close!]])
(let [c (chan)] (go (>! c 1)) (println (<!! c)))
(println (<!! (go (+ 1 2))))
(let [c (chan 3)]
  (go (doseq [i [1 2 3]] (>! c i)) (close! c))
  (println (<!! (go-loop [acc []] (if-let [v (<! c)] (recur (conj acc v)) acc)))))
(println (<!! (go (let [c (chan) [v port] (alts! [c (timeout 20)])] [v (= port c)]))))
(println (<!! (go (try (<! (timeout 5)) (throw (ex-info "boom" {:k 1})) (catch clojure.lang.ExceptionInfo e [(ex-message e) (ex-data e)])))))
(def ^:dynamic *v* :root)
(println (binding [*v* :bound] (<!! (go (<! (timeout 5)) *v*))))
(println (<!! (a/thread (* 6 7))))
(let [in (chan) out (chan)] (a/pipe in out) (a/onto-chan! in [1 2 3]) (println (<!! (a/into [] out))))
(let [c (chan 5 (map inc))] (a/onto-chan! c [1 2 3]) (println (<!! (a/into [] c))))
(let [src (chan) m (a/mult src) t1 (chan 2) t2 (chan 2)]
  (a/tap m t1) (a/tap m t2) (>!! src :x) (println (<!! t1) (<!! t2)))
(println (<!! (go (<! (go (<! (go 7)))))))
(println (<!! (go (let [^String s "abc" n 2] (<! (timeout 5)) (str (.toUpperCase s) n)))))
```

Run it under a timeout: a line that fails leaves its `<!!` waiting.
