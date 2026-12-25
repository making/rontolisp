# mask-field

`(mask-field bytespec integer)`

The bits of `integer` selected by the [`byte`](byte.md) specifier, left in their original position (unlike [`ldb`](ldb.md), which shifts them down to bit 0). A result that cannot be built signals the `simple-error` of [`ash`](ash.md).

`(setf (mask-field bytespec place) new)` stores `(deposit-field new bytespec place)` into `place` and returns `new`. The byte specifier, the place's subforms and `new` are each evaluated once, in that order.

```lisp
(mask-field (byte 4 4) 255) ; => 240
```

```lisp
(let ((x 0)) (setf (mask-field (byte 2 1) x) 7) x) ; => 6
```
