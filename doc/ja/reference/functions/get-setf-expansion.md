# get-setf-expansion

`(get-setf-expansion place &optional environment)`

`place` の setf 展開の 5 値を返します: 一時変数のリスト、それらが束縛する値フォームのリスト、ストア変数のリスト、書き込みフォーム、読み取りフォームです。変数プレースは一時変数なしの `setq` ライタに展開され、アクセサ形式 `(f args...)` は引数ごとに一時変数を束縛して `setf` 経由で書き込みます。[`defsetf`](../macros/defsetf.md) か [`define-setf-expander`](../macros/define-setf-expander.md) が定義したプレース、それを表す `environment` のシンボルマクロ、`getf`、`the`、`ldb`、`mask-field`、`values` のプレースには、`setf` が書き込みに使う展開を返します。lite 実装: コンパイルしたプログラムがこれらの展開を返すのは、マクロの展開中と、`place` がクォートされている場合です。実行時に `place` を計算する呼び出しでは、アクセサ形式として扱います。ただし、プログラムの `setf` エクスパンダが定義したプレースに書き込みうるフォームを `eval` するプログラムでは、そこでもこれらの展開を返します。値はポータブルな `incf` 系マクロのイディオムのように `multiple-value-bind` で受け取ります。

```lisp
(multiple-value-bind (vars vals stores writer reader)
    (get-setf-expansion 'x)
  (list vars vals (length stores) reader)) ; => (NIL NIL 1 X)
```
