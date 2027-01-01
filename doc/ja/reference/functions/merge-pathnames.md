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

ファイルのパスを受け取る演算子は、どれも同じマージをしてから動作します。対象は
[`open`](open.md)、[`with-open-file`](../macros/with-open-file.md)、[`load`](load.md)、
[`probe-file`](probe-file.md)、[`truename`](truename.md)、[`directory`](directory.md)、
[`file-write-date`](file-write-date.md)、[`delete-file`](delete-file.md)、
[`rename-file`](rename-file.md)、[`ensure-directories-exist`](ensure-directories-exist.md)
と、これらを使う `uiop` の関数です。そのため、この変数をディレクトリに束縛すると、
相対パスの名前はそのディレクトリのファイルを指します。

```console
(let ((*default-pathname-defaults* #P"/var/app/"))
  (with-open-file (s "app.log")
    (read-line s)))   ; /var/app/app.log を読む
```

パスとして渡したファイルストリームはマージしません。そのパスは、ファイルを開いたときに
マージ済みだからです。プログラムが読み込んだほかの言語のファイル関数は、変数の値に
かかわらず、相対パスをワーキングディレクトリから解決します。例外は Scheme の
`file-exists?` で、これはマージします。コンパイル出力で演算子がマージするのは、
プログラム自身がこの変数を束縛または代入しているか、変数の名前をクォートしているとき
です。実行時に読み込むファイルや、プログラムが読み取って評価するテキストの中だけにある
束縛は、演算子に反映されません。

ライブラリが、以前に計算したディレクトリからの相対でファイルを指名するのはこの方法です
（たとえば自分のソースの隣にあるデータファイル）。`uiop:merge-pathnames*` は同じマージの
ASDF/UIOP 側の綴りです。

```lisp
(merge-pathnames "zoneinfo/" "/opt/local-time/")   ; => #P"/opt/local-time/zoneinfo/"
```

## バックエンドサポート

4 つすべてのバックエンドで動作します。rontolisp のソースによる 1 つの定義があり、
参照されたときにプログラムへ差し込まれます。
