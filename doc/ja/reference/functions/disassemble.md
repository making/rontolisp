# disassemble

`(disassemble fn)`

`fn` が関数指定子 (関数、シンボル、`(setf name)` のリスト、または `lambda` 式) で
あることを確認し、`*standard-output*` にプレースホルダの 1 行を出力して `nil` を返します。
コンパイル経路は実行時に見せられる機械語を持ちません。

```lisp
(disassemble 'car) ; => NIL
```
