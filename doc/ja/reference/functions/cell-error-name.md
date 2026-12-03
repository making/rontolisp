# cell-error-name

`(cell-error-name condition)`

`cell-error` コンディションの `name` スロット — アクセスできなかったセルの名前です。`unbound-variable`、`undefined-function`、[`unbound-slot`](../macros/slot-boundp.md) を含むすべての `cell-error` のサブタイプが持っています。

```lisp
(defclass ce-box () ((v)))
(handler-case (slot-value (make-instance 'ce-box) 'v)
  (unbound-slot (e) (cell-error-name e))) ; => V
```

未定義の名前を呼び出したときに通知される `undefined-function` は、その名前を持ちます — `funcall`、`apply`、`symbol-function`、直接の呼び出しのいずれでも、すべてのバックエンドで:

```lisp
(handler-case (funcall (intern "CE-NO-SUCH-FUNCTION"))
  (undefined-function (e) (cell-error-name e))) ; => CE-NO-SUCH-FUNCTION
```

未定義の `(setf name)` 関数は、書かれたとおりのリスト `(setf name)` を名前として持ち、メッセージも同じ表記になります:

```lisp
(handler-case (funcall #'(setf ce-no-such-setf) 1 2)
  (undefined-function (e) (cell-error-name e))) ; => (SETF CE-NO-SUCH-SETF)
```

未束縛の名前を [`symbol-value`](symbol-value.md) で読み出したとき、値なしで宣言したスペシャル変数を参照したとき、グローバル変数を最初の代入([`setq`](../special-forms/setq.md))より前に参照したとき、またはどのフォームも定義も代入もしない名前を参照したとき(コンパイルするバックエンドはコンパイル時に警告もします)に通知される `unbound-variable` も、すべてのバックエンドでその名前を持ちます:

```lisp
(handler-case (symbol-value (intern "CE-NO-SUCH-VARIABLE"))
  (unbound-variable (e) (cell-error-name e))) ; => CE-NO-SUCH-VARIABLE
```

```lisp
(defvar *ce-unset*)
(handler-case *ce-unset*
  (unbound-variable (e) (cell-error-name e))) ; => *CE-UNSET*
```

```lisp
(defun ce-read () ce-nothing-defines)
(handler-case (ce-read)
  (unbound-variable (e) (cell-error-name e))) ; => CE-NOTHING-DEFINES
```
