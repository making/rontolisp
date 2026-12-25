# A compiled fill or replace stores a non-character in a string, and a byte position past an int is narrowed or traps

Difficulty: Medium

Measured on 2026-12-25 against SBCL 2.2.9 (wasm is Preview 1), beside the rows where the interpreter
alone was wrong. `id` is the identity function, so nothing folds.

| form | SBCL | interpreter | JVM | wasm |
|---|---|---|---|---|
| `(fill (copy-seq "abc") 1)`; `replace` or `(setf subseq)` of a string from `'(1 2)`, `#(1 2)`, `#*10` | `type-error` at the store, datum the element, `character` | the same | stores it; the next read is a `type-error` without a datum | stores it; the next read traps (exit 134), no condition |
| `(funcall #'ldb (byte 8 4294967296) 5)` | 0 | 5 | 0 | 0 |
| `(mask-field (byte 8 (id 4294967296)) 5)` | 0 | 5 | `simple-error`, "ASH: shift count too large" | traps |
| `(dpb 0 (byte 8 (id 4294967296)) 5)`, `deposit-field` so | 5 | `simple-error`; 0 by `funcall` | `simple-error` | traps |
| `(ldb (byte (id 4294967296) 0) 5)` | 5 | `simple-error`; 0 by `funcall` | `simple-error` | traps |
| `(logbitp -1 0)` (CLHS: a `type-error`; ANSI `logbitp.error.4`) | `type-error`, `unsigned-byte`, for a literal index; else nil | `arithmetic-error`, "Negative bit address" | the same | some bit |
| `(locally (declare (notinline f)) (f 0))` at top level, `f` with a compiler macro | calls `f` | runs the compiler macro | the same | the same |

## Plan

1. **The store.** `map-into` and `(setf char)` check already (`.kb/sequence-op-runtimes.md`), so the
   check exists; the arms of `fill` and `replace` into a character vector have to ask it. A program
   whose source is a string needs none: measure hello-clack and hello-ningle raw and `gzip -9`, and
   keep them where the source is proven a string.
2. **Byte positions.** `Environment` narrows size and position with `(int) asLong(...)` in `ldb`,
   `dpb`, `deposit-field` and `mask-field`: a silently wrong value, the worst of the table. A field past
   the integer's width is its sign, so clamp there as `logbitp` does; what does not fit is the
   `simple-error` the `ash` of the call form signals. On wasm the trap is `_ash`'s allocation guard
   (`.kb/wasm-bignum.md`): decide there, a condition costs every program with a shift bytes.
3. **`logbitp` of a negative index**: a `type-error` on the interpreter and the JVM. On wasm the check
   is bytes in every program holding `_big_logbitp`: measure before.
4. **A top-level `locally`**: its members are taken out as top-level forms before anything asks for the
   declaration (`LispEvaluator.evalAtTopLevel`, `UserMacroExpander`'s splice of a `locally`);
   `LispEvaluator.markNotinlineCalls` on the form before that would do on both paths.

Tests: ci-spec `replace-into-a-list`, `integer-length-and-logbitp` and
`makunbound-and-compiler-macro-function` hold the neighbours.
