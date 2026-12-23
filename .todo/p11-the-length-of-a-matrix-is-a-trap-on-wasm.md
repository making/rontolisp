# The `length` of a matrix is a trap on wasm

Difficulty: Low

Measured 2026-12-24, `(handler-case <form> (error (e) ...))` with `m` from `(make-array '(2 2))`:
`(length m)`, `(subseq m 0)`, `(copy-seq m)`, `(loop for x across m ...)` and `(write-sequence m o)`
end the program with ``wasm `unreachable` instruction executed`` on wasm. The interpreter and the JVM
signal. The other sequence functions (`elt`, `reverse`, `position`, `reduce`, `map`, `coerce`,
`concatenate`, `sort`, `search`, ...) signal `<NAME>: The value #2A((0 0) (0 0)) is not of type
SEQUENCE` on all three.

`length` of a value that is no array signals there (`.kb/error-handling.md`, "A wrong-type argument
names its operator"): the matrix is the arm left out. The three also word it three ways: `LENGTH:
argument is not a sequence (rank-2 array)`, `length: argument is not a sequence (multidimensional
array)`, and the interpreter's `subseq` as the others do.

Exit: the five forms signal `The value ... is not of type SEQUENCE` on the four backends, in a ci-spec
case that has such errors already.
