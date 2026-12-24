# `format`: what is left

Difficulty: Low

Every CLHS 22.3 directive is there, in the static expansion and in the run-time renderer
(`.kb/format.md`; the two agree, `FormatRendererTest.staticAndRuntimeRenderingAgree`). What the
2026-12-25 run of the ANSI printer chapter (suite `ca06bd9`) and probes against SBCL 2.2.9 still
find, the same on all four backends:

| shape | ANSI tests |
|---|---|
| `~b` / `~o` / `~x` / `~nr` of a ratio print it in decimal: `(format nil "~b" 3/5)` is `3/5`, SBCL `11/101`; `~3r` `10/12` | `format.b.18`-`.21` |
| `~/name/` calls the function without the directive's prefix parameters: `~3@/f/` passes 4 arguments, SBCL 5 (`3` last). `~3@/pprint-tabular/` loses its column width to it | `format./.16`/`.18`/`.19` |
| `~w,dF` where the leading zero does not fit: `~3,2F` of `1/2` is `0.50`, SBCL `.50`; `~4,2@F` `+0.50`, `+.50` | `format.f.13`-`.16` |
| the name of a control character: `(char-name (code-char 1))` is `U+0001`, SBCL `Soh`; `~:c`, `~@c` and `prin1` write the character itself | `format.c.4a`/`.6`/`.6a` |
| `~C`, `~A`, `~S` over every code below #x10000 stop at a lone surrogate (`.kb/error-handling.md`, "What still traps in EH mode") | `format.a.8`, `format.s.8`, `formatter.c.1a`/`.2a`/`.4a` |
| `*print-circle*` in a logical block (`.todo/041`) | `format.logical-block.circle.1`/`.2` |

`format.f.5`/`.8`/`.45`/`.46` are no gap: SBCL answers `1.` for `~2f` of 1 too.

No ANSI test:

- **`~,dE` is wrong from `d` = 18 on, silently**: `~,18e` of `1.5d0` is `1.000000000000000000e+1`, `~,19e`
  `-.12670116110564327424e+0`; wanted `1.5` padded with zeros. The scaled mantissa leaves 64 bits. Take 17
  significant digits and pad.
- The digit count of a static `~E` has to be a literal.
