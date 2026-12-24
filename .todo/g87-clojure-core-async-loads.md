# Clojure: core.async's go blocks run through deps.edn

Difficulty: High

`{:deps {org.clojure/core.async {:mvn/version "1.6.681"}}}` runs real go blocks from the jars
as they are since 2026-12-24: the 12-line probe below prints the oracle's 12 lines on the
interpreter and as a JVM class (`.kb/clojure-frontend.md`, "core.async and
tools.analyzer.jvm (g87)" and its "Library probes" row). Neither cljw (blocked on
`Long/getLong`) nor babashka (which maps `go` to `thread`) runs tools.analyzer.jvm. Scope:
interpreter and JVM; on WASM, `go` blocks over a single-threaded scheduler is a separate
decision. Every blocker is infrastructure, never special-cased.

What is left is the cost, and what was found on the way. In order:

1. **Cost.** Measured 2026-12-24 (a shared machine, load 70-110; the oracle 11.5 s wall, 48 s
   CPU): the one-line probe `(let [c (a/chan)] (a/go (a/>! c 1)) (println (a/<!! c)))` is
   2 min 43 s wall and 3 min 53 s CPU on the interpreter, two lowering passes of some 65 s and
   90 s; the 12-line probe 3 min 40 s wall and 5 min 8 s CPU, and `-o P.class` 6 min 34 s
   wall and 8 min 34 s CPU for 43 class files of 17.3 MB (5.5 s to run). Requiring
   `clojure.core.async.impl.ioc-macros` alone is three passes of 5.6 s, 3.5 s and 3.2 s, so
   nine tenths of a pass is the some forty go blocks of `clojure.core.async` itself, each
   analyzed in the macro-time image, paid once per pass by every program requiring it.
   - **The second pass is `redefMisses` alone** (the whole-program loop printing its misses,
     2026-12-24): 922 function vars made redefinable, no other flag. `rootSetters` is on from
     the pre-scan of tools.reader's `reader_types.clj` (`(doto (make-var) (alter-var-root
     (constantly ...)))`, a `with-local-vars` var), and under it every var site of a function
     called directly is a miss (`ClojureVarLowering.varOfKey`): the mappings the image asks
     for, though nothing of one joins the program, and tools.analyzer.jvm's `#'pass` sets.
     The second pass also runs all 922 through value cells.
   - Candidates, none measured: (a) a mapping lowered for the image alone records no miss
     (its vars never reach the program's run; a macro body altering a mapped function's root
     would be refused by name) -- not enough alone, the `#'pass` sites still miss; (b) the
     alter of a var the expression itself just made (a `with-local-vars` cell, a function
     answering one) needs no site setter, so it turns no `rootSetters` on -- the pre-scan
     sees `doto`'s form without its subject; (c) a pre-scan over the require graph ahead of
     the first `defn`, collecting the `#'name` sites where a computed root setter is in
     reach; (d) the second pass reuses the first's expansions of the same forms (the go
     blocks): an expansion's evaluation also loads the namespaces a macro body's mapping
     reaches and sets the pass's flags (`loadMapped`, the mapping's var sites), which a
     reuse would have to replay, and a file's datums are read again each pass
     (`ClojureLowering`, the load of a required file), so a form has no identity across
     passes.
   - Then profile one go block's analysis in the image (JFR keeps the top 64 frames, which
     an interpreter stack outgrows, so time the analyzer's passes from Clojure); a lowering
     kept between runs is the last resort.
2. **A member declared to answer a `Throwable` answers the twin** (`.getCause`,
   `.getSuppressed`): `(identical? e (.getCause (ExecutionException. "x" e)))` is false, the
   oracle's true, while `ex-data`, `ex-message`, `ex-cause` and a rethrow read it as `e`
   (`.kb/clojure-frontend.md`, "Host exceptions"). Wrapping such an answer in
   `%clojure-host-answer` costs the next site of a chain its static receiver
   (`(.getMessage (.getCause e))`); measure that before choosing.
3. **`(isa? clojure.lang.Var clojure.lang.IDeref)` is false** (the class has no kind and is no
   chained class, `ClojureClassBases.isChained`), so a class dispatch finds a row of
   `clojure.lang.Var` itself and none of its supers. `class` of a var is `clojure.lang.Var`
   since 2026-12-24.
4. Compiling with the native binary was not tried: its image holds class designators and
   answers only registered reflection (`RT/baseLoader`'s `Thread.getContextClassLoader` among
   the calls).

Done when a program requiring `clojure.core.async` lowers in one pass, or its second costs
what the first did not already pay, with the numbers in `.kb/clojure-frontend.md`; items 2 to
4 closed or moved to items of their own.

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
