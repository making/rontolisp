# `map` to a computed type name calls an undefined `%typep-runtime` on the compile paths

Difficulty: Medium

Probed 2026-12-24 on `ff642a00b`, each program alone, `octets` a
`(deftype octets () '(vector (unsigned-byte 8)))` and `ty` `(car (list 'octets))`:

| form | interpreter | JVM, P1, component |
| --- | --- | --- |
| `(map ty #'1+ '(1 2 3))` | `#(2 3 4)` | `undefined-function` of `%TYPEP-RUNTIME` |
| `(coerce '(1 2 3) ty)`, `(concatenate ty '(1) '(2 3))`, `(merge ty (list 1 3) (list 2) #'<)` | the vector | the same |

A `(typep x y)` of a computed `y` anywhere in the program makes the first row agree. `vector`,
`(vector fixnum)` and `bit-vector` in the place of `octets` answer on all four, but the compile warns
`the function %TYPEP-RUNTIME is undefined; compiled as a call-time error` for them too: ci-spec
`mito-core-enablement-language-group`, compiled alone, does.

Beside it, on the interpreter and the compile paths alike: `(make-sequence ty 3)` signals `unsupported
result type OCTETS`.

Cause: a `map` with a computed result type ends in the computed `coerce`, whose fall-through arm is a
computed `typep` (`.kb/seq-conversion-runtime.md`, "The computed-coerce fall-through is a `typep`").
`LispMacroExpander.needsRuntimeTypep` scans the source program and counts a computed `coerce` and a
computed `typep`, not the `map`.

Plan:

1. The first row into the ci-spec case above, with a `deftype` of its own.
2. `containsRuntimeTypep` counts a `map` whose type is computed.
3. Size: the defun and its table come into every program with such a `map`. Measure the Lisp Workers and
   the case above; where a program defines no class, structure or `deftype`, see whether the arm is worth
   more than the `type-error` it ends in.

Exit: the first row answers on the four backends, no warning from the case compiled alone.
