# The interpreter lets a package's own internal name replace the implementation's

Difficulty: Medium

A package of the program's own that defines a `cl` implementation-internal name
(`PackageRegistry.CL_INTERNALS`) gets its own symbol on the compile paths
(`PackageResolver.definedClInternals`, which looks ahead over the whole program). The
interpreter reads a form at a time, resolves the name to `cl`'s, and the definition replaces
the global. 174 of the 364 internals are defined by spliced Lisp, so the interpreter's own
library then calls the program's definition (`.kb/packages.md`, "A package defining a name of
`cl`'s implementation"). Measured 2026-12-06, package `p` using `cl`:

- `(defun %string-compare (a b c d e f g) (list :mine a))`, then `(string< "abc" "abd")`:
  interpreter `<: The value :MINE is not of type REAL`; JVM, wasm, component `2`.
- `(defun %string (x) "MINE")`, then `(gentemp "ZZ")`: the interpreter's name starts `MI`.
- `(rontolisp:wasm-import '%string :from "rontolisp:memory" :as "string" ...)`, then
  `(string< 'abc 'abd)`: interpreter `%STRING is a host function declared by
  RONTOLISP:WASM-IMPORT`; JVM `2`.

## Plan

- Give the interpreter the look-ahead: the entry source and each `load`ed file are read whole
  before they run where the readtable allows (`evalSource`, `loadForms`), and their top-level
  definitions of internals seed the resolver the way `resolveProgram` does. Measure the cost
  of the extra read on a large program first; decide what a file whose read depends on its
  own forms (a readtable change) gets.
- Pin it with the ci-spec case `a-package-defining-an-implementation-internal-name-keeps-its-own-function`
  extended by a standard operator written over the defined name (`string<` over
  `%string-compare`).
