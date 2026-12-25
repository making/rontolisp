# A malformed `in-package` or `defpackage` handed to `eval` answers per backend

Difficulty: Low

Measured 2026-12-25, each form in `(eval '...)` under a `handler-case`; the JVM and both wasm backends agree.

| form | interpreter | compiled | SBCL 2.2.9 |
|---|---|---|---|
| `(in-package)` | `package-error`, `NIL` | `package-error`, `"NIL"` | `error` |
| `(in-package :cl-user :cl)` | `package-error`, `NIL` | `:CL-USER` | `error` |
| `(in-package . :cl-user)` | `package-error`, `NIL` | `type-error` | `error` |
| `(defpackage "A" (:use . :cl))`, `(:export "A" . "B")`, `(:nicknames "B" . "C")`, `(defpackage "A" . :use)` | the package | `type-error` of the tail | `type-error` of the tail |
| `(defpackage "A" (:import-from))` | `package-error`, `NIL` | the package | `package-error`, `"NIL"` |
| `(defpackage)` | `package-error`, `NIL` | `:NIL` | `error` |

## Plan

1. A wrong number of arguments is the `program-error` other macros answer (CLHS 3.5.1.2): the interpreter's
   `PackageResolver`, `%eval-row-in-package` of `macro/eval-macros.lisp`, `%defpackage-run`.
2. Interpreter: `validateDefpackageShape` refuses a dotted clause or option list with the value that ends it.
   `LispPackageException.noDesignator` carries a value that names nothing; the expected type here is `LIST`.
3. Rows in ci-spec `a-package-directive-below-the-top-level-or-handed-to-eval`, failing first. Measure a program
   of one evaluated `defpackage` (387,506 / 123,621 B, `.kb/packages.md`).
