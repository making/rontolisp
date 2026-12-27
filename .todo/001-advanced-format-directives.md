# `format`: what is left

Difficulty: Low

Done 2026-12-27 (four backends, `FormatRendererTest.directiveAnswersMatchTheSbclProbes`,
`staticAndRuntimeRenderingAgree`, `userFunctionDirectiveCallsTheNamedFunction`): a ratio under
`~b`/`~o`/`~x`/`~nr`, `~/name/` prefix parameters, the leading zero of `~w,dF` where it does not
fit, and `~,dE` past 17 significant digits (shortest digits padded; both paths route it to
`%fmt-exp-field`). Sizes on the same worktree path against origin/integration d9e8fb08c6 (raw / gzip -9):
hello-clack 165520/92992 -> 165689/93068 (+169/+76), hello-ningle 617590/299751 ->
617676/299677 (+86/-74), httpbin 72923/37945 -> unchanged, spring-di 1034656/625655 ->
unchanged. Not pushed: hello-clack and hello-ningle grow.

What is still left, the same on all four backends:

| shape | ANSI tests |
|---|---|
| the name of a control character: `(char-name (code-char 1))` is `U+0001`, SBCL `Soh`; `~:c`, `~@c` and `prin1` write the character itself. `char-name` also differs past 127 (SBCL `C80`, Unicode names) | `format.c.4a`/`.6`/`.6a` |
| `~C`, `~A`, `~S` over every code below #x10000 stop at a lone surrogate (`.kb/error-handling.md`, "What still traps in EH mode") | `format.a.8`, `format.s.8`, `formatter.c.1a`/`.2a`/`.4a` |
| `*print-circle*` in a logical block (`.todo/041`) | `format.logical-block.circle.1`/`.2` |

No ANSI test:

- `~$` with an explicit nbefore of 0: `~2,0$` of 0.5 is `0.50`, SBCL `.50`.
- `~,16e` still rounds on the scaled mantissa (`~,16e` of pi is `3.1415926535897932e+0`, SBCL
  double `3.1415926535897930d+0`); the route to `%fmt-exp-field` starts at `digits > 17`.
- The digit count of a static `~E` has to be a literal (a `v` falls back to the runtime renderer).

`format.f.5`/`.8`/`.45`/`.46` are no gap: SBCL answers `1.` for `~2f` of 1 too.
