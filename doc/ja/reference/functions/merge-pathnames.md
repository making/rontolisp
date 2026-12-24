# merge-pathnames

`(merge-pathnames pathname &optional defaults)`

`pathname` に欠けている部分を `defaults` から補い、マージしたパス名を返します。
どちらの引数もパス名と名前文字列の両方の綴りを受け付けます。`pathname` の*ディレクトリ*
（最後の `/` までのすべて）は、絶対パスならそれが優先され、相対パスなら `defaults` の
ディレクトリの後ろに連結され、無ければ `defaults` のものが使われます。*名前*と*型*
（分け方は [`pathname-name`](pathname-name.md)、[`pathname-type`](pathname-type.md) と
同じ）は 1 つずつ補われ、`pathname` に無いものだけが `defaults` から取られます。

| 呼び出し | 結果 |
|------|--------|
| `(merge-pathnames "z.q" "d/y.txt")` | `#P"d/z.q"` |
| `(merge-pathnames "z" "d/y.txt")` | `#P"d/z.txt"` |
| `(merge-pathnames "e/" "d/y.txt")` | `#P"d/e/y.txt"` |
| `(merge-pathnames (make-pathname :type "x") "d/y.txt")` | `#P"d/y.x"` |

`defaults` を省略すると `*default-pathname-defaults*`（初期値は `#P""`）に対してマージ
され、初期値のままなら `pathname` はそのまま返ります。

ライブラリが、以前に計算したディレクトリからの相対でファイルを指名するのはこの方法です
（たとえば自分のソースの隣にあるデータファイル）。`uiop:merge-pathnames*` は同じマージの
ASDF/UIOP 側の綴りです。

```lisp
(merge-pathnames "zoneinfo/" "/opt/local-time/")   ; => #P"/opt/local-time/zoneinfo/"
```

## バックエンドサポート

4 つすべてのバックエンドで動作します。rontolisp のソースによる 1 つの定義があり、
参照されたときにプログラムへ差し込まれます。
