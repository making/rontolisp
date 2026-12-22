# alphanumericp

`(alphanumericp character)`

Returns true if `character` is a letter or a decimal digit and `nil` otherwise. For a digit the returned value is its weight (like `digit-char-p`); for a letter it is `t` — both are true. Letters and digits are Unicode ones on every backend ([`alpha-char-p`](alpha-char-p.md), [`digit-char-p`](digit-char-p.md)). A non-character signals a `type-error` naming the operator.

```lisp
(alphanumericp #\x) ; => T
```

```lisp
(alphanumericp #\-) ; => NIL
```
