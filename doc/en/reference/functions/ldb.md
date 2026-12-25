# ldb

`(ldb bytespec integer)`

Load byte: extracts the field of `integer` named by the byte specifier `bytespec` (see [`byte`](byte.md)) and returns it right-justified, so the field's least significant bit becomes bit 0. `integer` may be any magnitude on every backend, and a field past its width reads its sign.

```lisp
(ldb (byte 4 4) 255) ; => 15
```

`(setf (ldb bytespec place) new)` stores `(dpb new bytespec place)` into `place` and returns `new`. The byte specifier, the place's subforms and `new` are each evaluated once, in that order.
