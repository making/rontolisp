# tokenizer:complete-byte-prefix

`(tokenizer:complete-byte-prefix bytes)`

How many leading bytes of the byte vector `bytes` are whole UTF-8 sequences, counting each lead byte's claimed length (2 for `C2..DF`, 3 for `E0..EF`, 4 for `F0..F4`). It frames; it never decodes or inspects a continuation byte. A byte that leads no sequence (`80..C1`, `F5..FF`) counts as one byte, so a stray byte-fallback token passes through at once instead of being held. A fill-pointer vector, such as the result of [`tokenizer:decode-bytes`](tokenizer-decode-bytes.md), counts only its active length.

A streaming printer prints the first `k` bytes and keeps the rest for the next token; [`tokenizer:decode`](tokenizer-decode.md) drops that incomplete tail.

```lisp
(tokenizer:complete-byte-prefix #(65 230 151))
; => 1
(tokenizer:complete-byte-prefix #(230 151 165))
; => 3
(tokenizer:complete-byte-prefix #(192 65))
; => 2
```
