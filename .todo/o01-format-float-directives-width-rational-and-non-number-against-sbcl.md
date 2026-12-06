# o01. `~F`/`~E`/`~G`/`~D` against SBCL: a width with no digit count, a rational, a non-number

Difficulty: Medium

trivial-benchmark's `print-table` (`~vf` over symbols, integers and floats) prints on all four
backends, identically, but not as SBCL 2.2.9 does. Measured 2026-12-06, both `format` paths
(literal and run-time control) agree with each other:

| control, argument | SBCL 2.2.9 | rontolisp |
| --- | --- | --- |
| `~5f`, `~5e`, `~5g` of `:x` / `"ab"` | `"X    "` / `"ab   "` (padded right) | `"    X"` (`~5g`: `"X"`) |
| `~5,,,'*f` of `abcdefg` | `"ABCDEFG"` (no overflow fill) | `"*****"` |
| `~5,2f`, `~5e`, `~,2f`, `~5$` of `#c(1 2)` | `"#C(1 2)"` | `type-error` |
| `~5d`, `~5,'*d`, `~5x` of `:x` | `"X"` (no padding) | `"    X"`, `"****X"` |
| `~f` / `~5f` of `4` | `"4.0"` / `"  4.0"` (coerced to a float) | `"4"` / `"    4"` |
| `~5f` of `1/3` | `".3333"` | `"  1/3"` |
| `~7f` of `6.67d-4` | `".000667"` (fixed, fit to w) | `"6.67e-4"` |
| `~5f` of `1.118034d0` | `"1.118"` | `"1.118034"` |
| `~7f` of `1d10` | `"10000000000."` | `" 1.0e10"` |

CLHS 22.3.3.1: with `w` and no `d`, ~F prints as many digits after the point as fit in `w`; a
rational is coerced to a float first; a non-number (and a complex) prints by `~wD`. CLHS 22.3.2.2:
`~D` of a non-integer prints by `~A`. Where CLHS leaves the padding side open, follow the probes
above (record each row's source in `.kb/format.md`).

Both paths: `LispMacroExpander.expandFormat` (`'f'`, `'e'`, `'g'`, `'$'`, `'d'`) and
`format-render.lisp`, pinned together by `FormatRendererTest.staticAndRuntimeRenderingAgree`. The
fixed-decimal primitive is one call per site (`.kb/format.md`, "`~F` / `~$` lower to ONE call"):
the width-fitting goes into it, not into an inline arm. Measure the size of a program with one
`~,2F` before and after.

Then rerun trivial-benchmark's report against SBCL (`report` of a timer with fixed samples,
`:format :minimal`, a vector's report).
