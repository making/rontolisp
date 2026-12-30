# Clojure: what a macro body, a mapping and a class dispatch answer unlike the oracle

Difficulty: Medium

Found 2026-12-25 beside the core.async work (`clj` 1.12.6 the oracle; each measured on the
interpreter where nothing else is said). Items 1-4 and 6-9 are done 2026-12-30 (pinned by
clojure-spec cases or, for 9, documented in `doc/{en,ja}/clojure/deviations.md`). What
remains is item 5.

5. **On wasm a class of the runtime's own refusals has no row unless the program names it**:
   `(isa? (class (try (Long/parseLong "x") (catch Exception e e))) IllegalArgumentException)`
   is false (true in the oracle, on the interpreter and as a JVM class), against `Exception`
   and `Throwable` too, and a `(defmethod m IllegalArgumentException ...)` misses it — the
   same on a multimethod whose dispatch function is `class`.
   `ClojureClassBases.RUNTIME_THROWABLES` lists eight classes; the library's constructors
   (`%clojure-number-format-exception` ...) make some thirty more:
   `NumberFormatException`, `StringIndexOutOfBoundsException`, `NegativeArraySizeException`,
   `IllegalStateException`, `AssertionError`, `PatternSyntaxException` and the
   `IllegalFormatException`s were seen (2026-12-25).
   Cause (2026-12-30): `%clojure-exception-class` answers the class keyword of the
   condition's chain, and the row of that class exists only when the program names it
   (`askedClasses`), so the wasm walk finds no bases (`%clojure-host-name-bases` is a host
   arm there). `ClojureThrowables.PARENTS` (67 entries) holds the oracle's bases of every
   such throwable, so the lowering could record the rows of every throwable below an asked
   throwable class when the exception arm is made (cost: rows per program asking about a
   throwable, e.g. 6-10 for `IllegalArgumentException`, all 67 for `Exception`/`Throwable`)
   — measure before choosing it. The exception value carries its chain, which the walk
   could ask where the class has no row, if the class value kept that link.
   Done when the oracle's answer on the four backends and pinned in a clojure-spec case.
