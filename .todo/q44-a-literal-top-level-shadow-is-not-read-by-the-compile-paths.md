# A literal top-level `shadow` is not read by the compile paths

Difficulty: Medium

A program that shadows a library's name and then defines its own redefines the library's function on the JVM
and both WASM backends. Measured 2026-12-28 (`644ebf384e`):

```lisp
(defpackage :lib (:use :cl) (:export #:area #:twice))
(in-package :lib)
(defun area (r) (* r r))
(defun twice (r) (* 2 (area r)))
(defpackage :app (:use :cl))
(in-package :app)
(shadow '#:area)
(use-package :lib)
(defun area (r) (list :mine r))
(print (list (area 3) (twice 3)))
```

- interpreter, SBCL: `((:MINE 3) 18)`.
- JVM: exit 1, P1 and component: exit 134 (`twice` calls the program's `area`).

`(eq 'area 'lib:area)` is true there, false on the interpreter and SBCL. The same after
`(:use :cl :lib)` and a `shadow` behind it, and in `cl-user`. `defpackage`'s `(:shadow ...)` clause is right.

## Where

`PackageResolver.resolveTopLevelForm` consumes a literal `use-package`, `unuse-package`, `export`, `unexport`,
`import` and `shadowing-import` for the forms that follow. `shadow` stays a call, which records nothing in the
registry the rest is read by (`shadowSymbols` is what the interpreter's native calls).
`UserMacroExpander.isPackageDirective` holds the same list for the macro pass.

## Plan

1. A `tryConsumeShadow` beside `tryConsumeImport`, over `shadowSymbols`; string designators and `#:` symbols
   too; a computed argument stays a call. The directive list of `UserMacroExpander` with it.
2. `ci-spec.yaml`: extend `a-literal-shadowing-import-changes-how-the-next-forms-read` with the program above
   (packages renamed), and `a-cl-user-that-uses-a-package-prints-its-symbols-bare` with a `(shadow 'bar)`.
3. `.kb/packages.md`, the table of the package operators. Workers byte-identical.
