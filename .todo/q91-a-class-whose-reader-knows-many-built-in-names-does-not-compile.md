# A class whose reader knows many built-in names does not compile

Difficulty: Low

`FetchSpecE2eTest#clojureHttpClient` is red on its JVM leg since `efc62a7f52` (2026-12-29): the program of
`src/test/resources/clojure-http-spec.yaml` to `-o FetchSpec.class` ends with `error: CONSTANT_Utf8 exceeds 65535 bytes:
78577`, by a JVM and by the native binary. The commit before compiles it. Its component is the same bytes on both sides
(748,344 / 234,450): only the JVM backend's reader is always in the output.

`JvmReadRuntimeBuilder.emitReExported` pushes the names a run-time read of a built-in package's token answers
(`BakedSymbolAccess.reExports`, one line each) as one string constant, three times. `efc62a7f52` adds to them every
symbol of the built-in packages a string of the program qualifies that the program holds, under each of their
nicknames (`LispMacroExpander.heldReExports`).

## Plan

1. A failing test first: extend the ci-spec or JVM case `efc62a7f52` added with a program that holds as many names, or let
   `FetchSpecE2eTest#clojureHttpClient` be it (`-Drontolisp.binary=` or none).
2. Cut the table at line ends into constants of at most 65,535 modified UTF-8 bytes and look the token up in each
   (`JvmLinkage.constantChunks` cuts anywhere, and a line across two is not found).
3. See which string of the Clojure run time qualifies the package that brings the names, and whether a program that reads
   nothing needs them: 78 KB of a class nobody asks.
