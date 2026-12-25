# bit

`(bit bit-array &rest subscripts)`

ビット配列(`#*` リテラル、または `:element-type 'bit` の `make-array` 結果。0/1 を保持し記憶要素型 `bit` で刻印された汎用配列)の、次元ごとに 1 つずつ渡す `subscripts` の位置のビットを読みます。`(setf (bit bit-array &rest subscripts) bit)` で書き込みます。[`sbit`](sbit.md) の非単純版の対で、ここでは両者の挙動は同じです。関数値の `#'bit` と `#'sbit` はベクタと 1 つの添字を取ります。

```lisp
(bit #*0110 1) ; => 1
```

```lisp
(bit (make-array '(2 2) :element-type 'bit :initial-contents '((0 1) (0 0))) 0 1) ; => 1
```
