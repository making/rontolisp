# `export`, `import` and `use-package` of an unknown package signal no `package-error`

Difficulty: Low

Measured 2026-12-25, each in a `handler-case` with a `package-error` and an `error` clause, the package `"NOPE"`:

| form | interpreter | JVM, wasm | SBCL 2.2.9 |
| --- | --- | --- | --- |
| `export`, `unexport`, `import` into it; `use-package`, `unuse-package` of it or from it | the program ends: `error: No such package: NOPE` | `T` | `package-error`, `"NOPE"` in the slot |
| `make-package` `:use`, `delete-package`, `rename-package`, `package-nicknames`, `find-symbol`, `intern` | `package-error`, `:NOPE` in the slot | the same | `package-error`, `"NOPE"` in the slot |

The interpreter's first row is a `LispPackageException` of `PackageResolver` that no handler sees. The compiled one
is `LispMacroExpander.expandRuntimeExport`, which answers `t` in a program that creates no package.

`package-use-list` and `package-used-by-list` reached only through a computed name,
`(funcall (intern (string-upcase "package-use-list") :cl) "NOPE")`, signal the same text as a plain `error` on the
JVM and wasm (`.kb/packages.md`).

## Plan

1. The failing rows first: extend the program of `LonePackageOperationFixture` that walks a package that does not
   exist (interpreter, JVM, wasm).
2. The first row through the signal the walks use (`%no-such-package`, `.kb/packages.md`): the text once a program,
   the designator as given in the slot.
3. The second row's slot: the designator as given instead of a keyword of its upcased name. The keyword brings
   `string-upcase`'s tables, 4.6 KB raw on wasm, into a program with a computed `find-symbol` or `intern` that does
   not upcase itself: measure those first. `doc/{en,ja}/reference/functions/package-error-package.md` says which
   operators answer a keyword.
4. A program without any of them stays byte-identical.
