# ldb

`(ldb bytespec integer)`

ロードバイト: バイト指定子 `bytespec`（[`byte`](byte.md) を参照）が指す `integer` のフィールドを取り出し、フィールドの最下位ビットが第 0 ビットになるよう右詰めして返します。`integer` はどのバックエンドでも任意の大きさを取れ、その幅を越えるフィールドは符号を読みます。

```lisp
(ldb (byte 4 4) 255) ; => 15
```

`(setf (ldb bytespec place) new)` は `(dpb new bytespec place)` を `place` に格納し、`new` を返します。バイト指定子、場所の部分フォーム、`new` はこの順に 1 回ずつ評価されます。
