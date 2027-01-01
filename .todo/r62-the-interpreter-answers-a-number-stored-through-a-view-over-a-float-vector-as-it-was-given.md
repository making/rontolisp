# The interpreter: a number stored through a view over a float vector answers as it was given

Difficulty: Low

`(setf (aref w i) x)`, `w` displaced to a `double-float` or `single-float` vector; measured 2027-01-01:

| `x` | the interpreter | the JVM, wasm |
|---|---|---|
| `1`, `1/3`, `(expt 10 20)` | the store answers `x` itself; the element read back is the float | answers the float |
| `a`, `#\a`, `nil` | `program-error`, `%aset: a packed float array stores reals, got A` (`LispArray`) | `type-error`, `(SETF AREF): The value A is not of type REAL` (wasm: `The value A is not of type NUMBER`) |

Into the vector itself every backend answers the float and signals the `type-error`, as the JVM does through a view.
Compiled programs agree with each other but for wasm's message. Rows for
`ArefRankAndSubscriptChecksFixture` and its mirror in `ci-spec.yaml`;
`bench/stores.lisp` among the artefacts of spring-di holds the whole table (16 representations).
