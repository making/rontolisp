# Package operations SBCL carries out that end the interpreter's program or a compile

Difficulty: Low

Measured 2026-12-25, each but the top-level one in a `handler-case` with an `error` clause, `p` a variable:

| form | interpreter | JVM, wasm | SBCL 2.2.9 |
| --- | --- | --- | --- |
| `(export :foo p)`, `unexport`, `import`, `shadow`, `shadowing-import`, `unintern`, `(unuse-package :cl p)`, `p` = `:keyword` | the program ends: `error: No such package: KEYWORD` | `T`, `unintern` `NIL`; `package-error` for `export` in a program that makes a package at run time | `T` |
| `(use-package :cl p)`, `p` = `:keyword` | the same | `T` | a name conflict |
| `(use-package p p)` | the program ends: `error: Cannot USE-PACKAGE SF-B in itself` | `T` | `T` |
| `(import s p)`, the home package of `s` deleted | the program ends: `error: No such package: SF-C` | `T` | `T` |
| top level: `(make-package "SF-E" :use nil)`, then `(use-package "SF-E")` (`export` and `import` into it too) | done | the compile ends: `error: No such package: SF-E` | done |
| `(use-package 42)` | an `error` | `type-error` | `type-error` |

Where the interpreter ends the program, `PackageResolver` throws a `LispPackageException`, which no handler sees.
`PackageResolverTest`, `doc/{en,ja}/reference/functions/use-package.md` and `.kb/packages.md` pin
`(use-package p p)` as intended.

## Plan

1. Failing rows in `LonePackageOperationFixture` (interpreter, JVM, wasm), then the answers of SBCL. The
   `package-error` slot and the order of the checks are done (`.kb/packages.md`, "Runtime tier").
2. The top-level row: a directive naming a package no `defpackage` of the program makes is left to its run-time
   function where the program calls `make-package`; symbols read later in that package stay a compile error.
3. Size, wasm Preview 1: a program that makes packages at run time and calls `shadow`, or a computed `export` or
   `use-package`, carries the printer's `%print-cased` though it never leaves `cl-user`, because
   `%runtime-package-op` reads `*package*` and shares its prelude entry with the `prin1-to-string` of the export
   checks. With the two apart `(shadow "X" "NOPE")` measured 332,471 / 110,824 -> 323,729 / 108,694 (raw /
   `gzip -9`). A program that does leave `cl-user` has to keep the renderer: the checks' texts print a symbol.
