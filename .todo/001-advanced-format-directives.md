# `format`: what is left

Difficulty: Low

Every CLHS 22.3 directive is there, in the static expansion and in the run-time renderer
(`.kb/format.md`; the two agree, `FormatRendererTest.staticAndRuntimeRenderingAgree`). What the
ANSI printer chapter (suite `ca06bd9`, 2026-12-25) and probes against SBCL 2.2.9 (2026-12-27: 1,632
rows of `~F`, `~$`, `~E`, `~G` and the radix directives, literal and run-time control) still find,
the same on all four backends:

| shape | ANSI tests |
|---|---|
| the name of a control character: `(char-name (code-char 1))` is `U+0001`, SBCL `Soh`; `~:c`, `~@c` and `prin1` write the character itself. `char-name` also differs past 127 (SBCL `C80`, Unicode names) | `format.c.4a`/`.6`/`.6a` |
| `~C`, `~A`, `~S` over every code below #x10000 stop at a lone surrogate (`.kb/error-handling.md`, "What still traps in EH mode") | `format.a.8`, `format.s.8`, `formatter.c.1a`/`.2a`/`.4a` |
| `*print-circle*` in a logical block (`.todo/041`) | `format.logical-block.circle.1`/`.2` |

`format.f.5`/`.8`/`.45`/`.46` are no gap: SBCL answers `1.` for `~2f` of 1 too.

No ANSI test, most useful first:

- **An infinity under `~,dE` (up to 16 significant digits) never ends**, on both paths: the
  normalization loop divides it by ten forever. SBCL prints it as `~A` does, unpadded, as `~E` without
  `d` does here. The renderer's fix is a finite test in `%fmt-field-exp`; the literal expansion has no
  printer to fall back to in a `~,2e`-only program, so bound the loop there or decide what it prints.
  `~,dF` of one prints a saturated number (`92233720368547758.07`).
- `~w,dE` keeps the zero before the point where `w` does not hold it: `~5,2e` of 0.0 is `0.00e+0`,
  `~5,2,,0e` of 0.5 `0.50e+0`; SBCL `.00e+0`, `.50e+0` (from 17 digits on both agree).
- `~:$` prints the sign against the digits, SBCL before the padding (CLHS 22.3.3.4): `~2,,8:$` of -1/2
  is `   -0.50`, SBCL `-   0.50`.
- `~,dF`/`~$` of a value whose product with `10^d` rounds onto a tie: `~,1F` of 0.95 is `1.0`, the
  value is below the tie and SBCL prints `0.9`; a tie itself goes to even (`~,0F` of 2.5 `2.`, SBCL
  `3.`). `_fixed_dec` has no exact arithmetic to decide it with. `-0.0` prints unsigned (SBCL `-0.00`).
- `~b`/`~o`/`~x`/`~nR` of a complex prints its parts in decimal: `~b` of `#c(1 2)`, SBCL `#C(1 10)`.
