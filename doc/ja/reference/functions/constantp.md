# constantp

`(constantp form &optional environment)`

`form` が定数オブジェクトであれば `t` を、そうでなければ `nil` を返します。これは軽量実装で、自己評価オブジェクト（シンボルでもコンスでもないすべてのオブジェクト、キーワード、`t`、`nil`）、`(quote x)` 形式、定数変数を名指すシンボル（`pi` などの標準定数と、`defconstant` が定義した名前）を認識します。その他のシンボルやフォームは `nil` になります。偽陰性は無害です（利用側が処理を実行時に先送りするだけです）。省略可能な `environment` 引数は受け付けられますが無視されます。`--no-gc` を除くすべてのバックエンドで利用できます。

```lisp
(list (constantp 5) (constantp 'x) (constantp '(quote y))) ; => (T NIL T)
(defconstant +limit+ 10)
(constantp '+limit+) ; => T
```
