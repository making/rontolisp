# code-char

`(code-char code)`

コードポイントが整数 `code` である文字を返します（たとえば `66` は `#\B` を返します）。`char-code` の逆の操作です。

`[0, char-code-limit)` の整数でないコード(負や大きすぎる整数、整数でない値)は、演算子名を付けた `type-error` を通知します(`CODE-CHAR: The value -1 is not of type (MOD 1114112)`)。期待型は SBCL と同じリスト `(MOD 1114112)` です。wasm-GC バックエンドでは捕捉フォームを含むプログラムの場合に限り、含まなければ引数を検査しません。

```lisp
(code-char 66) ; => #\B
```
