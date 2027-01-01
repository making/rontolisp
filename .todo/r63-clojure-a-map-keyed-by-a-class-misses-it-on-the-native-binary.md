# Clojure: a map keyed by a class misses it on the native binary

Difficulty: Medium

`(get {String :found} (type "a") :miss)` prints `:miss` on the binary's interpreter and `:found` on
the jar (2027-01-02); so do a `java.util.regex.Pattern`, `java.util.Date` and `java.io.File` key and
the set `#{java.util.regex.Pattern}`. `(= String (type "a"))` is `true` on both. No error is raised,
so a dispatch table by class silently takes its default.

An image makes no class value (`%clojure-host-classes-p` in
`src/main/resources/am/ik/rontolisp/eval/clojure.lisp`), so `(type "a")` is the designator, hashed by
its name, while the literal `String` of a program with a `java:` operator stays the host's `Class`,
hashed by identity (`%clojure-other-hash`). `=` compares them by name; the hash does not. Either the
literal becomes the designator there too, which that function's text already promises ("one
representation for every class of a program"), or a host `Class` hashes by its name where designators
stand beside it. Check `identical?` (`false` on the binary) under the first.

Two lines of the spec case
`ancestors-of-a-kind-hold-the-classes-its-values-implement-and-class-names-read-as-keywords` differ on
the binary as well: `(contains? (ancestors :function) Object)` and
`(contains? (ancestors :string) CharSequence)` print `false`, the same lookup of a literal.

Done when each of these prints what the jar prints, pinned in `ClojureNativeLoweringE2eTest` by
extending a program it runs, and a program that uses no class value compiles byte-identical on every
backend.
