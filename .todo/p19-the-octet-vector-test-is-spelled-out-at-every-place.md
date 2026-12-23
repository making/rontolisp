# The test for an octet vector is 260 to 670 octets of wasm at every place that makes it

Difficulty: Medium

`(typep x '(vector (unsigned-byte 8)))` is spelled out where it stands: `%arrayp`; `(equal
(array-element-type x) '(unsigned-byte 8))`, the element types' whole ladder, the list it answers and an
`equal`; `(eq (array-rank x) 1)`, whose `array-rank` conses the dimensions to count them
(`LispMacroExpander.makeArrayTypeTest`, `WasmArrayCompiler.compileElementType`). What one costs, the
module less the same one with `nil` in its place, raw / `gzip -9` (2026-12-24):

| module | `--optimize=size` | the default |
| --- | --- | --- |
| a handler that answers `"hello"`, a component (`%http-body-string`) | 272 / 63 of 93,527 | 647 / 168 of 127,761 |
| the same, a reactor | 259 / 142 of 89,431 | 654 / 143 of 140,070 |
| a component that posts (`rontolisp:fetch`) | 270 / 155 of 112,447 | 639 / 138 of 194,226 |
| a reactor that posts (`%host-fetch-octets`) | 262 / 154 of 78,846 | 668 / 152 of 113,470 |
| a relay, both of them, a component | 543 / 200 of 155,920 | 1,287 / 344 of 247,768 |
| a relay, both of them, a reactor | 545 / 191 of 93,581 | 1,335 / 192 of 148,765 |

Every module that serves or fetches has it, the Spring ones too.

Plan:

1. A runtime function that answers the element type's code of an array of rank 1, a displaced one's
   target followed, and 0 for anything else; the test becomes a call and a compare. Estimated, not
   measured: 0.1 KB once, 10 octets a place.
2. The other element types and `simple-array` (`json.lisp`, `clojure.lisp`, `scheme.lisp` and programs)
   where the corpus shows no loss; `array-element-type`'s ladder may read the code as well.
3. Examples, size-report and ci-spec before and after: no module larger, the outputs alike on the four
   backends.

Exit: the new numbers in `.kb`, or the measurement that says a shared function gains nothing.
