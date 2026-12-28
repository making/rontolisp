# `_eval` keeps the table of macros where nothing evaluates a form

Difficulty: Medium

`WasmTreeShakerTest#aNameOnlyAFunctionNothingReachesSpellsHasNoCaseAndNoRow` fails on `(eval (read))` (1,986 functions
expected, 1,987 found) since `_eval` calls `%eval-dotted` by its function index (`WasmEvalRuntimeBuilder.emitDottedReturn`).
`_eval` outlives what evaluates a form, and the direct call keeps the expansion of macros and every row with it. The other
entries are called through the registry (`EvalMacroRows.ENTRIES`, `emitCallRegistered`), which drops them with the last
function that can hand it a name; the JVM calls `%eval-dotted` so too.

`(defun nobody (x) (eval (read))) (defun h (x) x (* x 10)) (print (funcall (car (list 'h)) 3))`, raw / `gzip -9`,
2026-12-28:

| | `--optimize` | `--optimize=size` |
| --- | ---: | ---: |
| now | 688,501 / 238,299 | 348,001 / 183,175 |
| `%eval-dotted` through the registry | 228,062 / 111,937 | 154,656 / 93,183 |
| the program without NOBODY | 1,038 / 691 | 997 / 671 |

Through the registry the test passes and the ci-spec programs that differ print the same, one of them 691,426 -> 229,531 B,
but 12 of the 105 tried that evaluate, read or load are 3 to 30 B larger: `(print (eval (read)))` 688,263 -> 688,288, at
size 347,889 -> 347,914. Not taken for that.

## Plan

1. Call it through the registry: `EvalHooks.dotted` says whether the module carries it, its name is among the offsets, and
   `emitCallRegistered` hands it the form and the environment.
2. Win the 3 to 30 B back. Candidates: no `_eval` of the answer where no macro can take a form (`%eval-dotted` only signals
   there); a branch past the arms to the call of `%eval-expansion`, which then answers a dotted form.
3. The 227 KB left for a function nothing calls: find what reaches `_eval` there (not the mirrored store of a global, the
   program has none) and what the rest is. `WasmLispCompiler.narrowLadders` knows which producers of a name are kept; where
   none is, `_eval` evaluates nothing.
