# `coerce`, `concatenate` and a literal `map` drop an element type's alias, and no sequence type's length is read

Difficulty: Medium

Probed 2026-12-25, the four backends alike. `octet` is `(deftype octet () '(unsigned-byte 8))`:

| form | answer | SBCL |
| --- | --- | --- |
| `(coerce '(1 2) '(vector octet))`, literal or computed | element type `t` | `(unsigned-byte 8)` |
| `(concatenate '(vector octet) '(1 2) #(3))`, literal or computed | element type `t` | `(unsigned-byte 8)` |
| `(map '(vector octet) #'1+ '(1 2))` | element type `t` | `(unsigned-byte 8)` |
| `(make-sequence '(string 2) 3)` | a string of 3 | `type-error` over 3 |
| `(map '(vector t 2) #'1+ '(1 2 3))` | a vector of 3 | `type-error` over 3 |
| `(concatenate '(vector t 2) '(1 2) '(3))`, `(merge '(vector t 2) ...)` | a vector of 3 | `type-error` over 3 |
| `(coerce '(1 2 3) '(vector t 2))` | a vector of 3 | an `error` |

`make-sequence`, `merge`, a computed `map` and `#'map` read the alias
(`.kb/seq-conversion-runtime.md`, "A result type read at run time").

Beside it, a size: a computed `coerce` reaches the `#'concatenate` wrapper for a packed vector where `map` and
`merge` ask `%make-array-et` (20 KB less each, 2026-12-25). `(defun f (ty) (coerce '(1 2 3) ty))` given an alias of
`(vector (unsigned-byte 8))` is 64,594 B raw / 22,505 gzip -9 on Preview 1.

Plan:

1. The element type: `ConcatenateForms.resultSpec` ends in `LispNames.packedVectorElementType(current)` unresolved;
   pass it through `LispMacroExpander.resolveElementTypeAlias`. A computed type reads it in the
   `#'concatenate` wrapper (`wrappersReadingAliases`) and in `expandCoerce`.
2. The computed `coerce`'s vector arm through `%make-array-et`, as `expandListAsSequence` builds it; measure it,
   the Lisp Workers and a program that only evaluates.
3. The length: a compound type's second (`string`, `simple-vector`, `bit-vector`) or third (`vector`, `array`)
   element, an integer or `(n)`, compared with the result's. A literal type without one must compile to what it
   does. Measure what the check costs a computed type before keeping it there.

Exit: the rows answer as SBCL's on the four backends, in the ci-spec case
`map-as-a-value-and-make-sequence-read-their-result-type` or beside it.
