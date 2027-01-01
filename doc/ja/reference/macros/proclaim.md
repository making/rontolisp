# proclaim

`(proclaim declaration)`

`declaim` と同様の no-op ですが、Common Lisp の `proclaim` は関数なので引数は評価されます。フォームは nil に評価されます。変数を `special` と宣言するのは、下の例のように宣言をクォートして書いた場合だけです。計算した宣言や `#'proclaim` に渡した宣言は何も宣言しません。proper list でない宣言 (`(optimize . foo)` のようなドット付きのもの) は実行時にエラーをシグナルします。

```lisp
(proclaim '(special *state*)) ; => NIL
```
