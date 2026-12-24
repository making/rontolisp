# `loop`: what is left

Difficulty: Low

One shared expansion, `LispMacroExpander.LoopExpander`, serves every backend
(`.kb/loop-iteration-heads.md`, `.kb/do-return-block.md`; behavior in
`doc/{en,ja}/reference/macros/loop.md`). ANSI `iteration` chapter, 2026-12-25 (suite `ca06bd9`):
788 / 843 on the interpreter, 783 on wasm; 51 of the rows left are `loop`'s. Probed against SBCL 2.2.9.

## Wrong values

| form | here | SBCL | ANSI tests |
|---|---|---|---|
| `append` / `nconc` of a dotted list last: `(loop for x in '((a) (b) (c . d)) nconc (cons (car x) (cdr x)))` | `(A B C)`, `append` signals a type error from `reverse` | `(A B C . D)` | `loop.9.22`/`.23`/`.32`/`.33`/`.42` |
| the type of `with`, `sum` and `count` picks no zero: `(loop with a of-type fixnum return a)`, `(loop for x in nil sum x of-type float)`, `count ... into foo float` | `NIL`, `0`, `4` | `0`, `0.0`, `4.0` | `loop.8.11`/`.12`/`.16`, `loop.10.8`/`.101`-`.104` |
| `it` after the first clause of a conditional is the variable: `(let ((it 'z)) (loop for x in '(a b) when x collect it and collect it))` | `(A A B B)` | `(A Z B Z)` | `loop.14.29` |

The type is parsed and dropped; the `reverse`-based accumulation loses the tail. Neither may grow a
loop that writes no type and no dotted list (the accumulators' own representation:
`.kb/loop-iteration-heads.md`).

## Refusals (a `program-error`, at expansion)

- A variable bound twice, by `for`, `with` or `into`, and inside one destructuring pattern:
  `loop.2.14`/`.15`, `.3.14`/`.15`, `.4.6`-`.8`, `.5.error.1`-`.4`, `.6.error.1`-`.5`, `.8.error.1`/`.2`,
  `.9.10`/`.11`/`.27`/`.28`/`.37`/`.38`, `.10.9`/`.10`/`.37`/`.38`/`.57`/`.58`/`.85`/`.86` (33). SBCL: "Duplicated
  variable X". Check first what a program that repeats a name relies on: `with x = 1 ... into x` runs today.
- `always`/`never`/`thereis` beside an accumulation without `into` is a `program-error` on the
  interpreter and refuses the build on the compile paths (`loop.12.error.50`-`.52a`).

## Not a gap

`loop.1.40`-`.43` (the variable's value in `finally`, `:ansi-spec-problem`): SBCL answers what we do.
