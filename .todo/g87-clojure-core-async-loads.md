# Clojure: core.async's go blocks run through deps.edn

Difficulty: High

`{:deps {org.clojure/core.async {:mvn/version "1.6.681"}}}` runs real go blocks from the jars
as they are: the 12-line probe below prints the oracle's 12 lines on the interpreter and as a
JVM class (`.kb/clojure-frontend.md`, "core.async and tools.analyzer.jvm (g87)" and its
"Library probes" row). A program requiring it lowers once since 2026-12-25: a closed pass
stopped after some 5 s where tools.reader opens the program, then one open pass (the same
section, "Cost" and "What it lowered twice for"). Neither cljw (blocked on `Long/getLong`)
nor babashka (which maps `go` to `thread`) runs tools.analyzer.jvm. Scope: interpreter and
JVM; on WASM, `go` blocks over a single-threaded scheduler is a separate decision. Every
blocker is infrastructure, never special-cased.

What is left, in order:

1. **The one pass is a minute.** Measured 2026-12-25 (a shared machine, load 50-80; the
   oracle 11.5 s wall, 48 s CPU): the one-line probe
   `(let [c (a/chan)] (a/go (a/>! c 1)) (println (a/<!! c)))` is 1 min 10 s wall and 2 min
   29 s CPU on the interpreter, its open pass 59.6 s of the lowering thread's CPU; the
   12-line probe 2 min 9 s wall and 3 min 35 s CPU; `-o P.class` 2 min 36 s wall and 5 min
   21 s CPU for the one-line probe, 3 min 42 s and 6 min 1 s for the 12-line one (42 class
   files of 15.7 MB, 2.3 s to run). Requiring `clojure.core.async.impl.ioc-macros` alone is
   13.5 s wall, an open pass of 3.4 s, so nine tenths of the pass is the some forty go
   blocks of `clojure.core.async` itself, each analyzed in the macro-time image, paid by
   every program requiring it; a JVM class pays a minute and a half more for its 15.7 MB.
   - Profile one go block's analysis in the image (JFR keeps the top 64 frames, which an
     interpreter stack outgrows: raise its stack depth, or time the analyzer's passes from
     Clojure); a lowering kept between runs is the last resort.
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
   `clojure.lang.Var` itself and none of its supers. `class` of a var is `clojure.lang.Var`
   since 2026-12-24. Measured 2026-12-25 on the interpreter: `isa?` of the class is false
   against `IDeref`, `ARef` and even `Object` (the oracle's true), and
   `(defmulti m class) (defmethod m clojure.lang.IDeref ...)` takes `:default` for a var
   where an atom takes the `IDeref` row; `(supers clojure.lang.Var)` and `bases` already
   answer the oracle's (the designator table, `%clojure-class-bases-text`, has its row),
   `instance?` too, and `(isa? clojure.lang.Atom clojure.lang.IDeref)` is true. So what is
   missing is `isa?` and the class dispatch reading the table's supers for a class value
   of no kind and no chain.
4. Compiling with the native binary was not tried: its image holds class designators and
   answers only registered reflection (`RT/baseLoader`'s `Thread.getContextClassLoader` among
   the calls).

Done when the minute of item 1 is measured down to where it goes (the analyzer's passes per
go block) and cut or shown to be the image's speed, with the numbers in
`.kb/clojure-frontend.md`; items 2 to 4 closed or moved to items of their own.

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
