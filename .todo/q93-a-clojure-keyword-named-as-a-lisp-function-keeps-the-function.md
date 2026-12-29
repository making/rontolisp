# A Clojure keyword named as a Lisp function keeps the function

Difficulty: Medium

`LibraryDefunPruner.collectReferences` counts a string that is the whole name of a prelude function, in either case, as a
reference to it, for `(find-symbol "NAME" :pkg)` and `(intern "PKG:NAME")`. The strings of a form lowered from another
language name nothing of Lisp: the keyword `:read` is `(LIST :C%KEYWORD "read")`, `(.read in)` holds the method's name,
and `clojure.lisp` itself spells `"read"` as a method (`%clojure-io-read-part`) and `(read stream ...)` in a docstring.
Each keeps `cl:read` and the `%rd-*` family.

Measured 2026-12-30 with a pruner that counts no unqualified name of any string, raw / gzip -9:

| program | as is | not counted |
| --- | --- | --- |
| `(println (:read {:read 1 :write 2}))`, Preview 1, `--optimize=size` | 24,592 / 15,144 | 21,452 / 11,866 |
| the program of `src/test/resources/clojure-http-spec.yaml`, `--component` | 749,096 / 234,738 | 735,537 / 224,220 |
| the same to a JVM class, all files | 1,838,326 | 1,639,530 |
| `examples/clojure` text, collections, java-interop, ring-hello and bundled-namespaces, `examples/java/spring-di` | same bytes | same bytes |

`READ` is the only name that kept anything. Leaving the strings of rontolisp's own Lisp out alone changes neither
of the first two: the program's own strings keep it too. Of the names the prelude defines, those strings spell eleven
whole (`BIT`, `BIT-AND`, `BIT-NOT`, `BIT-XOR`, `CHARACTER`, `GET`, `MERGE`, `PATHNAME`, `RATIONALIZE`, `READ`,
`WRITE`), none of them to call it, and spell one as code (`(name ` or `'name`) in docstrings only.

## Plan

1. A failing test: `LibraryDefunPrunerTest#anUnqualifiedNameInAStringCountsOnlyAsCodeNotAsAWord` with
   `(println (:read {:read 1}))`.
2. Let a string count for an unqualified name by the form it stands in: not in one lowered from Clojure, Java, Scheme or
   Starlark, nor in a definition of rontolisp's own Lisp. A program can mix such a file with Lisp ones, whose strings go
   on counting, and `OwnDefinitions.isOfLoweredLanguage` answers for the whole program only, so the form's origin has
   to be known. The prelude's own text (`LispPreludeLibrary`) was not searched for a string that is called.
3. Four backends on the Clojure, Scheme, Starlark and Java specs, the sizes above again, the corpus tests.
