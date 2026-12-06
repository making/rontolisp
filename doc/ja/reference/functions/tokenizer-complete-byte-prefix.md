# tokenizer:complete-byte-prefix

`(tokenizer:complete-byte-prefix bytes)`

バイトベクタ `bytes` の先頭から、完結した UTF-8 列になっているバイト数を返します。各先頭バイトが示す長さ (`C2..DF` は 2、`E0..EF` は 3、`F0..F4` は 4) で数えるだけで、デコードも継続バイトの検査もしません。どの列の先頭にもならないバイト (`80..C1`、`F5..FF`) は 1 バイトとして数えるため、単独のバイトフォールバックトークンは保留されずにそのまま通ります。[`tokenizer:decode-bytes`](tokenizer-decode-bytes.md) の結果のようなフィルポインタ付きベクタは、有効な長さだけを数えます。

ストリーミング表示では先頭 `k` バイトを出力し、残りを次のトークンまで持ち越します。[`tokenizer:decode`](tokenizer-decode.md) は、この未完の末尾を捨てます。

```lisp
(tokenizer:complete-byte-prefix #(65 230 151))
; => 1
(tokenizer:complete-byte-prefix #(230 151 165))
; => 3
(tokenizer:complete-byte-prefix #(192 65))
; => 2
```
