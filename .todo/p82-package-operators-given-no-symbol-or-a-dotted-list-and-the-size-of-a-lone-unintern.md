# Package operators given a value that is no symbol, or a dotted list, and the size of a lone `unintern`

Difficulty: Low

Measured 2026-12-25, each form in a `handler-case` with an `error` clause.

| form | interpreter | JVM, wasm | SBCL 2.2.9 |
|---|---|---|---|
| `(export 42)`, `import`, `shadow`, `shadowing-import` | `type-error` | `T` | `type-error` |
| `(unintern 42)` | `type-error` | `NIL` | `type-error` |
| `(export '(foo . bar))`, `(use-package '(:cl . :keyword))` | `T` | `type-error` | `type-error` |
| `(eval '(in-package 42))` | `package-error` | `type-error` | `type-error` |

Size, wasm Preview 1, raw / `gzip -9`: a program whose one package operation is `(unintern 'car "NOPE")` is
31,824 / 22,663, one of `(shadow "X" "NOPE")` 7,411 / 4,085. `unintern`'s conflict check reads the external
symbols of every package (24 KB), and in a program that makes no package at run time nothing asks it.

## Plan

1. Interpreter: `LispEvaluator.symbolSpellings` and `existingPackages` drop the tail of a dotted list
   (`LispCons.toList`), and `in-package`'s designator is refused by the resolver. Rows in
   `LonePackageOperationFixture`.
2. Compiled: `LispMacroExpander.expandRuntimeExport` and the prelude's `shadow`, `shadowing-import` and
   `unintern` answer without a look at the symbols where the package is one of the source. A check costs
   bytes wherever a program exports at run time: measure it first, a literal argument needs none.
3. A form of `unintern` for a program that makes no package (`LispPreludeLibrary.Variant.ownSource`,
   `mutatesPackages`): the package exists, and whether the symbol is a keyword of `KEYWORD`.
