# assert

`(assert test-form [(place...) [datum args...]])`

`test-form` を評価し、偽であればエラーをシグナルします。真であれば nil を返します。省略可能な datum と引数は `error` の制御文字列と引数のように働き、デフォルトの「The assertion ... failed.」メッセージを置き換えます。デフォルトのメッセージは `test-form` を書かれたとおりに示し、その中のマクロ呼び出しを展開しません。リスタートシステムを使うプログラムでは、失敗は `store-value` リスタートの内側でシグナルされます。[`handler-bind`](handler-bind.md) ハンドラが新しい値を渡して [`store-value`](../functions/store-value.md) を起動すると、その値は省略可能な place リストのすべての place に格納され、`test-form` が再評価されます。`continue` リスタートは確立されません。リスタートシステムを使わないプログラム(または place のない呼び出し)ではライト展開のままとなり、place のリストは受理されますが無視されます。

```lisp
(let ((x 1)) (assert (> x 0)) x) ; => 1
```

アサーションに失敗すると実行が中断されるため、静的な形で示します。

```console
(let ((x 0)) (assert (> x 0) (x) "x must be positive, got ~a" x))
; error: x must be positive, got 0
```
