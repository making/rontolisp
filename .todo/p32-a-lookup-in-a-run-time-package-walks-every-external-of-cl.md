# A lookup in a run-time package walks every external of `cl` on the compile paths

Difficulty: Medium

`find-symbol`, `intern` and a read into a package `make-package` made with `:use '(:cl)` take 2 to 3 ms each
in a compiled program. Measured 2026-12-24 on a loaded machine, twice, 2,500 `(find-symbol s pkg)` of five
names: 6.1 and 7.8 s on P1, 4.9 and 4.4 s on the JVM, 0.03 and 0.11 s on the interpreter, 1 ms on SBCL; under
`:use nil` 2 ms on P1 and the JVM.

`%runtime-external-find` (`LispPreludeLibrary`) unpacks the used package's row of `%baked-packages%` with
`%split-packed` and interns each spelling, 979 for `cl`, for one name, found or not.

## Plan

1. Answer `cl` first. `%standard-name-p`'s table is 7.4 K more in a program that holds the packed row already
   (`.kb/packages.md`, "The standard names at run time"); decoding the row once per package into an `equal`
   table on first use costs code alone and serves every baked package. Measure both on
   `(make-package ...)` programs, raw and `gzip -9`.
2. `%do-symbols-list` and `%baked-external-*` unpack the same rows: share the table only if it is smaller.
3. The printer asks these externals for a name the program does not spell, under a run-time package using no
   `cl` (`.kb/pretty-printer.md`, "A package made at run time"), and is spared the walk otherwise. With a
   fast lookup `%runtime-package-reads-p` needs no `standard` argument.
