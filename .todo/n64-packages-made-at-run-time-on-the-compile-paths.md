# n64. Packages made at run time on the compile paths

Difficulty: Medium

On the compile paths a package is a compile-time fact (`.kb/packages.md`): `defpackage` is
"only supported as a literal top-level form", an eval'd `defpackage` answers NIL
(`EvalReferences.UNPROCESSED_DIRECTIVES`), and a symbol spelled in a package no top-level form
makes is a compile error (`No such package: DSN`). The ANSI `packages` chapter is where that
shows: 145 tests the interpreter passes and wasm does not (the JVM the same), measured 2026-12-02,
suite `ca06bd9`, a diff of passing names (`.todo/715`, "The compile paths"):

| shape | tests |
|---|---:|
| `set-up-packages` (`package-aux.lsp`) is a `defun` whose body holds literal `defpackage` forms: the defun is refused, every test calling it signals `undefined-function` | 53 |
| ``(eval `(defpackage ,n ...))`` answers NIL (`defpackage.1`-`.26`) | 26 |
| a package `make-package` makes at run time: `unintern` (14), `with-package-iterator` (4), `import`/`export`/`unexport`/`find-symbol` (7), `do-symbols`/`do-external-symbols`/`do-all-symbols` (4) | ~29 |
| `in-package` of a run-time package (`in-package.7`-`.13`) | 8 |
| a test spelling `dsn::x`/`fs-a::x`/`b::x` of a package made by an earlier form is refused | 19 |
| `do-external-symbols.9`-`.15` crash the compiler (`Cannot compile symbol: DO-EXTERNAL-SYMBOLS.9`): lost forms | 7 |
| refused for a closure the compiler cannot build (`.todo/n65`) | 3 |

Two parts, by what the compiler can know:

1. A LITERAL `defpackage` below the top level (`set-up-packages`) is known when the program
   compiles: register it then and run its effects where it stands -- `.kb/clos.md`'s "hoist, not a
   run-time `ensure-class`" for packages. Spellings in it then resolve.
2. A computed one (`eval` of a built form, `make-package`) exists only at run time: an eval'd
   `defpackage` lowers to the run-time package API, and the run-time API answers for a package it
   made (`unintern`, the iterators). Decide first whether the second part is worth its size: no
   corpus program is known to need it (`.todo/386` is the compile-time side of the same seam).

`.todo/739` section 3 (the driver skips `in-package`) qualifies the interpreter's number for this
chapter, not the compile-path gap. Done when each shape is pinned on all four backends and the
`packages` chapter re-measured on both compile paths.
