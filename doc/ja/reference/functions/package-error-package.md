# package-error-package

`(package-error-package condition)`

`package-error` コンディションから原因のパッケージ
designator を取り出す --
[`make-package`](make-package.md)
などが signal 時に格納した値で、キーワードである。存在しないパッケージの走査
([`do-symbols`](../macros/do-symbols.md)、
[`with-package-iterator`](../macros/with-package-iterator.md)、
[`apropos-list`](apropos-list.md))、[`package-name`](package-name.md)、
[`package-use-list`](package-use-list.md)、
[`package-used-by-list`](package-used-by-list.md)、
[`package-shadowing-symbols`](package-shadowing-symbols.md) は、渡された
designator をそのまま格納する。パッケージを指さない失敗(空名)の場合は
`nil` である。

```lisp
(handler-case (make-package :cl)
  (package-error (c) (package-error-package c))) ; => :CL
(handler-case (package-use-list "NO-SUCH")
  (package-error (c) (package-error-package c))) ; => "NO-SUCH"
```
