# An evaluated cons-place store grew the full `eval` module by its rows

Difficulty: Low

A compiled `eval` of `(setf (car x) v)` and its family now signals as the interpreter does: `_store` has no arm for these
places, and their macro table rows answer `(rplaca target 'value)` (`.kb/eval-runtime.md`, "A cons place in an evaluated
`setf` signals as the interpreter does"). Wasm raw / gzip -9, 2026-12-29:

| program | before | after |
| --- | --- | --- |
| `(print (eval (read)))` | 678,666 / 235,379 | 680,176 / 235,910 |
| the same, `--optimize=size` | 337,076 / 179,002 | 337,406 / 179,292 |
| `hello-ningle` | 533,400 / 266,909 | 532,981 / 266,679 |

The other way, a check of the target at the exit of `_store` that stores in a cons (`WasmEvalRuntimeBuilder.buildStoreBody`)
and in the walk (`emitWalkCdrs`), was not measured.

## Plan

1. Build the check-in-`_store` variant on the ci-spec case `eval-store-in-a-cons-place-signals-what-it-walks`.
2. Measure both on the three programs above and the ci-spec cases that evaluate; keep the smaller in raw. If the rows stay,
   record the numbers in `.kb/eval-runtime.md` and close this item.
