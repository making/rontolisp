# What a computed package designator costs: its second lookup, and a name the compile could fold

Difficulty: Medium

A size and speed item, no wrong answer but the one under "Found". `.kb/packages.md`, "Compiled
lookups answer through the registry", "One `%find-package` defun per program" and "A package known
whole". The designators, `cl`'s names and the statuses are rows of `%baked-access%` already, and
`%symbol-cell` answers `(SYMBOL . STATUS)`.

## Measured (2026-12-26)

- A `find-symbol` whose status is read, under a computed designator, calls `%symbol-cell` twice, once for
  its `car` and once for its `cdr`: 200,000 with a keyword designator take 0.19 s of user CPU on
  Preview 1 and 1.05 s on the JVM, its start included.
- A name spelled by a call the compile can run, `(string '#:run)`, counts as computed: a program whose
  only lookup is `(find-symbol (string '#:run) :p)` carries `P`'s row and the lookup.
- A program that only asks `symbol-package` decodes the standard names with a decoder of its own
  (`LispMacroExpander.standardNameDefinition`) over the general `subseq` and `char`, where the rows'
  (`PackedAccess.decoder`) needs neither.

## Plan

- Bind the cell once where both values are consumed. `lowerMvProducer` has no compile context: a program
  that changes packages at run time, one without rows and the interpreter keep the two halves, so the
  one-cell shape is for `injectBakedAccess` to put in, where it knows the program carries `%symbol-cell`.
- Fold `string` and `symbol-name` of a quoted symbol as a literal name, where `PackageResolver` resolves
  the `find-symbol` and `intern` calls.
- Write the standard names' own table with the marks of `PackedAccess` and its decoder; the row of `cl`
  and that table are then one format.

## Found

- `(find-symbol "CAR" p)` with `p` computed and naming a seeded package that uses `cl` (`:asdf`), in a
  program that carries the symbol columns (it walks a package): the interpreter answers `CAR :INHERITED`,
  the JVM and both WASM outputs `NIL NIL`. A row made on the first lookup names itself in the place of
  `cl` unless the program defines the package.

## Acceptance

- hello-clack, hello-tiny-routes and hello-ningle are no larger, raw and `gzip -9`; a program without a
  computed designator or such a name keeps its bytes.
- `StandardNameLookupFixture`, `InheritedFindSymbolFixture` and `LonePackageOperationFixture` are
  unchanged on the four backends.
