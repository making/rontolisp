# Clojure: what a macro body, a mapping and a class dispatch answer unlike the oracle

Difficulty: Medium

Found 2026-12-25 beside the core.async work (`clj` 1.12.6 the oracle; each measured on the
interpreter where nothing else is said, the first also with the image's search unkept). None is
pinned.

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
3. **An interface spelled in a class dispatch or an `isa?` is read as a core kind.** A class
   whose SIMPLE NAME is a key of `ClojureDispatchLowering.DISPATCH_CLASS_KEYWORDS` lowers to
   that kind's keyword, and the kind is one class of many that have the interface: `IFn` and
   `Fn` are `:function`, `Sequential`, `List`, `Collection`, `IPersistentCollection` and
   `IPersistentList` `:list`, `Map` `:map`. So `(isa? (class [1]) clojure.lang.Sequential)` is
   false, a `(defmethod m clojure.lang.IFn ...)` misses a var, a keyword and every
   collection, and on wasm `(isa? java.util.ArrayList java.util.List)` is false; the class
   table (`C%H-SUPERS`), which has the oracle's bases, is never asked. The interpreter's host
   walk reads the pair back the other way (`C%H-KINDS`), so there everything an `IFn` is a
   `Fn` too, and a map `Sequential`. Measured 2026-12-25, the classes of 39 values against 58
   classes, true in the oracle and false here / false there and true here: `isa?` 3 / 53 on
   the interpreter and 40 / 14 on wasm, a `defmethod` row 28 / 15 and 40 / 14. Beside the
   interfaces: a record's and a deftype's class has no row on wasm (`(isa? R
   clojure.lang.IRecord)` false, 13 supers in all), a map entry and a vector share one kind,
   a list and a lazy seq too. The way: a keyword of its own (its full name, like a throwable's)
   for each interface, the kind's keyword only for a class that `class` answers. The cost is
   the class rows in a program whose only class spelling is such an interface, which finds
   its row by one `gethash` of the kind today (`(defmethod m clojure.lang.IPersistentMap ...)`
   is the common one): measure `examples/clojure` and the class-dispatch cases of
   clojure-spec as wasm before choosing, and keep the kind where its values are all that have
   the interface.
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
7. **On wasm a class of the runtime's own refusals has no row unless the program names it**:
   `(isa? (class (try (Long/parseLong "x") (catch Exception e e))) IllegalArgumentException)`
   is false (true in the oracle, on the interpreter and as a JVM class), against `Exception`
   and `Throwable` too, and a `(defmethod m IllegalArgumentException ...)` misses it.
   `ClojureClassBases.RUNTIME_THROWABLES` lists eight classes; the library's constructors
   (`%clojure-number-format-exception` ...) make some thirty more:
   `NumberFormatException`, `StringIndexOutOfBoundsException`, `NegativeArraySizeException`,
   `IllegalStateException`, `AssertionError`, `PatternSyntaxException` and the
   `IllegalFormatException`s were seen (2026-12-25). The exception carries its chain, which
   the walk could ask where the class has no row; rows by hand grow every program that asks
   about a class.
8. **`(.x p)` of a public field with no method of that name is refused**, on the interpreter
   and as a JVM class: `(let [p (java.awt.Point. 3 4)] (println (.x p) (. p y)))` prints `3 4`
   in the oracle, here `No matching method x found taking 0 args for java.awt.Point`;
   `(.-x p)` reads it (2026-12-25).

Done when each is the oracle's answer on the four backends and pinned (a clojure-spec case),
or measured to be a deviation worth its page in `doc/en/clojure/deviations.md`.
