# `check-type` and `assert` report the expansion of a macro place or test when compiled

Difficulty: Low

Probed 2026-12-27 against SBCL 2.2.9: the text of the condition. `my-car` and `positive` are `defmacro`s, the wasm
rows are Preview 1 and the component.

| form | SBCL, interpreter | JVM, wasm |
|---|---|---|
| `(check-type (my-car c) symbol)` | `The value of (MY-CAR C) is 1, ...` | `The value of (CAR C) is 1, ...` |
| `(assert (positive n))` | `The assertion (POSITIVE N) failed.` | `The assertion (LET ((V N)) (AND (REALP V) (> V 0))) failed.` |

(SBCL's `assert` goes on with the arguments of the test, `with N = -1`. A symbol macro and a `macrolet` macro report
their expansion on all four backends, `P` and `(Q C)` in SBCL.)

## Where

`LispMacroExpander.expandAssert` and `expandCheckType` print the form they are given, on the compile paths behind
`UserMacroExpander`'s walk, which has expanded the macros in it.

## Plan

1. `assert`: where the walk changed the test (`UserMacroExpander.expandSubforms`, the `assert` arm) and the form has no
   datum, it writes the message of the test as written as the datum, a tilde doubled, as `expandAssert` does.
2. `check-type` has no such operand: the operand the walk leaves for a place (`macro/StoredPlaces`,
   `.kb/user-setf-places.md`) can hold the place as written too.
3. A program with no macro in either stays byte-identical. The others lose bytes where the source is the shorter
   text: record raw and gzip -9 for hello-clack and hello-ningle.
4. Rows in ci-spec `correctable-operators-store-value-restart`.
