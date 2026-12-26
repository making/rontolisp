# A compiled `vector-push` and `make-string` take a non-character for a string

Difficulty: Medium

`fill`, `replace` and `(setf subseq)` refuse an element that is no character
(`.kb/sequence-op-runtimes.md`, "An element a string cannot hold"). 2026-12-26: every backend now
refuses the stores below too, with the datum and the operator's name, pinned by ci-spec
`string-stores-and-row-major-subscripts-name-the-operator` (one row per form, plus the state of the
vector a refused store met).

| form | SBCL and the interpreter, and now JVM / wasm / component |
|---|---|
| `(vector-push 1 s)`, `(vector-push-extend 1 s)`, also where the vector grows | type-error, datum 1, `character`, named `VECTOR-PUSH` / `VECTOR-PUSH-EXTEND`, the vector unchanged (a full `vector-push` answers nil without the check) |
| `(make-string 2 :initial-element 1)` | the same, named `MAKE-ARRAY` (make-string lowers to it) |
| `(make-array 2 :element-type 'character :initial-element 1)` | the same, named `MAKE-ARRAY` |
| `(adjust-array s 4 :initial-element 1)` | the same, named `ADJUST-ARRAY` |
| `(make-array 2 :element-type 'character :initial-contents '(1 2))` | the same, named `MAKE-ARRAY` |

A rank-0 or rank-2+ character array is an ordinary general array and takes any element: the check
applies to a rank-1 target only (compile-time rank through
`LispMacroExpander.rankOneDimensionSpec`; wasm checks `dimsArr.length == 1` for a runtime dims value).

## Remaining: sizes must not grow

Measured 2026-12-26 in this worktree at `--optimize=size`, raw / `gzip -9`: hello-clack
346552 / 174773 -> 346713 / 174857 (+161 / +84), hello-ningle 725844 / 348323 -> 726198 / 348548
(+354 / +225), httpbin 74096 / 38313 -> 74096 / 38313, spring-di 1052124 / 625376 -> 1052189 /
625466 (+65 / +90). Bring hello-clack, hello-ningle and spring-di back to their baselines without
weakening the checks.

- Premise overturned: wasm `vector-push` / `vector-push-extend` are inline per site, not runtime
  helpers (JVM has `_vectorPush` / `_vectorPushExtend`, and `_charVecMake` carries the
  constructor's check). The wasm check is inline at every site (~24 B) and grows the
  prelude helpers `%MAKE-ARRAY-ET-FP` and the `#'adjust-array` wrapper too.
- Candidates: a shared wasm runtime helper for the check (a new fixed `FUNC_*` stub must not grow
  httpbin), moving the wasm vector-push slow path into a runtime helper, or restoring
  `%seq-to-fresh-string` sharing in `lowerCharacterInitialContentsMakeArray` (it now inlines
  `stringOfList`).
