# sbit

`(sbit bit-array &rest subscripts)`

ビット配列(`#*` リテラル、または `:element-type 'bit` の `make-array` 結果。0/1 を保持し記憶要素型 `bit` で刻印された汎用配列)の、次元ごとに 1 つずつ渡す `subscripts` の位置のビットを読みます。`(setf (sbit bit-array &rest subscripts) bit)` で書き込みます。

```lisp
(sbit #*0110 1) ; => 1
```
