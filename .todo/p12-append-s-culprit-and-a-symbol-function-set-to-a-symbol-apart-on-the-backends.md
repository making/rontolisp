# `append`'s culprit and a function cell set to a symbol: the interpreter and wasm apart

Difficulty: Low

Found 2026-12-23 while reworking the dispatchers' arity reports; both predate that work.

1. `append` given more than one argument that is not a list: the error names a different
   argument on the interpreter than on wasm.
2. After `(setf (symbol-function 'foo) 'bar)`, a call `(foo 1)` is an error on the
   interpreter, and on wasm answers `(:BAR 1)`.

Plan:

1. Run both on the four backends and on SBCL-free ground: CLHS for what is required (`append`'s
   type error; `(setf symbol-function)` with a non-function value), and pin the answer the
   project chooses in a `ci-spec.yaml` case (an existing case extended first), failing first.
2. Make the backends agree; no module that does not use these grows.

## Exit

The four backends give the same answer to both, pinned.
