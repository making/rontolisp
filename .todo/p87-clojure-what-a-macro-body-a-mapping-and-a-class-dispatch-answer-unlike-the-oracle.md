# Clojure: what a macro body, a mapping and a class dispatch answer unlike the oracle

Difficulty: Medium

Found 2026-12-25 beside the core.async work (`clj` 1.12.6 the oracle; each measured on the
interpreter, the first also with the image's search unkept). None is pinned.

1. **A top-level `remove-method` or `prefer-method` does not reach a macro body.** The
   lowering hands definitions to the macro-time evaluator, and neither is one
   (`ClojureMacroLowering.handOver`). The oracle prints `:parent :dflt`, here `:parent
   :parent`; with `prefer-method` between two methods a value derives from, the body's call
   is `Multiple methods in multimethod ... match dispatch value` where the oracle picks:

   ```clojure
   (defmulti m identity)
   (defmethod m :default [x] :dflt)
   (defmethod m ::parent [x] :parent)
   (derive ::kid ::parent)
   (defmacro m-of [k] (m k))
   (print (m-of ::kid) "")
   (remove-method m ::parent)
   (println (m-of ::kid))
   ```

2. **`ns-map` of a namespace interning a core name it does not exclude answers the core
   var** (`ClojureNamespaceLowering.mappingsOfNamed`: the core pairs come after the interns
   and the later pair wins). `(ns n) (defn map [] 1) (println (get (ns-map *ns*) 'map))` is
   `#'n/map` in the oracle, `#'clojure.core/map` here, in a program and in a macro body.
3. **A vector's class is no `clojure.lang.Sequential`**: `(isa? (class [1])
   clojure.lang.Sequential)` is false and a `(defmethod m clojure.lang.Sequential ...)` row
   misses a vector (`:dflt`; the oracle's row), where a list takes it and `(instance?
   clojure.lang.Sequential [1])` is true. The kind's supers lack the interface
   (`ClojureValueClasses.kindSupers`).
4. **`with-redefs-fn` of a `with-local-vars` cell answers the new value to a deref inside the
   extent** (`(with-local-vars [v 1] (with-redefs-fn {v 2} (fn [] @v)))`: the oracle's `1`,
   the thread's binding, here `2`): the cell's getter is swapped, not its root
   (`%clojure-with-redefs-fn`; `alter-var-root` of a cell writes the root).
5. **`(println (str (StringBuilder. "ab") (StringBuffer. 16) (new StringBuilder "c")))`
   compiles to either wasm target with `warning: the function %NO-APPLICABLE-METHOD is
   undefined`** (`ClojureWasmHostArmsTest`'s portable programs filter `JAVA:` lines only, so
   it passes there). What reaches the name without its definition is not found yet.
6. `ClojureInteropTest#aJavaIoFileCrossesTheJavaBoundaryAsTheHostFile` compares a temporary
   file's directory with `java.io.tmpdir` and fails (`6` for `0`) when Maven is started
   with `-Djava.io.tmpdir=...`: the property reaches the fork's `System/getProperty` and
   not its temporary-file directory.

Done when each is the oracle's answer on the four backends and pinned (a clojure-spec case),
or measured to be a deviation worth its page in `doc/en/clojure/deviations.md`.
