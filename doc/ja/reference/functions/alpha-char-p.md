# alpha-char-p

`(alpha-char-p character)`

`character` がアルファベットの文字であれば `t` を、そうでなければ `nil` を返します（たとえば数字は `nil` になります）。英字判定は全バックエンドで Unicode の文字を対象とし、`#\é`、`#\あ`、`#\Д` も英字です。文字でない引数は、演算子名を付けた `type-error` を通知します。

```lisp
(alpha-char-p #\x) ; => T
```
