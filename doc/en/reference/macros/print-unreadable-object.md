# print-unreadable-object

`(print-unreadable-object (object stream &key type identity) body...)`

Writes `#<`...`>` around the body's output to `stream` and returns `nil`. The options are evaluated, `:type` then `:identity`, before anything is written. A true `:type` prints the type [`type-of`](../functions/type-of.md) answers for the object first, followed by a space when a body follows it; a true `:identity` prints no address -- there is no object-identity token in the value model, and a per-backend one would make the same program print differently on each backend. The usual body of a [`print-object`](../functions/print-object.md) method. Under `*print-readably*` it signals [`print-not-readable`](../functions/print-not-readable-object.md) for `object` instead, before the body runs.

The type is written like any value. Under `prin1`/`~S` its name stands in bars where it needs them (`|a b|`) and carries the package qualifier the current package needs: none where the name is accessible, `PKG:NAME` or `PKG::NAME` otherwise, `COMMON-LISP-USER::NAME` for a `cl-user` type printed from another package. Under `princ`/`~A` it is just `NAME`. `*print-case*` cases it in both. A compiled program that neither makes nor reads an array writes the type of one a host hands it as `T`.

```lisp
(with-output-to-string (s)
  (print-unreadable-object ('x s :type nil)
    (princ "thing" s))) ; => "#<thing>"
```

```lisp
(with-output-to-string (s)
  (print-unreadable-object (#(1 2 3) s :type t)
    (princ "thing" s))) ; => "#<(SIMPLE-VECTOR 3) thing>"
```
