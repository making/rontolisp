# A dead evaluator keeps every built-in beside a printed array, or where the program spells `load`

Difficulty: Medium

On wasm the rows of the names nothing spells live while a kept function makes such names
(`.kb/optimize-dead-code-elimination.md`, "A name made of data lives while a kept function makes it"). Two
programs keep them though the function that evaluates is dead. Raw / `gzip -9`, 2026-12-27:

| program | with the dead function | without it |
|---|---|---|
| `--no-wasi --optimize=size`: a dead function that `read`s a form and `eval`s it, a vector pushed and printed | 345,332 / 181,326 | 5,149 / 2,714 |
| Preview 1: a dead `(load x)`, one `funcall` | 689,759 / 238,615 | 1,771 / 1,116 (`(eval x)` in its place) |
| the same at `--optimize=size` | 348,423 / 183,185 | 1,589 / 1,085 |

1. **The printer calls a walk's decoder.** `%standard-name-p`, what the printer asks of a `cl-user` symbol, is
   `(consp (%baked-access :cl name))`, which reads the table through `%baked-table` and `%split-packed`; and the
   spellings a package walk hands out are credited to `%split-packed` (`WasmValueMakers.noteWalked`, from
   `WasmLispCompiler`). So every name of the walked packages, `eval` among them, counts as made by a function the
   printer keeps. `%standard-name-p` hands no symbol out: the credit belongs to the callers that intern what they
   decode (`%do-symbols-list`, `%baked-symbols`, `package-shadowing-symbols`, `%package-iterator-entries`; look for
   others). One missed is a name a walk hands out that calls nothing.
2. **A program that spells `load` takes `#'name` of every wrapper at its top level** (`#'acos` .. `#'compile` ..), so
   `_start` makes the values whether or not the `load` is reached. Make them where `load` runs, or credit them to it.

## Plan

1. Extend `WasmTreeShakerTest#aNameOnlyAFunctionNothingReachesSpellsHasNoCaseAndNoRow` with both programs.
2. Find which program of ours gains first (hello-ningle keeps its evaluator whatever is done here: yason reads
   numbers with `read-from-string`). Each lever alone, measured on it, on hello-clack, hello-tiny-routes,
   httpbin-clack and hello-ningle, and on the ci-spec cases as one program: no module grows.
3. The answers of the package walks and of a loaded file on all four backends (`PackageWalkDesignatorFixture`,
   `loadDefunAndUseViaEval`).
