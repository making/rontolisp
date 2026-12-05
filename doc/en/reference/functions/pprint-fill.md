# pprint-fill pprint-linear pprint-tabular

`(pprint-fill stream object &optional colon-p at-sign-p)` -- `(pprint-linear stream object &optional colon-p at-sign-p)` -- `(pprint-tabular stream object &optional colon-p at-sign-p tabsize)`

Print the list `object` on `stream` (an output stream designator) as a logical block ([`pprint-logical-block`](../macros/pprint-logical-block.md)) of its elements written with `write` and separated by a space, inside parentheses when `colon-p` (default true) is true; `at-sign-p` is ignored. They differ in the conditional newline after each element: `pprint-fill` puts as many elements on a line as fit, `pprint-linear` either all on one line or each on its own, and `pprint-tabular` is `pprint-fill` with the elements lined up in columns `tabsize` (default 16) wide. A value that is not a list prints as by `write`. Each returns nil.

```lisp
(let ((*print-right-margin* 20))
  (pprint-fill t '(alpha beta gamma delta epsilon))
  (terpri)
  (pprint-tabular t '(a b c d e f) t nil 6))
```

```
(ALPHA BETA GAMMA
 DELTA EPSILON)
(A     B     C
 D     E     F)
```
