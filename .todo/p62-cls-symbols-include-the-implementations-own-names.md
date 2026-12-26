# `cl`'s symbols include the implementation's own names

Difficulty: Medium

`(do-symbols (s :common-lisp) ..)` walks 1,350 symbols on the interpreter, the JVM and wasm where SBCL walks
978: 371 of ours are implementation names (`%PATH-NS`, `%RD-DATUM` ..), internal symbols of the package.
`(find-all-symbols "%PATH-NS")` and `apropos-list` answer them too, and `(find-symbol "%PATH-NS" :cl)` is
`:INTERNAL`. A program that walks a package carries their spellings in the table of packages. A compiled
`with-package-iterator` over `:cl` says `:INHERITED` of 380 of them, and a compiled `find-symbol` answers nil
for each, where the interpreter says `:INTERNAL` to both (2026-12-27).

Measured (`--optimize=size`, raw / `gzip -9`, 2026-12-25) with `cl`'s internal symbols left out of
`PackageResolver.runtimeBakedPackages`'s accessible column alone: a program of one `(do-symbols (s :common-lisp)
..)` 25,661 / 16,248 -> 23,794 / 14,241. The Workers hello-clack and hello-tiny-routes hold no column of `cl` any
more and are the same bytes either way: what is left is the answers, and the programs that walk `cl`. The
compiled `do-symbols` then walks 979 symbols and the interpreter's 1,353, so this is a number, not the change.

## Plan

1. Leave `ImplementationNames` out where a package answers for its symbols (`accessibleEntriesOf` and what
   reads it: the walks, `find-symbol`, `find-all-symbols`, `apropos`), on all four backends. The reader and
   the resolver keep placing a bare `%name` of the implementation as they do.
2. What an expansion spells and a run-time `read` or `intern` resolves must stay the same symbol: check
   `eval` of an expansion that names a `%` helper, and the printer's `symbol-package` of one.
3. Extend the package-walk rows of `ci-spec.yaml` (the count against SBCL's 978) first.
