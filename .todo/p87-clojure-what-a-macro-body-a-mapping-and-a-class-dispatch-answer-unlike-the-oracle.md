# Clojure: what a macro body, a mapping and a class dispatch answer unlike the oracle

Difficulty: Medium

Found 2026-12-25 beside the core.async work (`clj` 1.12.6 the oracle; each measured on the
interpreter where nothing else is said). None is pinned.

1. **An interface spelled in a class dispatch or an `isa?` is read as a core kind.** A class
   whose SIMPLE NAME is a key of `ClojureDispatchLowering.DISPATCH_CLASS_KEYWORDS` lowers to
   that kind's keyword, and the kind is one class of many that have the interface: `IFn` and
   `Fn` are `:function`, `Sequential`, `List`, `Collection`, `IPersistentCollection` and
   `IPersistentList` `:list`, `Map` `:map`. So `(isa? (class [1]) clojure.lang.Sequential)` is
   false, a `(defmethod m clojure.lang.IFn ...)` misses a var, a keyword and every
   collection, and on wasm `(isa? java.util.ArrayList java.util.List)` is false; the class
   table (`C%H-SUPERS`), which has the oracle's bases, is never asked. The interpreter's host
   walk reads the pair back the other way (`C%H-KINDS`), so there everything an `IFn` is a
   `Fn` too, and a map `Sequential`. A record's and a deftype's class has no row on wasm
   (`(isa? R clojure.lang.IRecord)` false, 13 supers in all). In a program that does not spell
   `Object`, a `Comparable` or `Serializable` method misses a string, a keyword, a character,
   a boolean, a collection and a function.

   A prototype of this way was measured the same day and is not in the tree (interpreter and
   wasm P1 only; no JVM or component leg, no test class, no `examples/clojure` sizes; the
   patch: `.todo/artefacts/p87-clojure-what-a-macro-body-a-mapping-and-a-class-dispatch-answer-unlike-the-oracle/class-dispatch-prototype.patch`):

   - `classKey` answers the kind's keyword only for a class `class` answers for the kind's
     values, by full name (`%clojure-class-kinds`), and for any other class the tables of
     `ClojureClassBases` hold a keyword of its full name, with `allClassRows`;
   - a record's or deftype's row holds its bases (`TypeDef.interfaces`, then `IRecord`'s and
     the rest, or `IType`) instead of `(name . t)`;
   - `C%H-KINDS`, the `kinds` argument of the host walk, `C%H-KIND-ROW-OK?` and
     `%clojure-dispatch-class-names` go (the run-time canon is `%clojure-kind-of-class`), and
     the simple-name map serves protocol extension alone;
   - once the program is whole, is closed and holds no class value, a class one kind's values
     alone have, which no other asked class splits, is spelled back as the kind's keyword in
     the lowered forms: the common `IPersistentMap` method keeps its one `gethash`.

   The classes of 39 values against 58 classes, true in the oracle and false here / the
   reverse, before and with it: `isa?` 3 / 53 and 3 / 7 on the interpreter, 40 / 14 and 0 / 14
   on wasm; a `defmethod` row 28 / 15 and 0 / 14, 40 / 14 and 0 / 14. The 14 are the kinds of
   several classes (map entry and vector, list and lazy seq, a sorted map or set). Of the
   programs measured both ways only the `isa?` one grew, wasm bytes (gzip -9):

   | program | before | with it |
   |---|---|---|
   | the `isa?` matrix | 276,544 (77,964) | 278,131 (77,768) |
   | the `defmethod` matrix | 295,531 (88,220) | 293,964 (86,804) |
   | `String`, `IPersistentMap`, `IPersistentVector` methods | 90,255 (29,723) | 89,224 (29,184) |
   | the same with a record and a deftype | 76,037 (25,891) | 75,283 (25,533) |
   | `IFn` and `Sequential` methods | 78,852 (26,868) | 78,476 (26,775) |
   | an `ISeq` method | 79,087 (26,769) | 75,515 (25,490) |

   Open in it: on the interpreter a record misses the `IPersistentMap` method of a program
   naming no host class (wasm finds it; cause not looked for). A macro body dispatched right
   in the one program tried; a session, and a bare `Map` no import names (the simple-name map
   takes it today), were not run. `ClojureDispatchKindsTest` and `ClojureProtocolKindsTest`
   pin the simple-name map, and the "Class chains", "Host classes" and `C%H-KIND-ROW-OK?`
   bullets of `.kb/clojure-frontend.md` and the deviations page describe what it replaces.
2. **`with-redefs-fn` of a `with-local-vars` cell answers the new value to a deref inside the
   extent** (`(with-local-vars [v 1] (with-redefs-fn {v 2} (fn [] @v)))`: the oracle's `1`,
   the thread's binding, here `2`): the cell's getter is swapped, not its root
   (`%clojure-with-redefs-fn`; `alter-var-root` of a cell writes the root).
3. **`(println (str (StringBuilder. "ab") (StringBuffer. 16) (new StringBuilder "c")))`
   compiles to either wasm target with `warning: the function %NO-APPLICABLE-METHOD is
   undefined`** (`ClojureWasmHostArmsTest`'s portable programs filter `JAVA:` lines only, so
   it passes there). What reaches the name without its definition is not found yet.
4. `ClojureInteropTest#aJavaIoFileCrossesTheJavaBoundaryAsTheHostFile` compares a temporary
   file's directory with `java.io.tmpdir` and fails (`6` for `0`) when Maven is started
   with `-Djava.io.tmpdir=...`: the property reaches the fork's `System/getProperty` and
   not its temporary-file directory.
5. **On wasm a class of the runtime's own refusals has no row unless the program names it**:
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
6. **`(.x p)` of a public field with no method of that name is refused**, on the interpreter
   and as a JVM class: `(let [p (java.awt.Point. 3 4)] (println (.x p) (. p y)))` prints `3 4`
   in the oracle, here `No matching method x found taking 0 args for java.awt.Point`;
   `(.-x p)` reads it (2026-12-25).
7. **A top-level datum headed by `defmulti`, `defrecord`, `defprotocol`, `defstruct`,
   `defonce` or `deftype` is the core form even where the namespace excludes the name and
   defines a macro of it**: `(ns p (:refer-clojure :exclude [defmulti])) (defmacro defmulti
   [x] ...) (defmulti 1)` is refused with `defmulti takes a name, a dispatch function and
   options`. Measured for `defmulti`; the pre-scan and `topLevelsOf` in `ClojureLowering` test
   the other heads by name alone too.
8. **`Object` in a dispatch vector matches nothing**: with `(defmethod f [java.util.List
   Object] ...)` over `[(class a) (class b)]`, `(f '(1) "s")` takes the default (interpreter
   and wasm). Not looked into.
9. **What a multimethod says of its classes**: `(map str (keys (methods f)))` holds
   `(:C%CLASS "clojure.lang.Fn")` where the oracle's is `interface clojure.lang.Fn`. The
   refusal of two methods neither of which is preferred names the dispatch value `:map`
   (seen with the prototype of 1), the oracle's `class clojure.lang.PersistentArrayMap ->
   interface clojure.lang.IPersistentMap and interface java.util.Map`.

Done when each is the oracle's answer on the four backends and pinned (a clojure-spec case),
or measured to be a deviation worth its page in `doc/en/clojure/deviations.md`.
