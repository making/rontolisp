# file-author

`(file-author pathspec)`

ファイルの作成者を文字列で返します。分からなければ `nil` です。どのバックエンドでも
`nil` を返します。ワイルドカードを含む pathspec はファイルを指さないので
`file-error` をシグナルします。

```lisp
(file-author "notes.txt") ; => NIL
```
