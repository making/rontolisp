# asdf:find-system

`(asdf:find-system name &optional (error-p t))`

指定した名前のシステムの**システムメタオブジェクト**を返します。これは
[`asdf:system`](asdf-component-name.md) クラス
（`:class :package-inferred-system` のシステムでは
`asdf:package-inferred-system`）の CLOS インスタンスです。インスタンスは名前ごとに
メモ化され、繰り返し呼び出しても**同じオブジェクト**（`eq`）が返ります。本物の ASDF
と同じ振る舞いです。コンポーネントオブジェクトをそのまま渡すと、それ自身が返ります。
`name` は文字列・キーワード・シンボルの指示子です（シンボルは小文字化され、文字列は
そのまま使われます）。

どこにも登録されていない名前は、インタプリタではロードと同じ順で探索します
([`asdf:*system-definition-search-functions*`](asdf-system-definition-search-functions.md))。`.asd` を実行して、
そこで定義されたものを登録します。ダウンロードはしません。ロードするのは、定義が名指すクラスを
定義している `:defsystem-depends-on` のシステムだけです。それでも不明な名前は
`asdf:missing-component` を通知しますが、`error-p` が nil のときは `nil` を返します。これはライブラリが
使うプローブの形 (`load-system` を `(asdf:find-system name nil)` でガードする形) です。`.asd` の
ロード中のエラーは `asdf:load-system-definition-error` になります。

インスタンスの背後にあるコンポーネントモデルは本物の ASDF のものです。
`asdf:component`、`asdf:child-component` / `asdf:parent-component`、
`asdf:module`、`asdf:system`、`asdf:package-inferred-system`、
`asdf:source-file`、`asdf:cl-source-file`、`asdf:static-file` はスロット名も本物の ASDF と
同じで、どのバックエンドでも本物の CLOS クラスなので、それらに対する `typep`、`typecase`、`defmethod` の
特定化子はすべて動作します。

```lisp
(asdf:defsystem :demo :components ((:file "main")))
(asdf:component-name (asdf:find-system :demo)) ; => "demo"
```

```lisp
(asdf:defsystem :demo2 :components ((:file "main")))
(eq (asdf:find-system :demo2) (asdf:find-system "demo2")) ; => T
```

## バックエンドサポート

4 つすべてのバックエンドで動作します。インタプリタは生きたシステムレジストリから
答えます。コンパイルされたプログラムはコンパイル時にスプライスされたレジストリを
持ち運ぶため、`find-system` はプログラムが読み込んだシステム（および `.asd` が宣言した
すべての `defsystem`）を、そのロードより前でも正確に知っています。

トップレベルの `(asdf:find-system NAME)` は、名前がリテラルで `error-p` がなければ、単独でも
`defvar` や `defparameter` の値でも、コンパイル時に `.asd` を読み、インタプリタがそこでロードする
`:defsystem-depends-on` のシステムをスプライスします。ロードより前にある、ネストした呼び出しや
計算された名前の呼び出しは何もスプライスしません。システムのクラスを `:defsystem-depends-on` の
システムが定義している場合、そのような呼び出しは、クラスのメソッドがまだ実行されていない
インスタンスを返します。ロードの後の `find-system` は新しいインスタンスを返します。

リテラルの
`(asdf:system-source-directory (asdf:find-system 'lib nil))` はこれまで通り
コンパイル時にリテラルの名前文字列へ畳み込まれるため、同梱データファイルのイディオムに
実行時レジストリは不要です。
