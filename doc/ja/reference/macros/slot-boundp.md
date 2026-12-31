# slot-boundp

`(slot-boundp instance 'slot-name)`

インスタンスの指定した名前のスロットが値を保持しているかどうかを返します: `:initform` も指定されずに書かれ initarg も与えられなかった場合、または [`slot-makunbound`](slot-makunbound.md) の後は `nil`、それ以外は `t` です。インスタンスのクラスが持たないスロットはエラーです([`slot-missing`](../functions/slot-missing.md))。持つかどうかは [`slot-exists-p`](slot-exists-p.md) でわかります。未束縛のスロットを [`slot-value`](slot-value.md) やアクセサで読むと `unbound-slot` がシグナルされます。その [`cell-error-name`](../functions/cell-error-name.md) はスロット名、[`unbound-slot-instance`](../functions/unbound-slot-instance.md) はオブジェクトです。

スロット名は [`slot-value`](slot-value.md) と同様に、どのバックエンドでも実行時に計算されたシンボルで構いません。`#'slot-boundp` は関数値として使えます。

```lisp
(defclass sb-point () ((x :initarg :x) (y :initform 0)))
(let ((p (make-instance 'sb-point)))
  (list (slot-boundp p 'x) (slot-boundp p 'y))) ; => (NIL T)
```
