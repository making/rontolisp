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
| a text a `formatter` writes that holds one of the layout's own markers, U+FDD0 to U+FDDF (`%pp-mark`) (`.todo/041`) | `format.a.8`, `format.s.8`, `formatter.c.1a`/`.2a`/`.4a` |
| `*print-circle*` in a logical block (`.todo/041`) | `format.logical-block.circle.1`/`.2` |

`format.f.5`/`.8`/`.45`/`.46`/`.46b` are no gap: SBCL answers `1.` for `~2f` of 1 and `.` for `~0,0f` of 0.01 too.

No ANSI test, most useful first:

- `~w,dE` keeps the zero before the point where `w` does not hold it: `~5,2e` of 0.0 is `0.00e+0`,
  `~5,2,,0e` of 0.5 `0.50e+0`; SBCL `.00e+0`, `.50e+0` (from 17 digits on both agree).
- `~:$` prints the sign against the digits, SBCL before the padding (CLHS 22.3.3.4): `~2,,8:$` of -1/2
  is `   -0.50`, SBCL `-   0.50`.
- `~,dF`/`~$` of a value whose product with `10^d` rounds onto a tie: `~,1F` of 0.95 is `1.0`, the
  value is below the tie and SBCL prints `0.9`; a tie itself goes to even (`~,0F` of 2.5 `2.`, SBCL
  `3.`). `_fixed_dec` has no exact arithmetic to decide it with. `-0.0` prints unsigned (SBCL `-0.00`).
- `~,dF`/`~$` of an infinity prints a saturated number (`~,2F`: `92233720368547758.07`), where `~F`
  and `~E` print it as `~A` does, as SBCL's `~,dF` does (its `~$` signals).
- `~b`/`~o`/`~x`/`~nR` of a complex prints its parts in decimal: `~b` of `#c(1 2)`, SBCL `#C(1 10)`.
- `~nR` of a radix outside 2 to 36: `~1r` never ends, `~37r` prints characters past `Z`; SBCL signals the `type-error`
  of `digit-char-p`, datum the radix, expected type `(INTEGER 2 36)`. `(digit-char-p #\0 base)` in `%fmt-radix-text`
  is that error on all four backends and 47 B of hello-clack at the size level (2027-01-01). And `~vr` of a literal
  control whose `v` reads `nil` is a `type-error`, where a control known at run time alone, and SBCL, spell the number.
- Size: the undeclared integer arithmetic of `format-float.lisp` brings the bignum and ratio runtime
  (`FUNC_LIMB_*`, `FUNC_RAT_*`) into a program that spells only `~f` or `~e`, about 0.5 of 12.3 KB and
  2.0 of 14.7 KB P1 (2026-12-28). Declaring one argument a double took 1.7 KB off the `~f` one.
