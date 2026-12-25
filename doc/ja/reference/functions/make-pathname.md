# make-pathname

`(make-pathname &key directory name type defaults case)`

構成要素からパス名を組み立てます。`:directory` (Common Lisp のリスト形式 — `:absolute` または
`:relative` に続けて階層ごとに 1 つの構成要素 — かディレクトリのパス名文字列)、`:name`
(型を除いたファイル名)、`:type` (ドットを除いた拡張子) を指定します。

ディレクトリの構成要素には文字列のほか、Common Lisp が特別な階層に付けている
キーワードを書けます。`:up` / `:back` (`..`)、`:wild` (`*`、1 階層)、
`:wild-inferiors` (`**`、任意の階層数) です。`:name` と `:type` の `*` も `:wild` です。
`:directory` にリストの代わりに `:wild` を渡すと、任意のディレクトリ (`/**/`) になります。

```lisp
(namestring (make-pathname :directory (list :absolute "a" :wild-inferiors)
                           :name :wild :type "lisp"))   ; => "/a/**/*.lisp"
```

これは [`directory`](directory.md) がサブツリー全体を辿るときの pathspec であり、
[`translate-pathname`](translate-pathname.md) が変換元に取るワイルドカードでもあります。
`:host`、`:device`、`:version` は受け付けますが、パス名文字列にはそうした構成要素が
ないので捨てます。それ以外のキーワードや値のないキーワードは、`:allow-other-keys t` を
渡さない限り `program-error` を通知します。

`:case :common` は、指定された構成要素 (`:defaults` のものは対象外) を、
[`pathname-name`](pathname-name.md) が同じキーで返す綴りとして読みます。英字がすべて大文字か
すべて小文字のものは大文字と小文字を入れ替え、混在するものはそのまま使います。

```lisp
(make-pathname :directory (list :relative "SRC") :name "Main" :type "LISP" :case :common)   ; => #P"src/Main.lisp"
```

`:defaults` は、呼び出しで**指定されなかった**構成要素をすべて補いますが、これは
**構成要素ごとの補完であってマージではありません**。指定した構成要素は defaults の
ものと組み合わされるのではなく**置き換え**、明示的に指定した `nil` (`:name` と `:type` では
`:unspecific` も同じ) は「デフォルトを使う」ではなく「その構成要素なし」を意味します。
これが Common Lisp の規則であり、指定した `:directory` は defaults のディレクトリの下に
入れ子にはなりません。

| 呼び出し | 結果 |
|------|--------|
| `(make-pathname :name "b" :defaults "d/a.sql")` | `#P"d/b.sql"` |
| `(make-pathname :name "b" :type nil :defaults "d/a.sql")` | `#P"d/b"` |
| `(make-pathname :type "txt" :defaults "d/a.sql")` | `#P"d/a.txt"` |
| `(make-pathname :directory (list :relative "m") :name "b" :defaults "d/a.sql")` | `#P"m/b.sql"` |
| `(make-pathname :directory (list :absolute "u" "s") :name "b" :type "c")` | `#P"/u/s/b.c"` |

名前のない型だけのパス名 (`(make-pathname :type "x")`) は、名前が後から
[`merge-pathnames`](merge-pathnames.md) で補われるパス名であり、ドットファイル
`#P".x"` ではありません。名前文字列では名前の位置に NUL 文字が入るため、ファイル操作で
これに当たるファイルが見つかることはありません (SBCL の `namestring` はエラーになります)。

用途は隣接するファイルに名前を付けることです。[`pathname-name`](pathname-name.md) と
[`pathname-type`](pathname-type.md) がパス名文字列を分解する規則と、この関数が組み立てる
規則は同じものです。構成要素を置き換えるのではなく 2 つのパスを組み合わせたい場合は
[`merge-pathnames`](merge-pathnames.md) を使ってください。

```lisp
(make-pathname :name "20260101.down" :defaults "db/20260101.up.sql")   ; => #P"db/20260101.down.sql"
```

## バックエンドサポート

4 バックエンドすべてで、実行時の関数として動作します。rontolisp ソースで 1 つだけ
定義されています。コンパイル済みバックエンドでは、これに加えてキーワードと値がすべて
リテラルの呼び出しはビルド時にリテラルのパス名へ畳み込まれます
([`asdf:system-relative-pathname`](asdf-system-relative-pathname.md) の結果が成果物の
中で定数になるのはこのためです)。それ以外の呼び出し — 計算された `:defaults` や
`:name` など — は関数として実行されます。2 つの実装は同じ規則を実現しています。
