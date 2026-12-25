# equalp

`(equalp x y)`

Like [`equal`](equal.md), but strings and characters are compared case-insensitively and numbers by numeric value (`=`). Cons cells are compared recursively. Arrays are compared element by element with `equalp` when their dimensions match, a string being the vector of its characters. Structures are compared slot by slot with `equalp`, and so are CLOS instances (Common Lisp compares those by identity). Two hash tables are `equalp` when they have the same count and test and every key of one is in the other, under that table's test, with an `equalp` value.

```lisp
(equalp #(1 "A") #(1 "a")) ; => T
```

```lisp
(equalp "ab" #(#\a #\B)) ; => T
```
