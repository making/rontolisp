# What a computed package designator costs: its table of names and a second lookup

Difficulty: Medium

A size and speed item, no wrong answer. `.kb/packages.md`, "One `%find-package` defun per
program" and "A package known whole".

## Measured (2026-12-25)

- `%find-package` is an `assoc` over a literal alist of every designator, about 130 pairs of a
  string and a keyword. Its body is 1,182 B of hello-clack's 381,930 (`--no-wasi
  --optimize=size`). The `%baked-access%` rows beside it are front-coded (`PackedSpellings`) and
  decoded into an `equal` hash table at the first lookup.
- A `find-symbol` whose status is read, under a computed designator, looks the package up twice:
  in `%symbol-in-package` and in `%baked-access-status`. 200,000 of them with a keyword
  designator take 1.7 s on Preview 1 and 0.6 s on the JVM; 0.9 s and 0.45 s when the status half
  took the keyword as it stood, which the rows allowed while they held every nickname.
- A name spelled by a call the compile can run, `(string '#:run)`, counts as computed: a program
  whose only lookup is `(find-symbol (string '#:run) :p)` carries `P`'s row and the lookup.

## Plan

- Pack the designators as the rows are, a nickname with its package, where the program carries a
  row (the hash tables and the loader are there); the alist elsewhere.
- One function that answers the `(SYMBOL . STATUS)` pair, which `%baked-access` has already: the
  value half its `car`, the status half its `cdr`.
- Fold `string` and `symbol-name` of a quoted symbol as a literal name.

## Acceptance

- hello-clack, hello-tiny-routes and hello-ningle are smaller, raw and `gzip -9`; a program without
  a computed designator or such a name keeps its bytes.
- `StandardNameLookupFixture` and `InheritedFindSymbolFixture` are unchanged on the four backends.
