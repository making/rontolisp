# The printer's table lists built-in packages the program never names

Difficulty: Medium

Where any package can be current (`CurrentPackageScan`: a computed `*package*`, or a mention of `eval`, `load`
or `compile`), `PackageResolver.symbolPrintTable` holds the use lists and the corrections of every built-in
package too. hello-clack is such a program for the `eval` of `clack::%load-file` alone: its `%pc-bare-p` lists
about 80 symbols under 15 packages (`ASDF/COMPONENT`, `UIOP`, `BORDEAUX-THREADS`, ...), 10 of them under a package
the program names, and every one's name is in the module for the list alone where the program only calls it.
Each small program of the kind carries `CLOSER-COMMON-LISP`'s `CLASS-NAME`.

With the built-in packages outside `CurrentPackages.named` left out of `rows`, `extra`, `excluded`, `bareExtra` and
`bareExcluded`, 2026-12-28, raw / `gzip -9` (hello-clack is 15 bytes bigger since, for a test of the value of
`*package*`):

| Worker | now | without them |
|---|---|---|
| hello-clack | 163,017 / 91,649 | 161,749 / 90,688 |
| hello-ningle (the walk) | 615,172 / 298,399 | 614,479 / 297,857 |

Not taken: under such a package, made current by a computed name, a symbol it imports, re-exports or shadows
would no longer print as the interpreter prints it. Precedents: `KEYWORD` is current only where the program
holds it as a value, and `noClPackages` leaves such a package out already (`.kb/pretty-printer.md`, "The packages
that can be current", "What a compile path still prints bare").

## Plan

The first plan kept what the program spells (a package's name as a keyword, a symbol or a string). Measured
2026-12-28: every Worker of the kind is one for an `eval` alone, and what it spells says nothing of a form it
does not hold. An evaluated form that changes the package spells `*package*`, in the program's data or in the names
`EvalReferences` quotes, and that alone already means every package. So:

1. An `eval` or a `load` means the packages the program defines; a built-in one stays where a value names it. A
   `compile`, and an `eval` or `load` in quoted data, whose reads `EvalReferences` does not count, still mean every
   package.
2. A computed value keeps meaning every package (`.kb/pretty-printer.md`, "The packages that can be current").
3. No program may grow; the output of the ci-spec corpus and its standalone cases stays.
