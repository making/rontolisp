# gentemp without a package never returns on the compile paths

Difficulty: Low

`(print (gentemp))` prints `T1` on the interpreter and never returns on the JVM and wasm
(killed after 20 s, measured 2026-12-06); `(gentemp "CI-GT-" :keyword)` works (ci-spec).
The prelude's `gentemp` loops until `find-symbol` answers nil. On the JVM,
`(find-symbol "ZZQ1" :cl-user)` answers `ZZQ1 :INTERNAL` for a name nothing interned
(interpreter: `NIL NIL`), so the loop never ends.

## Plan

- Fix the compile paths' `find-symbol` on `cl-user` for a name nothing interned, on every
  backend; a ci-spec case printing `(symbol-package (gentemp))` and the `find-symbol` answer.
