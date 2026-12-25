# mask-field

`(mask-field bytespec integer)`

[`byte`](byte.md) 指定子が選択する `integer` のビットを、元の位置のまま返します ([`ldb`](ldb.md) がビット 0 まで右シフトするのと異なります)。構築できない結果は [`ash`](ash.md) と同じ `simple-error` を通知します。

`(setf (mask-field bytespec place) new)` は `(deposit-field new bytespec place)` を `place` に格納し、`new` を返します。バイト指定子、場所の部分フォーム、`new` はこの順に 1 回ずつ評価されます。

```lisp
(mask-field (byte 4 4) 255) ; => 240
```

```lisp
(let ((x 0)) (setf (mask-field (byte 2 1) x) 7) x) ; => 6
```
