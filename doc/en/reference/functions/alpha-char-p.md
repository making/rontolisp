# alpha-char-p

`(alpha-char-p character)`

Returns `t` if `character` is an alphabetic letter and `nil` otherwise (for example a digit yields `nil`). Letters are Unicode letters on every backend: `#\é`, `#\あ` and `#\Д` are letters too. A non-character signals a `type-error` naming the operator.

```lisp
(alpha-char-p #\x) ; => T
```
