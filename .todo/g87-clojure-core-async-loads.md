# Clojure: core.async's go blocks run through deps.edn

Difficulty: High

`{:deps {org.clojure/core.async {:mvn/version "1.6.681"}}}` with
`(let [c (a/chan)] (a/go (a/>! c 1)) (println (a/<!! c)))` (oracle `1`) prints `1` on the
interpreter and as a JVM class since 2026-12-24, from the jars as they are: neither cljw
(blocked on `Long/getLong`) nor babashka (which maps `go` to `thread`) runs tools.analyzer.jvm.
Scope: interpreter and JVM; on WASM, `go` blocks over a single-threaded scheduler is a separate
decision. Every blocker is infrastructure, never special-cased.

What the chain took is in `.kb/clojure-frontend.md`, "core.async and tools.analyzer.jvm
(g87)". What is left was measured there with a 12-line probe (`go-loop`, `alts!`, `timeout`, a
`try` around a park, binding conveyance, `thread`, `pipe`, a transducer channel, `mult`, nested
`go`, a hinted local across a park): 3 lines are the oracle's, on the interpreter and as a JVM
class alike. Plan, in order:

1. **A map and a set keep the key object first stored, a symbol's metadata with it.** The state
   machine counts the values living across blocks with
   `(filter instruction? (keys index))` over symbols tagged `{::instruction true}`: zero here,
   so every block that parks with a value alive writes past its state array (`Index 6 out of
   bounds for length 6`). Oracle: `(meta (first (keys (assoc {} (with-meta 'a {:m 1}) 1))))`
   is `{:m 1}`; `(assoc m 'a 2)` over it keeps the tagged key, `(assoc {'a 1} k 2)` the bare
   one; a set and `distinct` likewise. Here `%clojure-store-key` stores the bare symbol. Two
   routes, neither measured: (a) a symbol carrying metadata is a structural key, its class the
   bare symbol and every wrapper of it, so a bare-symbol lookup asks the class once any
   wrapper is a key (a global count keeps the common path a `gethash`), and a literal symbol
   key leaves the scalar fast path (`isScalarKeyForm`); (b) the table keeps bare keys and a
   side table carries the key objects, which every copying verb must carry over. Measure the
   keyword-only and symbol-keyed lookup cost on wasm first (`.kb/clojure-frontend.md`,
   "Structural keys"), and manifold's `let-flow` reads the same metadata ("riddley (j27)").
2. **A condition handed to a host member comes back as itself.** The machine stores a caught
   exception in its `AtomicReferenceArray` and reads it back to pick its catch: an `ex-info`
   comes back its host twin (a plain exception: no `ex-data`, not an `ExceptionInfo`), and a
   condition with no twin (a runtime error's) is `class LispInstance cannot be cast to class
   java.lang.Object`. The twin must stay what Java sees (`Throwable` parameters); what comes
   back to the program is the condition it was made of. That is a reverse map at the three
   copies of the boundary (`eval/JavaInterop`, `JvmJavaDirectSites`, `JavaBridgeTemplate`;
   `.kb/java-interop.md`), and a handle for a condition with no twin, as a collection's member
   already gets (`%clojure-host-member`).
3. Run the 12-line probe again on the interpreter and as a JVM class, fix what it shows next
   (binding conveyance across a park, `alts!`, nested `go` were never reached), and replace the
   "Library probes" row, which today says 3 of 12 on both. Compiling with the
   native binary was not tried: its image holds class designators and answers only registered
   reflection (`RT/baseLoader`'s `Thread.getContextClassLoader` among the calls).
4. `class` of a var answers `clojure.lang.PersistentList` (the tag has no var arm): a var object
   inside a form would take tools.analyzer's `ISeq` row.
5. Cost. Measured 2026-12-24 (a shared machine; the oracle 11.5 s wall, 48 s CPU): the
   one-line probe is 2 min 34 s wall and 3 min 52 s CPU on the interpreter, `-o P.class`
   4 min 16 s wall and 6 min 58 s CPU for 46 class files of 17.0 MB. The interpreter's time is
   two lowering passes of 69 s and 78 s and a run of 3.4 s. Requiring
   `clojure.core.async.impl.ioc-macros` alone (the analyzer, tools.reader and the go macros,
   no go block) is three passes of 5.6 s, 3.5 s and 3.2 s, so nine tenths of a pass is the
   some forty go blocks of `clojure.core.async` itself, each analyzed in the macro-time image,
   and every program requiring the namespace pays it once per pass. In order: find what
   makes the second pass (candidates: the frame capture seeding the dynamic vars,
   `with-bindings` asking for the binders) and whether the pre-scan can decide it; then
   profile one go block's analysis
   in the image (JFR keeps the top 64 frames, which an interpreter stack outgrows, so time
   the analyzer's passes from Clojure); a lowering kept between runs is the last resort.

Done when the 12-line probe prints the oracle's lines on the interpreter and the JVM, with a
"Library probes" row. The probe (oracle: `1`, `3`, `[1 2 3]`, `[nil false]`, `[boom {:k 1}]`,
`:bound`, `42`, `[1 2 3]`, `[2 3 4]`, `:x :x`, `7`, `ABC2`):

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
