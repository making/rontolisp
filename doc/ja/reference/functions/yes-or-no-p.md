# yes-or-no-p

`(yes-or-no-p &optional format-control &rest format-arguments)`

はい/いいえの質問をして `t` または `nil` を返します。`*query-io*` の新しい行に、省略可能な
[`format`](../macros/format.md) の制御文字列とその引数、続けて `"(yes or no) "` を
出力し、そこから 1 行読み込みます。大文字と小文字は区別せず、`yes` なら `t`、`no` なら
`nil` を返します。1 文字だけの答えを含め、それ以外は聞き直します。入力の終端では `nil` を
返します。1 文字で答えさせるのは [`y-or-n-p`](y-or-n-p.md) です。

```console
(yes-or-no-p "Delete ~A?" "old.sql")
```

`yes` と答えると `t`、`no` と答えると `nil` を返します。

## バックエンドサポート

4 バックエンドすべてです。[`format`](../macros/format.md) と
[`read-line`](read-line.md) の上に、rontolisp ソースで 1 つだけ定義されています。
