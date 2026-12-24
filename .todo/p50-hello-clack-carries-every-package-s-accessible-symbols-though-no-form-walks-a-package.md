# hello-clack carries every package's accessible symbols though no form walks a package

Difficulty: Medium

## Measured (2026-12-25, hello-clack)

- `%baked-packages%` is 304,870 characters of printed table in the JVM compile
  (`-Drontolisp.debug.dump-program=1`). The accessible column of a package repeats what the
  package inherits (`cl`'s 979 names in every package using `cl`).
- The column is written because `%do-symbols-list` is defined
  (`LispMacroExpander.carriesAccessibleColumn`). No form of the program walks a package: in
  the IR (`--dump-ir`) `DO-SYMBOLS`, `DO-ALL-SYMBOLS` and `DO-EXTERNAL-SYMBOLS` are spelled
  once, in the quoted name list of `%MACRO-FN`; `%package-symbols-where` is defined with no
  caller, and it is the only caller of `%do-symbols-list`. Which spelling selected them
  (`LispPreludeLibrary`, `spelled.spells`) -- that list, or a library definition pruned
  since -- is the first thing to find.
- The table stays reachable through `%standard-name-p` (`cl`'s row) and
  `%baked-import-redirect`, whatever the tree shaker does with the walkers.

## Plan

- Select a walker by a call, not by a name the implementation's own data spells or a pruned
  definition spelled; or write the column only where a walker is called.
- The lookups then read rows (`WholeRows.ROWS`; `.kb/packages.md`, "A package known whole"):
  measure the rows that come back against the column that leaves, raw and `gzip -9`, on
  hello-clack, hello-tiny-routes and hello-ningle.
- Apart from that: a package's accessible column could hold its present symbols alone, the
  walk adding the externals of what it uses, as a run-time package's walk does.

## Acceptance

- The three Workers are smaller, raw and `gzip -9`; `do-symbols` and the lookups answer as
  before on the four backends.
