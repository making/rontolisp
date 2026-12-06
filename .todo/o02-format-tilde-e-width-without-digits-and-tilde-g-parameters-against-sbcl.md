# o02. `~wE` without a digit count and `~G` with parameters, against SBCL

Difficulty: Medium

`~F` without `d` fits its digits to `w` (`.kb/format.md`, "`~F` without a digit count"); `~E` and
`~G` do not. Measured 2026-12-06, SBCL 2.2.9 (`*read-default-float-format*` `double-float`), both
format paths of rontolisp agreeing with each other:

| control, argument | SBCL 2.2.9 | rontolisp |
| --- | --- | --- |
| `~8e` of 0.3333333333333333 | `"3.333e-1"` | `"3.333333e-1"` |
| `~7e` of 123.456 | `"1.23e+2"` | `"1.23456e+2"` |
| `~5e` of 1.5 / 1e10 | `"1.e+0"` / `"1.e+10"` | `"1.5e+0"` / `"1.0e+10"` |
| `~3e` of 0.3333333333333333 | `"3.333333333333333e-1"` (w too small: every digit) | `"3.333333e-1"` |
| `~8g` of 1.5 | `" 1.5    "` | `"1.5    "` |
| `~10g` of 4 | `"    4.    "` | `"4.    "` |
| `~8,2g` of 123.456 | `" 1.23e+2"` | `"123.456    "` |
| `~12,3,2g` of 1234567.0 | `"   1.235e+06"` | `"1234567.    "` |
| `~5,,,,'*g` of 0.0 | `".    "` | `"0.    "` |

CLHS 22.3.3.2: with `w` and no `d`, as many digits as `w` holds, no trailing zeros. CLHS 22.3.3.3:
`~w,d,e,k,overflowchar,padchar,exponentcharG` is `~ww,dd,,overflowchar,padcharF~ee@T` (ee = e+2
or 4, ww = w-ee) or `~w,d,e,k,...E`; the renderer ignores every parameter today and the literal
path declines them.

Plan: `~E` with `w` and no `d` becomes one call in `format-float.lisp` on both paths (as
`%fmt-fixed-field`), which also gives the literal path SBCL's non-real field (`~5e` of `:x` is
`"X    "`; it signals today). `~G`'s parameters through `%fmt-fixed-field` / the `~E` field.
Record each SBCL quirk the rule does not produce in `.kb/format.md`. Measure a `~g` program and
a `~,2e` program before and after.
