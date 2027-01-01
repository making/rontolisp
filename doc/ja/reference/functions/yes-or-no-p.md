# yes-or-no-p

`(yes-or-no-p &optional format-control &rest format-arguments)`

はい/いいえの質問をして `t` または `nil` を返します。省略可能な
[`format`](../macros/format.md) の制御文字列とその引数をまず出力し、続けて
`" (yes or no) "` を出力してから、標準入力から 1 行読み込みます。`y`/`Y` で始まる
行は `t`、`n`/`N` で始まる行は `nil` を返し、それ以外は聞き直します。入力の終端では
`nil` を返します。

```console
(yes-or-no-p "Delete ~A?" "old.sql")
```

`yes` と答えると `t`、`no` と答えると `nil` を返します。

## バックエンドサポート

4 バックエンドすべてです。[`format`](../macros/format.md) と
[`read-line`](read-line.md) の上に、rontolisp ソースで 1 つだけ定義されています。
