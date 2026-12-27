# A program in a package of its own carries the text walk for the package alone

Difficulty: Medium

`(print (list 'foo (car '(bar))))` in `cl-user` against the same behind `(defpackage :app (:use :cl))
(in-package :app)`, P1 raw / `gzip -9`, 2026-12-28:

| program | raw / `gzip -9` |
|---|---|
| in `cl-user` | 2,230 / 1,248 |
| in `:app` | 11,118 / 5,016 |
| in `cl-user`, `(use-package :lib)`, a symbol of `lib` printed | 1,514 / 950 (without the printer 1,438 / 900) |
| the same, `(print *package*)` beside it | 8,169 / 4,078 |

The second and the fourth name no printer control but `*package*`, and carry `%pc-walk` and the
`SymbolPrintTable` for it. The third does without: the raw `prin1` asks `%pc-bare-p` (`compiler/ClUserPrinter`,
`.kb/pretty-printer.md`). In hello-clack (165,320 raw) the walk and the table are 2,740 bytes of functions
(`%pc-unqualified` 1,438, `%pc-walk` 1,044, `%pc-chain-stop` 126, `%print-cased` 88, `%pc-on-path` 44).

## Plan

1. Where `printsUnderAPackage` is the only reason for the walk, give the program `%pc-bare-p` with the table's
   answer (`expandSymbolPrintBareP`) and leave the walk out. Two things `ClUserPrinter` does not need today:
   the name of the current package, which must not be made inside the raw `prin1` (wasm: a computed
   `symbol-name` is a conversion, and those are not re-entrant), so the flag could hold it; and the
   nickname a qualifier becomes (`%pc-qualifier`).
2. What the walk does besides must stay: a cyclic list, `#<PKG::K>` outside `K`'s package, a bare `cl-user` or
   `cl` symbol that prints qualified (`%home-spelling`), packages made at run time.
3. No program may grow (the Workers, the Java examples, the ci-spec cases), the output stays the same on all
   four. hello-ningle prints readably, so it keeps the walk.
