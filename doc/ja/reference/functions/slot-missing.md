# slot-missing

`(slot-missing class object slot-name operation &optional new-value)`

オブジェクトのクラスが宣言していないスロットにアクセスしたときに呼ばれる総称関数です。スロット名は、リテラルでも実行時に計算したものでも構いません。[`slot-value`](../macros/slot-value.md) の読み出しは操作 `slot-value` を渡し、メソッドの返す値を返します。`setf` は `setf` と新しい値を渡し、新しい値を返します。[`slot-boundp`](../macros/slot-boundp.md) は `slot-boundp` を渡し、メソッドが真を返せば `t` を返します。[`slot-makunbound`](../macros/slot-makunbound.md) は `slot-makunbound` を渡し、オブジェクトを返します。システムメソッドはエラーをシグナルします。`slot-missing` のメソッドがないプログラムも同じエラーをシグナルしますが、`slot-boundp` は `nil` を返します。

```lisp
(defclass sm-bag () ())
(defmethod slot-missing (class (o sm-bag) name operation &optional new-value)
  (list operation name new-value))
(list (slot-value (make-instance 'sm-bag) 'color)
      (setf (slot-value (make-instance 'sm-bag) 'color) :red)
      (slot-boundp (make-instance 'sm-bag) 'color))
; => ((SLOT-VALUE COLOR NIL) :RED T)
```
