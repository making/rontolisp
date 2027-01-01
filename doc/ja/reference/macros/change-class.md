# change-class

`(change-class instance 'class-name initarg value ...)`

既存インスタンスのクラスを**その場で**変更し、そのインスタンスを返します: オブジェクトの同一性は保たれ（他のすべての参照も変更後のクラスを見ます）、新旧のクラスで共通するスロットの値はそのまま残り、新しいクラスが追加したスロットは `:initform` で埋められ、指定された initarg がその上に格納されます。クラス引数はクラス指定子です: リテラルのクォートされた名前、実行時のシンボル、クラスメタオブジェクトのいずれでもよく、`(change-class obj (find-class 'c))` も、変数に入ったクラス名も動作します。`#'change-class`(`funcall` や `apply` 経由)も同じ指定子と initarg を受け取ります。呼び出しに書いた initarg は [`make-instance`](make-instance.md) と同じように検査します。

スロットは継承チェーンが無関係なクラス間でも名前で対応付けられます（CLHS 7.2）。`:initform` のない追加スロットは unbound で始まります。新しいクラスに `shared-initialize` メソッドが適用される場合は、`update-instance-for-different-class` のシステムメソッドと同じく、追加スロットを unbound にしたうえで、その名前と initarg を渡して `shared-initialize` を呼びます。`defclass` のクラスのインスタンスでないオブジェクトはエラーをシグナルします。

`update-instance-for-different-class` のメソッドは、変更前のインスタンスのコピー、インスタンス自身、initarg を受け取ります。`change-class` 自体のメソッドも適用されます。クラスをシンボルで指定した場合は、システムメソッドがそのクラスを渡して `change-class` を呼び直すので、`standard-class` に特定化したメソッドに届きます。

```lisp
(defclass cc-connection () ((host :initarg :host :accessor cc-host)))
(defclass cc-pooled (cc-connection) ((kind :initarg :kind :accessor cc-kind :initform :none)))
(let* ((c (make-instance 'cc-connection :host "db"))
       (alias c))
  (change-class c 'cc-pooled :kind :shared)
  (list (type-of alias) (cc-host alias) (cc-kind alias))) ; => (CC-POOLED "db" :SHARED)
```

```lisp
(defclass cc-celsius () ((degrees :initarg :degrees :reader cc-degrees)))
(defclass cc-fahrenheit () ((degrees :reader cc-degrees)))
(defmethod update-instance-for-different-class :after
    ((old cc-celsius) (new cc-fahrenheit) &key)
  (setf (slot-value new 'degrees) (+ 32 (* 9/5 (cc-degrees old)))))
(cc-degrees (change-class (make-instance 'cc-celsius :degrees 100) 'cc-fahrenheit)) ; => 212
```
