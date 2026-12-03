# n66. Compile-path answers the interpreter gets right: the ANSI residue

Difficulty: Low

What is left of the compile-path gap (`.todo/715`, "The compile paths") once the owned causes are
taken out: about 140 tests on wasm, 125 on the JVM, in small families (2026-12-02, suite `ca06bd9`,
a diff of passing names). Each row is a cross-backend divergence; fix it on all four backends, test
first, or decide it and say so in `doc/{en,ja}`. Both = JVM and wasm.

| shape | tests | where |
|---|---:|---|
| keyword arguments evaluated out of order (`make-array.order.1`/`.2`, `getf.order.1`/`.2`, `fill.order.3`, `replace.order.3`, `logbitp.order.1`, `constantp.order.2`): `.kb/argument-evaluation-order.md` says left to right | 8 | both |
| a `defvar`/`defparameter` below the top level that has not run reads NIL (`(when nil (defparameter *c* 1))` then `*c*`; `(handler-case (defparameter *a* (error "boom")) (error () nil))` then `*a*`); the interpreter and SBCL 2.2.9 signal `unbound-variable` | -- | both |
| `formatter` through `_eval` (`The function FORMATTER is undefined`), `(setf macro-function)`, a gensym-named macro (`macro-function.8`-`.14`, `declaim.11`) | 37 | both |
| `defsetf`/`define-setf-expander` in a test body: the setf function is undefined | 8 | both |
| `open` `:element-type` other than `character`/`(unsigned-byte 8)` (`(unsigned-byte 1)`, `(signed-byte 1)`, `(unsigned-byte 33)`) | 10 | both |
| `adjust-array` of a vector with no fill pointer asks for one (`adjust-array.6` and its bit-vector variants) | 4 | both |
| `funcall` with more than 10 arguments ("not supported on the WASM backends", `flet.19`/`.26`-`.32`, `labels.19`) | 6 | wasm |
| `setf` of a symbol macro (`setf-symbol-macro.1`-`.3`), `psetq.4`/`psetf.4`, `define-setf-expander.1` | 6 | both |
| printer: a package prefix printed for an accessible symbol (`print.symbol.prefix.5`-`.7`), `#nr` under `*print-radix*` (`print.vector.random.2`/`.3`, `print.integers.base.various.3`/`.4`), a rank-0 array (`print.array.0.11`/`.12`), `pprint-indent.2`/`.7`/`.8` (JVM: a type error, wasm: a trap) | ~14 | both |
| streams: `read-sequence`/`write-sequence` of a string with bounds (`.string.12`), `stream-error-stream.1`, `write-sequence.bv.6` | 4 | both |
| `*load-pathname*`/`*load-truename*` answer the source path in a compiled program (CLHS: NIL when not loading) | 2 | both |
| `REGRESSION-TEST::MY-AREF is undefined` (`copy-seq.18`, `subseq-vector.7`-`.10`): the shim defines `my-aref` in `cl-user`; find why only the compiled run reaches it | 5 | both |
| a valid program that ends a wasm run: `*terminal-io*` bound to a two-way stream and written through `t` (14), a broadcast stream under the pretty printer (6), `load` of a string stream (7), `vector-push-extend` of a displaced packed vector (2), `describe` of an instance (1) (`.kb/error-handling.md`, "What still traps in EH mode") | 30 | wasm |
| `compute-applicable-methods` of a generic that has had a run-time method (`add-method`, then `remove-method`) answers nil, where the interpreter answers its `defmethod` methods (2026-12-03, found under `.todo/n65`; `.kb/clos.md`, "The generic-function protocol") | -- | both |
| packages (2026-12-03, after `.todo/n64`): `export` of a symbol not accessible in a read/compile-time package answers `t` (`export.4`; the interpreter: `package-error`), the use-conflict check of `export.5`, `unexport` of a symbol not accessible in a runtime package (`unexport.5`), `unintern`'s name-conflict check (`unintern.8`, interpreter-only, `.kb/packages.md`); `with-package-iterator` over `cl-user` disagrees with `find-symbol`'s status (`.2`-`.4`) and does not refuse an empty symbol-type list (`.11`); `do-all-symbols.4`, `find-symbol.5`, `find-symbol.order.1` | 11 | both |

Decided, not gaps: `most-positive-fixnum` is `2^30-1` on wasm (`.kb/read-time-constants.md`; `incf.9`,
`logandc2.3`, `function.17`, `ecase.8`, `subtypep.fixnum.integer`); a wrong-type or erroneous call
that traps on wasm is `.todo/n40`.
