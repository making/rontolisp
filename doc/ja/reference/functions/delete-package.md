# delete-package

`(delete-package package-designator)`

パッケージを削除する(登録とニックネームが落ちる)。組込みパッケージの削除は
捕捉可能な `package-error` を signal する(全 backend がそれに解決しているため)。
何も指さない designator も同様である。コンパイル済みプログラム自身の
[`defpackage`](../special-forms/defpackage.md)
によるパッケージは検索の答えから外れ、後でその名前の `defpackage` を実行すると
定義が戻る。

```lisp
(make-package :doc-dp)
(delete-package :doc-dp) ; => T
(find-package :doc-dp) ; => NIL
```
