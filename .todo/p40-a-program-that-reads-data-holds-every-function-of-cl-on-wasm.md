# A program that reads data holds every function of `cl` on wasm

Difficulty: Medium

A `read` or `read-from-string` makes every name resolvable (`RuntimeNameProducers.anyNameResolvable`), and
`WasmLispCompiler.registryFuncIds` then gives every defun and every injected wrapper a ladder case, also in a
module with no `_lookup` registry. One call through a ladder keeps them all; `mapcar` of a literal `lambda`
is such a call.

P1, raw / `gzip -9`, 2026-12-25. "Cases" is a scratch build whose `registryFuncIds` asks `registryLive &&
anyNameResolvable`; "temporaries" also lets a call of a variable that a built-in's expansion made
(`__pos_item`, `__removeif_pred`, `__map_fn`) arm nothing, which is sound for these literal functions only.
The outputs of the first four are the same in all three.

| program | now | cases | + temporaries |
| --- | ---: | ---: | ---: |
| `read-from-string` alone | 30,657 / 13,602 | the same | the same |
| `(mapcar (lambda (x) (* x 2)) (read-from-string "(1 2 3)"))` | 152,571 / 50,828 | 31,043 / 13,790 | the same |
| `sort`, `reduce :key` and `find-if` of literal functions over a list read | 155,423 / 52,959 | the same | 35,560 / 15,428 |
| `make-package` and `read-from-string` | 205,579 / 78,545 | 84,445 / 43,262 | the same |
| `examples/llm/llm.lisp` | 876,658 / 215,891 | the same | the same |
| `examples/browser/hiragana/infer.lisp`, `--no-wasi` | 296,999 / 89,309 | the same | the same |

What arms the registry in the two examples: `flet` and `labels` functions (most of `llm.lisp`'s sites), a
function parameter of a library function (`linalg:emap`, `search`), the source scan
`LispMacroExpander.usesRuntimeFunctionDesignator`, and in `llm.lisp` `usesRuntimeFunctionBox` and the
`apply` runtime as well.

## Plan

1. No registry, no names: only `valueFuncIds` get a case. A symbol reaches a ladder through `_lookup` alone,
   and a function value is in `valueFuncIds`. `narrowLadders` has the same clause
   (`.kb/optimize-dead-code-elimination.md`, "`anyNameResolvable` without the registry").
2. A variable that holds nothing but functions the compiler built is no designator a symbol arrives at: a
   `let` of a `lambda` or a `#'name` never assigned, an `flet` or `labels` function. The sites are
   `WasmFunctionCallCompiler.compileFuncall`, `WasmDesignatorCall.prepare` and
   `WasmHashTableCompiler.compileMaphash`; the source scan has to agree with them. It serves every program
   with a symbol builder too, not only one that reads.
3. A function parameter needs every call's argument. `ArgumentShapes` declines where a name is resolvable,
   which is so only while the registry is live: the two are settled together or not at all. Measure first.
4. A symbol must still arrive where it can: `(find-if (read-from-string "evenp") l)`, a `labels` function
   handed a symbol, `(funcall (find-symbol name pkg))`. Extend `PackageWalkDesignatorFixture`.

Exit: no module of the size report, the Workers or the ci-spec corpus larger, the answers of the four
backends unchanged, the numbers in `.kb/`.
