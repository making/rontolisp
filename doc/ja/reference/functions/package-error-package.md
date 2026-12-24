# package-error-package

`(package-error-package condition)`

`package-error` コンディションから原因のパッケージを取り出す。パッケージを指さない
designator は、オペレータに渡された値(文字列、キーワード、シンボル)のまま返り、
[`defpackage`](../special-forms/defpackage.md)、`in-package`、
[`uiop:add-package-local-nickname`](uiop-add-package-local-nickname.md) からは
文字列で返る。存在するパッケージについての失敗(使用済みの名前、名前衝突)は、その
パッケージ、つまり [`find-package`](find-package.md) が返すキーワードを格納する。
失敗がパッケージを挙げない場合(空名)は `nil` である。

```lisp
(handler-case (make-package :cl)
  (package-error (c) (package-error-package c))) ; => :CL
(handler-case (use-package (list :cl "NO-SUCH"))
  (package-error (c) (package-error-package c))) ; => "NO-SUCH"
```
