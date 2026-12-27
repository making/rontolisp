# A dead definition of the program's own, of a shim or of a front end's splice is a root of the library pruner

Difficulty: High

`LibraryDefunPruner` drops the unreachable definitions of the bundled libraries and of a third-party
system. The rest are roots, whatever reaches them: the program's own (a `load`ed file's too), a built-in
system's shim (`Provenance.isPrunableSystem` excludes it), and what a pre-pass splices without a
`%begin-system` bracket (the Gray streams, the pretty printer, `asdf.lisp`'s classes and methods, the
HTTP server's helpers). The wasm shaker drops their functions later, but the gates between have read
them by then.

Measured 2026-12-27 with a scratch copy whose `isPrunableSystem` answers true for every form, raw /
`gzip -9`:

| program | now | every definition a candidate |
|---|---|---|
| hello-clack | 229,328 / 124,363 | 174,406 / 98,609 |
| hello-tiny-routes | 240,664 / 130,234 | 182,353 / 103,678 |
| httpbin-clack | 235,545 / 127,034 | 179,560 / 101,554 |
| hello-ningle | 707,076 / 346,382 | 636,459 / 313,161 |
| httpbin | 73,539 / 38,318 | 72,958 / 37,958 |
| `browser/hiragana` infer | 144,166 / 56,834 | 132,667 / 50,881 |
| `browser/hiragana` recognize | 131,885 / 51,963 | 120,283 / 46,478 |
| `deep-learning-from-scratch` ch05 train-neuralnet | 131,392 / 48,152 | 109,184 / 41,582 |
| ch06 optimizer-compare-naive | 59,857 / 22,676 | 51,225 / 20,999 |
| ch06 batch-norm-gradient-check | 103,284 / 37,102 | 86,759 / 32,729 |
| ch07 gradient-check | 124,434 / 46,061 | 95,716 / 34,777 |
| ch08 train-deepnet | 168,935 / 57,110 | 144,040 / 52,469 |
| `llm/llm` | 447,562 / 148,028 | 447,577 / 148,051 |
| `java/spring-di`, `--optimize=size` | 1,034,686 / 625,660 | **1,051,676 / 631,914** |

`life`, `minesweeper-wasm` and three of ch04 are the same bytes. Of hello-clack's 283 dropped forms none is
the program's own: 107 are the ASDF runtime's, 65 the Gray streams', 46 the `bordeaux-threads` shim's, 21 the
pretty printer's, 17 the HTTP server's, 16 uiop's, 11 other shims'.

Seen to answer the same: five requests to hello-clack and to hello-ningle under node, and ch03
activation-functions, ch05 buy-apple, ch06 optimizer-compare-naive and ch07 gradient-check on Preview 1.
Nothing else was run, and no other backend.

## What the experiment gets wrong

- `java/spring-di` grows, its functions from 763,944 to 777,421 B, though 302 defuns and 11 defvars nothing
  reaches go. The readable printer comes in (`FUNC_PRINT_VAL` 2,793 B, `FUNC_PRINC_VAL` +2,212, `%pos-walk`
  1,202, `FUNC_SYM_ESC_GC` 703) and `%print-object-str` goes. What opens it is not found.
- hello-ningle warns that `uiop:call-with-temporary-file` is undefined: smart-buffer's `with-temporary-file`
  expands into the call after the pass, an edge the scan cannot see. Every built-in macro and synthesized
  call that names a shim's or a splice's definition needs one (`SYNTHESIZED_ENTRIES`,
  `usocketExpansionCalls`).
- `(defun hello () ...) (funcall (intern (string-upcase (read-line))))` calls `hello` today on Preview 1 and is
  `The function HELLO is undefined` there: the third-party rules let a computed name reach nothing. The
  program's own need rules of their own (all of them roots where a live form makes such names), or stay.

## The dead evaluator

The pass runs after `EvalReferences.process` (`CompileFrontend`), so it gives next to nothing to a program
whose dead function evaluates (`.kb/optimize-dead-code-elimination.md`, "A name made of data lives while a kept
function makes it"): 154,672 / 93,159 -> 154,608 / 93,070 for the dead `read` + `eval` beside a printed
vector, where 5,149 / 2,714 would do. With a dead `(load x)` it prunes nothing at all (the bail on a
run-time `load`): 229,704 / 112,751 either way, where 1,771 / 1,116 would do.

## Plan

1. Three levers, each alone: the bracketless splices (give them provenance first, so they can be told from the
   program's own), the shims, the program's own. `LibraryDefunPrunerTest` first, with one program for each.
2. The edges of the expansions and synthesized calls that name a candidate. No new warning on any
   example.
3. Find what opens the readable printer in `java/spring-di`. The table above, the other Java examples and the
   ci-spec cases as one program, raw and `gzip -9`: no module grows.
4. The program's own: decide what a computed name may still reach, and say it in `doc/` if it changes.
5. Reachability ahead of `EvalReferences.process` for a dead evaluator, if 1 to 4 leave it worth it.
6. The answers on all four backends: the ci-spec cases of the areas touched, through the native binary.
