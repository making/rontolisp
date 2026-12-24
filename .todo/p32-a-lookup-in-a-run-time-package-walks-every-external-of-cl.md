# A lookup in a run-time package walks every external of `cl` on the compile paths

Difficulty: Medium

**The plan is done (2026-12-25); this file's removal and its row in `.todo/history/2026-12.md` are left.**
The numbers are in `.kb/packages.md`, "Runtime tier".

- 1: each packed column a lookup asks is decoded once into an `equal` table of `(name symbol)` cells
  (`%baked-symbols`); `%standard-name-p` reads `cl`'s row where the externals travel.
- 2: `%baked-import-redirect` and `%baked-export-check` share the table; `%do-symbols-list` needs the order
  and keeps unpacking.
- 3: `%runtime-package-reads-p` takes no `standard` argument.
- What it left: `.todo/p40-a-program-that-reads-data-holds-every-function-of-cl-on-wasm.md` and
  `.todo/p41-a-walk-of-an-unknown-package-stops-the-interpreter-and-signals-no-package-error.md`.

As it was filed:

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
