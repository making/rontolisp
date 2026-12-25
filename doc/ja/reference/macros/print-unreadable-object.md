# print-unreadable-object

`(print-unreadable-object (object stream &key type identity) body...)`

本体が `stream` に出力した内容を `#<`...`>` で囲んで書き出し、`nil` を返します。オプションは `:type`、`:identity` の順に、何かを書き出す前に評価されます。`:type` が真なら先頭に、オブジェクトに対して [`type-of`](../functions/type-of.md) が返す型を出力し、本体が続く場合はその後にスペースを 1 つ入れます。`:identity` が真でもアドレスは出力しません — 値モデルにオブジェクト同一性のトークンがなく、バックエンドごとに用意すると同じプログラムの出力がバックエンドごとに変わってしまうためです。[`print-object`](../functions/print-object.md) メソッドの本体として使うのが通例です。`*print-readably*` の下では本体を実行する前に、`object` について [`print-not-readable`](../functions/print-not-readable-object.md) をシグナルします。

型は通常の値と同じように書き出されます。`prin1`/`~S` では、名前に必要なら縦棒が付き (`|a b|`)、現在のパッケージが必要とする修飾子も付きます。名前がアクセス可能なら修飾子は付かず、そうでなければ `PKG:NAME` か `PKG::NAME`、他パッケージから印字する `cl-user` の型は `COMMON-LISP-USER::NAME` です。`princ`/`~A` では `NAME` だけです。どちらも `*print-case*` に従います。配列を作ることも読むこともないプログラムをコンパイルした場合、ホストから渡された配列の型は `T` と書き出されます。

```lisp
(with-output-to-string (s)
  (print-unreadable-object ('x s :type nil)
    (princ "thing" s))) ; => "#<thing>"
```

```lisp
(with-output-to-string (s)
  (print-unreadable-object (#(1 2 3) s :type t)
    (princ "thing" s))) ; => "#<(SIMPLE-VECTOR 3) thing>"
```
