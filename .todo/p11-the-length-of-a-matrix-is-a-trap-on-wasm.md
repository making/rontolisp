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

Done 2026-12-24, all four backends -- `length` (wasm `_seq_len` rank arms, JVM
`_length`/`_fvLength`/`_qmLength`, interpreter) signals `LENGTH: ... SEQUENCE`; `subseq`'s shared
dispatch tests `(and (%arrayp x) (eq (array-rank x) 1))` so `subseq`/`copy-seq` signal `SUBSEQ`;
`write-sequence` runs `%check-sequence` under `WRITE-SEQUENCE` in its array arm after
`%write-sequence-packed` declines and in `%gray-write-sequence-dispatch`'s instance-target branch;
`WRITE-SEQUENCE` is in `OperandTypes.SEQUENCE_OPERATORS`. ci-spec
`sequence-and-accessor-operators-name-their-wrong-type-argument` extended.
`LispEvaluatorTest`, `JvmLispCompilerTest`, `WasmLispCompilerIntegrationTest`
(`...#sequenceAndAccessorOperatorsNameTheirWrongTypeArgument`), `WasmLispCompilerTest`, `LispFormatterTest`,
`DocExamplesTest`, `PathCitationTest`, `PackageCycleTest`, `SequenceIoNarrowingTest` pass.
Full native `CiSpecE2eTest` passes twice, 13,129 tests, 0 failures: at 0d9adeb4b (2026-12-24
07:44-08:16 JST) and at the merged tree with the gate fix (08:54-09:30 JST).

The gates skip quoted data (2026-12-24): `mayCreateInstance` and `mayCreateCondition` read the datum
of `quote` as code, so `(quote write-sequence)` counted as a call and `(print 'signal)`,
`(print 'handler-case)`, `(print 'read-char)` routed the report machinery (2,188 -> 1,607,
2,218 -> 1,637, 2,243 -> 1,610 B raw; 1,188 -> 893, 1,206 -> 916, 1,212 -> 898 gz). Pin:
`LispMacroExpanderTest#quotedOperatorNamesAreDataNotCallsForTheGate`. A folded instance literal
inside quoted data still counts. The broadcast-stream write-sequence probe is unchanged by this
(47,120 raw, 34,709 at `--optimize=size`): its growth is the write-sequence array-branch check at
its three sites, and a quoted spelling of a reference-gated operator (`'write-sequence`) still arms
its wrapper. Corpus wasm after the fix: P1 12,232,933 (-32 B vs pre-fix), size 3,918,113,
component size 4,175,754.

Size 666f213af -> 0d9adeb4b, raw / gzip -9 -n, measured 2026-12-24:
- size-report programs: hello_world/pi_approx/dom_reactor `--optimize`/`size`/component/nogc
  identical; `--optimize=off` +276 raw (+214/202/170 gz: the prelude's write-sequence function
  carries the new check in the unshaken module). zlib: `--optimize` +277/+62, size +82/+43,
  component +88/+44, off +377/-61 -- the write-sequence array-branch `%check-sequence` block
  (+266 B in the program body at P1, +63 at size) and the `_seq_len` rank-2 arm (+8).
- size-report Workers: hello identical; hello-clack -4,887/-1,481; httpbin -921/-252; httpbin
  component -912/-146; dog-fetcher -5,032/-1,591; btc-ticker -4,735/-929.
- Java example Workers: hello-java identical (component too); java-http-server -1,003/+641;
  hello-servlet -1,064/+421; hello-mvcfn (lite) -1,138/+99; hello-session -1,072/-76.
- Spring Workers: hello-mvcfn-spring -7,955/+39; rest-controller -20,314/-1,607.
- ci-spec corpus: P1 -6,819/+17; P1 size -8,307/-4,599; component -6,847/-542; component size
  -6,676/-1,735.
The gzip gains on some rows are table-driven dispatches relocating bytes (`.kb/size-measurement.md`).

Remaining (not measured, 2026-12-24): the Spring Boot Worker of `examples/java/spring-boot-webmvc`
(its Maven build needs this checkout's plugin and modules installed; the `~/.m2` snapshot is stale
and must not be modified) and the rest of the Java example list beyond the five Worker rows above.
The numbers are at 0d9adeb4b, before the p08 merge (a0b772974) entered the branch.
