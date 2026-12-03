# n66. Compile-path answers the interpreter gets right: the ANSI residue

Difficulty: Low

What is left of the compile-path gap (`.todo/715`, "The compile paths") once the owned causes are
taken out: about 140 tests on wasm, 125 on the JVM, in small families (2026-12-02, suite `ca06bd9`,
a diff of passing names). Each row is a cross-backend divergence; fix it on all four backends, test
first, or decide it and say so in `doc/{en,ja}`. Both = JVM and wasm.

| shape | tests | where |
|---|---:|---|
| `formatter` through `_eval` (`The function FORMATTER is undefined`), `(setf macro-function)`, a gensym-named macro (`macro-function.8`-`.14`, `declaim.11`) | 37 | both |
| `open` `:element-type` other than `character`/`(unsigned-byte 8)` (`(unsigned-byte 1)`, `(signed-byte 1)`, `(unsigned-byte 33)`): not a divergence -- the interpreter, JVM and both wasm targets all refuse it with the same `supports only 'character and '(unsigned-byte 8)` error (probe 2026-12-03); a missing feature, so the item is whether to implement widths | 10 | all |
| printer: `#nr` under `*print-radix*` (`print.vector.random.2`/`.3`, `print.integers.base.various.3`/`.4`), a rank-0 array (`print.array.0.11`/`.12`): probes of the plain cases agree on all four, so the ANSI tests fail for another reason (`randomly-check-readability`, `with-standard-io-syntax` around a read); find it by running the printer chapter (`ansi-test/measure.sh`, `-Drontolisp.ansi.suite`) | ~6 | both |
| streams: `read-sequence.string.12` and `write-sequence.bv.6` (duplicate `:start`/`:end` keywords): probes agree on all four (wasm needs `--dir` for `bv.6`'s `tmp.dat`), so the ANSI tests fail for another reason; find it by running the streams chapter | 2 | both |
| a valid program that ends a wasm run: `*terminal-io*` bound to a two-way stream and written through `t` (14), a broadcast stream under the pretty printer (6), `load` of a string stream (7), `vector-push-extend` of a displaced packed vector (2), `describe` of an instance (1) (`.kb/error-handling.md`, "What still traps in EH mode") | 30 | wasm |
| `compute-applicable-methods` of a generic that has had a run-time method (`add-method`, then `remove-method`) answers nil, where the interpreter answers its `defmethod` methods (2026-12-03, found under `.todo/n65`; `.kb/clos.md`, "The generic-function protocol") | -- | both |
| packages (2026-12-03, after `.todo/n64`): `export` of a symbol not accessible in a read/compile-time package answers `t` (`export.4`; the interpreter: `package-error`), the use-conflict check of `export.5`, `unexport` of a symbol not accessible in a runtime package (`unexport.5`), `unintern`'s name-conflict check (`unintern.8`, interpreter-only, `.kb/packages.md`); `with-package-iterator` over `cl-user` disagrees with `find-symbol`'s status (`.2`-`.4`) and does not refuse an empty symbol-type list (`.11`); `do-all-symbols.4`, `find-symbol.5`, `find-symbol.order.1` | 11 | both |

Reproduced 2026-12-03 for the packages row: with `defpackage`d packages, `(export 'xb::bar "XA")`, the use-conflict `export` and `(unexport 'xb::bar "XA")` answer `t` on the JVM and both wasm targets, `package-error` on the interpreter (the compile paths consume a literal `export` at resolution time, `tryConsumeExport`, with no accessibility or conflict check).

Decided, not gaps: `*load-pathname*`/`*load-truename*` hold the entry file in a compiled program, as a file run by the interpreter does (`load-pathname.1`/`load-truename.1` assume a non-loading run; the suite's own drivers remove them when `*load-pathname*` is set; `.kb/read-load-streams.md`, "Load-context variables"); `most-positive-fixnum` is `2^30-1` on wasm (`.kb/read-time-constants.md`; `incf.9`,
`logandc2.3`, `function.17`, `ecase.8`, `subtypep.fixnum.integer`); a wrong-type or erroneous call
that traps on wasm is `.todo/n40`.
