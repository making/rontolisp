# assert

`(assert test-form [(place...) [datum args...]])`

`test-form` を評価し、偽であればエラーをシグナルします。真であれば nil を返します。省略可能な datum と引数は `error` のもの(制御文字列とその引数、またはコンディション型とその initarg)と同じように働き、デフォルトの「The assertion ... failed.」メッセージを置き換えます。デフォルトのメッセージは `test-form` を書かれたとおりに示し、その中のマクロ呼び出しを展開しません。リスタートシステムを使うプログラムでは、失敗は 2 つのリスタートの内側でシグナルされます。[`handler-bind`](handler-bind.md) ハンドラが [`continue`](../functions/continue.md) を起動すると `test-form` が再評価されます。新しい値を渡して [`store-value`](../functions/store-value.md) を起動すると、その値が省略可能な place リストのすべての place に格納されてから再評価されます。`continue` は新しい値を尋ねません。place のない呼び出しには `store-value` リスタートがありません。リスタートシステムを使わないプログラムではライト展開のままとなり、place のリストは受理されますが無視されます。

```lisp
(let ((x 1)) (assert (> x 0)) x) ; => 1
(let ((x 0))
  (handler-bind ((error (lambda (c) (setq x 5) (continue c))))
    (assert (> x 0))
    x)) ; => 5
```

アサーションに失敗すると実行が中断されるため、静的な形で示します。

```console
(let ((x 0)) (assert (> x 0) (x) "x must be positive, got ~a" x))
; error: x must be positive, got 0
```
