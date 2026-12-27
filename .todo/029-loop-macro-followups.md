# `loop`: what is left

Difficulty: Low

One shared expansion, `LispMacroExpander.LoopExpander`, serves every backend
(`.kb/loop-iteration-heads.md`, `.kb/do-return-block.md`; behavior in
`doc/{en,ja}/reference/macros/loop.md`). ANSI `iteration` chapter, 2026-12-27 after the fixes
(suite `ca06bd9`): 806 / 843 on the interpreter (was 788 on 2026-12-25), 800 on wasm (was 783).
Probed against SBCL 2.2.9.

## Done 2026-12-27

- `append`/`nconc` dotted last: a loop writing a dotted literal or a `cons`/`list*`
  value grows its implicit list accumulator forward through `nconc` (SBCL: last
  dotted tail kept, an earlier dotted value's tail dropped by the next `nconc`,
  `append` copies and `nconc` shares, mixed `collect` stays in order). A dotted
  list passed in from outside the loop through a variable still uses the reverse
  accumulator and loses its tail. Pins: ci-spec `loop-accumulators`,
  `eval-runs-the-keyword-clauses-of-loop`, `LispEvaluatorTest#evalLoopAccumulators`.
- Type zero: `with` with no init (or literal `= nil`) and `sum`/`count`
  accumulators pick the type's zero (`0`, `0.0`, `""`, `#()`, `#*`, `#\x`; other
  types `nil`; a destructuring type spec mirrors the pattern). Pins: ci-spec
  `loop-macro-type-spec`, `eval-runs-the-keyword-clauses-of-loop`,
  `LispEvaluatorTest#evalLoopTypeSpec`.
- `it` after the first conditional clause: only the first `return`/accumulation
  clause after `when`/`if`/`unless` is anaphoric; `and`-joined later clauses and
  `else` see the lexical variable. Pins: ci-spec
  `loop-anaphoric-it-outside-cl-user`, `eval-runs-the-keyword-clauses-of-loop`,
  `LispEvaluatorTest#evalLoopAnaphoricIt`.
- Size (same worktree, `--optimize=size`; gated so loops without a dotted source
  are byte-identical): hello-clack 229,317 / 124,356 (raw / gzip -9), hello-ningle
  707,037 / 346,355, httpbin Worker 73,504 / 38,303, spring-di 1,034,656 /
  625,655, unchanged by the change.

## Refusals (a `program-error`, at expansion)

- A variable bound twice, by `for`, `with` or `into`, and inside one destructuring pattern:
  `loop.2.14`/`.15`, `.3.14`/`.15`, `.4.6`-`.8`, `.5.error.1`-`.4`, `.6.error.1`-`.5`, `.8.error.1`/`.2`,
  `.9.10`/`.11`/`.27`/`.28`/`.37`/`.38`, `.10.9`/`.10`/`.37`/`.38`/`.57`/`.58`/`.85`/`.86` (33). SBCL: "Duplicated
  variable X". Check first what a program that repeats a name relies on: `with x = 1 ... into x` runs today.
- `always`/`never`/`thereis` beside an accumulation without `into` is a `program-error` on the
  interpreter and refuses the build on the compile paths (`loop.12.error.50`-`.52a`).

## Not a gap

`loop.1.40`-`.43` (the variable's value in `finally`, `:ansi-spec-problem`): SBCL answers what we do.
