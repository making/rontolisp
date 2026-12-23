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

Partial 2026-12-24: implemented on all four backends -- `length` (wasm `_seq_len` rank arms,
JVM `_length`/`_fvLength`/`_qmLength`, interpreter) signals `LENGTH: ... SEQUENCE`; `subseq`'s
shared dispatch tests `(and (%arrayp x) (eq (array-rank x) 1))` so `subseq`/`copy-seq` signal
`SUBSEQ`; `write-sequence` runs `%check-sequence` under `WRITE-SEQUENCE` in its array arm after
`%write-sequence-packed` declines and in `%gray-write-sequence-dispatch`'s instance-target branch;
`WRITE-SEQUENCE` is in `OperandTypes.SEQUENCE_OPERATORS`. ci-spec
`sequence-and-accessor-operators-name-their-wrong-type-argument` extended (rows use
`*standard-output*`; a global broadcast stream made the packed-buffer case route the Gray helper).
Unit tests pass: `LispEvaluatorTest`, `JvmLispCompilerTest`, `WasmLispCompilerIntegrationTest`
(P1 + component) `...#sequenceAndAccessorOperatorsNameTheirWrongTypeArgument`,
`WasmLispCompilerTest#aLengthSiteDoesNotCarryItsOwnCopyOfTheSharedDispatch`, `LispFormatterTest`,
`DocExamplesTest` (4731), `PathCitationTest`, `PackageCycleTest`, `SequenceIoNarrowingTest`,
sequence bounds tests. Size (base 666f213af): hello_world/pi_approx/hello-java identical;
zlib P1 +347 B (+84 gz), component +369 (+106), `--optimize=size` +85 (+35); EH length probe
+517 (+299 gz); broadcast-stream write-sequence probe grows from the condition-gate false
positive (`(quote write-sequence)` counts as a call in `constructsInstance`), not fixed.

Remaining: after-fix full native `CiSpecE2eTest` run did not finish within the 3 h limit (the
pre-fix run failed the extended case on interpreter/JVM and trapped on both wasm legs; the
after-fix manual corpus wasm run was interrupted before reaching it by the packed-buffer case,
which the `*standard-output*` row above should restore). Build native and run CiSpecE2eTest.
