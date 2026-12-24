# A type's name needing bars, and a built-in layout's name, print as they are stored

Difficulty: Low

SBCL 2.2.9 against the four backends, which agree except where said (2026-12-25):

| value | printed by | the four backends | SBCL |
| --- | --- | --- | --- |
| instance of the class or condition `\|a b\|` | `prin1` | `#<a b>`, `#<P::a b>` | `#<\|a b\|>`, `#<P::\|a b\|>` |
| instance of the structure `\|s t\|` | `prin1` | `#S(s t :X 1)` | `#S(\|s t\| :X 1)` |
| instance of `\|a b\|` | `:type t` | `#<a b b>`; under a package of its own right | `#<\|a b\| b>` |
| `#p"x"`, `*readtable*`, `*random-state*` | `:type t` | `#<%PATHNAME b>`, `#<%READTABLE b>`, `#<%RANDOM-STATE b>` | `#<PATHNAME b>`, `#<READTABLE b>`, `#<RANDOM-STATE b>` |
| the same, `*package*` another | `:type t` | `#<COMMON-LISP-USER::%PATHNAME b>` on the interpreter, `#<%PATHNAME b>` compiled | `#<PATHNAME b>` |
| `#(1 2 3)` | `:type t` | `#<T b>` | `#<(SIMPLE-VECTOR 3) b>` |

`:type t` is `print-unreadable-object`'s, body `(write-string "b" s)`. `type-of` answers all of these right.

The default printers write the layout's stored name (`LispLayout.printName`, `%obj-print-frame`).
`%printed-type-name` (`LispPreludeLibrary`) cuts the name off the designator's text: an unqualified tag is barred
whole, so the text does not say whether the name needs bars.

Plan: the text a name prints as is the symbol printer's, so ask it: a layout's print name escaped where it is
baked (`LispSymbol.print` of it) for the default printers, no run-time code; for `%printed-type-name` measure that
baked text against the cut (a program with one typed site must not grow: 23,393 B, `--no-wasi --optimize=size`
14,222). The built-in layouts' designators answer the type's name instead of the tag, `type-of`'s three arms going
with it.

Exit: the table reads as SBCL's on all four backends, but the array's row if it costs `type-of`'s array arms.
