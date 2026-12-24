# The one-colon names of a program's internal functions need no row

Difficulty: Medium

Where a run can build a symbol's name (`intern`, `find-symbol`, the reader), every defun `PKG::NAME` a name can
reach answers to `PKG:NAME` too: a row of its own (`WasmLispCompiler`'s alias rows, and `WasmFunctionCells`'),
the name's bytes and its entry in the intern table (`.kb/symbol-runtime-api.md`, "Runtime-interned symbols as
function designators"). hello-clack's Worker has 411 of them in 12.1 KB (`RONTOLISP` 169, `ASDF` 132),
hello-ningle's 1,612 in 48.8 KB (`CL-PPCRE` 382, `RONTOLISP` 207, `ASDF` 132).

Measured 2026-12-24, raw / `gzip -9 -n`, the alias rows but those the program itself spells left out
(`aliasReachable` false; the cells' rows as they are):

| module | now | without |
| --- | --- | --- |
| hello-clack's Worker | 641,254 / 267,844 | 639,978 / 266,541 |
| hello-tiny-routes' over the full library | 830,677 / 340,401 | 828,285 / 338,122 |
| hello-ningle's | 1,269,539 / 503,009 | 1,265,465 / 498,750 |
| `examples/net/hello-clack.lisp`'s component (default level, not packed) | 1,972,318 / 388,014 | 1,958,553 / 385,987 |
| `examples/net/httpbin-ningle.lisp`'s | 4,714,956 / 747,477 | 4,680,161 / 740,546 |
| the ci-spec corpus of `b68c7398f` as one program (default level) | 11,214,297 | 11,208,417 |

The corpus printed its 10,496 lines without them, as with them. Probed without them, a package `GEO` of the
program's own and defuns written into two the implementation seeds (`rontolisp::%my-own`,
`uiop::%my-own2`), names and packages computed:

| spelling | interpreter | JVM and wasm | without the rows |
| --- | --- | --- | --- |
| `(intern "HELPER" :geo)`, `find-symbol`, `(read-from-string "geo::helper")` | `GEO::HELPER` | `GEO::HELPER` | found |
| the same of a seeded package | `RONTOLISP::%MY-OWN` | `RONTOLISP:%MY-OWN` | not found |
| `(intern "GEO:HELPER")` | `GEO::HELPER` | `GEO:HELPER` | not found |

So a builder that is given the package knows the members of a program's own, and the rows of those serve the
last line alone.

Plan:

1. The three lines as a program on every backend first (`ci-spec.yaml`); the second and third print another
   symbol on the compiled backends than on the interpreter.
2. The builders spell a seeded package's internal defun as they do a program's (the baked package table), and
   the one-argument `intern` a name of one colon whose symbol is internal. Then no row is needed on either
   backend, nor the cells'.
3. If that costs more than the rows of the packages seeded (some 300 names), those rows alone stay.
4. `RowSpellings`: an alias the program spells makes its function's value.

Exit: no module of the corpus larger, the answers the same on the four backends, the sizes in
`.kb/optimize-dead-code-elimination.md`, "The names of the functions, one list".
