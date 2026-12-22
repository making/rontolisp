# alphanumericp

`(alphanumericp character)`

`character` が英字または 10 進数字なら真、それ以外は `nil` を返します。数字の場合の戻り値はその重み(`digit-char-p` と同様)、英字の場合は `t` で、どちらも真です。英字・数字の判定は全バックエンドで Unicode のものです([`alpha-char-p`](alpha-char-p.md)、[`digit-char-p`](digit-char-p.md))。文字でない引数は、演算子名を付けた `type-error` を通知します。

```lisp
(alphanumericp #\x) ; => T
```

```lisp
(alphanumericp #\-) ; => NIL
```
