# n67. `~,0F` and `~0$` print the decimal point

Difficulty: Low

`(format nil "~,0f" 2.5)` is `"2"` on all four backends; CLHS 22.3.3.1 prints exactly `d` digits
after the point, and SBCL 2.2.9 answers `"2."` (`~,0F` of `-1e30` is
`-1000000000000000000000000000000.`). `compiler/FixedDecimal` omits the point when `places` is 0,
and `_fixdec` (JVM) and `_fixed_dec` (WASM, `hasPoint`) do the same, so the fix is the three
renderers together with `FixedDecimalTest` (`2.5, 0` -> `"2."`, `-0.4, 0` -> `"-0."`),
`LispEvaluatorTest.evalFormatFixedDirective` (`~,0f` of 2.7) and the `~,0F` rows of
`FormatRendererTest`. Check first who else passes 0 places (`~0$`, the Clojure and Java front
ends' number formatting) and whether any of them relies on the point being absent; the limitation
is stated in `doc/{en,ja}/reference/macros/format.md`.
