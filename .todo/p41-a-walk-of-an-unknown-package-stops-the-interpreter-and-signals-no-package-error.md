# A walk of an unknown package stops the interpreter, and signals no `package-error`

Difficulty: Low

Checked 2026-12-25, each in a `handler-case` with a `package-error` and an `error` clause:

| form over `"NO-SUCH"` | interpreter | JVM, wasm | SBCL 2.2.9 |
| --- | --- | --- | --- |
| `do-symbols`, `do-external-symbols`, `loop ... being the symbols of` | the program ends: `error: No such package: NO-SUCH` | `error` | `package-error` |
| `with-package-iterator`, `apropos-list`, `package-use-list` | `error` | `error` | `package-error` |

`package-error-package` answers `"NO-SUCH"` in SBCL. The interpreter's first row is a `LispPackageException`
thrown when the walk runs, a computed designator included, which no handler sees.

## Plan

1. The failing cases first: extend `LonePackageOperationFixture` (interpreter, JVM, wasm).
2. The interpreter's walks look the package up as `LispEvaluator.packageName` does, and both signal the
   `package-error` that `make-package` and `export` signal for an unknown package (`OP: no such package: X`,
   `.kb/packages.md`).
3. The compiled backends: `%do-symbols-list` and `%package-iterator-entries` (`LispPreludeLibrary`), the
   registry queries' signal (`LispMacroExpander`). The text is one constant a program; a program without a
   walk stays byte-identical, one with a walk may not grow by more than the class.
