# logical-pathname

`(logical-pathname pathspec)`

[`logical-pathname-translations`](logical-pathname-translations.md) で定義したホストを持つ
名前文字列のパス名を返します。それ以外の引数は、Common Lisp の要求どおり `type-error` を
送出します。`SYS` を含め、あらかじめ定義されたホストはありません。

```lisp
(setf (logical-pathname-translations "APP") '(("**;*.*.*" "/opt/app/**/*.*")))
(namestring (logical-pathname "APP:SRC;FOO.LISP"))
; => "APP:SRC;FOO.LISP"
```

返り値は名前文字列を持つ通常のパス名の値です。`(typep p 'logical-pathname)` は名前文字列の
ホストが定義済みなら `t`、それ以外の値では `nil` です。ファイルストリームも指定子として
受け付け、パス名を与えるとそれ自身を返します。`open`、`probe-file`、`truename`、
`delete-file`、`rename-file`、`directory`、`ensure-directories-exist`、`file-write-date`、
`load` は、論理パス名を [`translate-logical-pathname`](translate-logical-pathname.md) で
物理ファイルに変換して使います。トゥルーネームと rename-file が返す新しい真名は物理のまま、
rename-file の既定の新しい名前は論理のままです。

## バックエンドサポート

4 バックエンドすべてです。どのバックエンドにもあるプリミティブの上に、rontolisp ソースで
1 つだけ定義されています。
