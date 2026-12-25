# export

`(export symbols &optional package)`

`symbols` (シンボル、またはそのリスト) を `package` (既定では現在のパッケージ) の**外部シンボル**にします。これにより [`use-package`](use-package.md) を通じて修飾なしで見えるようになり、コロン2つではなく1つで綴られます。`t` を返します。[`defpackage`](../special-forms/defpackage.md) の `:export` 節の実行時形式であり、[`unexport`](unexport.md) が逆操作です。

Common Lisp と同様、シンボルはエクスポート元のパッケージでアクセス可能でなければなりません。パッケージ自身のシンボルは常にアクセス可能ですが、他のパッケージがホームのシンボルはインポート済みか、use リストを通じて継承している必要があります -- 継承しているシンボルはエクスポートされると同時に存在する(インポートされた)ものになるため、このパッケージを use する側はホームのシンボルを継承します。2 種類の名前衝突も通知されます。同名の別のシンボルがすでにこのパッケージでアクセス可能な場合と、このパッケージを USE しているパッケージがすでに同名の自前のシンボル(シャドーイングでないもの)を持っている場合です。こうした失敗はいずれも捕捉可能な `package-error` で、存在しない `package` も同じです。シンボルでない値は `type-error` です。`unexport` はシンボルを存在させたまま外部でなくするだけで、継承しているシンボルには触れません。

コンパイル系バックエンドでは、トップレベルより下の呼び出しがアクセス可能性とパッケージ間の衝突を検査するのは、実行時にパッケージを作成・削除するプログラム (`make-package`、`delete-package`、`rename-package` の参照があるもの) だけです。検査の対象は、プログラムが作ったパッケージと、読み込み/コンパイル時パッケージでのシンボルのアクセス可能性です。それ以外のプログラムでは、パッケージの存在を含めて引数を検査し、`t` を返します。リテラルなトップレベル呼び出しは消費時に検査され、失敗するとコンパイルが止まります。プログラムが実行時に作るパッケージに対するものは、実行時に検査されます。

ここではパッケージは読み込み/コンパイル時に解決されるため ([パッケージ](../packages.md) を参照)、リテラルなトップレベル呼び出しは `in-package` と同様にコンパイル時に消費され、それ以降のフォームに対して効力を持ちます。これがすべてのバックエンドで動作する理由です。マクロがトップレベルで展開した呼び出しも同様で、展開先の `progn` のメンバーも含みます。Common Lisp はそれらのメンバーをトップレベルフォームとして処理するためです (cl-annot の `@export` は `(progn (export 'name) definition)` に展開されます)。実行時に計算する呼び出し (実行時に構築したシンボルリスト) はインタプリタで動作し、プログラムが [`make-package`](make-package.md) で作ったパッケージについてはメンバーテーブルがエクスポートを記録するため、すべてのバックエンドで動作します。

export が変えるのは*アクセス可能性*だけなので、公開する定義の前でも後でも構いません。関数を定義してファイルの末尾で export するという Common Lisp の日常的な書き方が動作します。

```lisp
(defpackage #:greeter2 (:use #:cl))
(in-package #:greeter2)
(export '(hello))
(defun hello () "hi")
(in-package #:cl-user)
(greeter2:hello) ; => "hi"
```

```lisp
(defpackage #:greeter3 (:use #:cl))
(defun greeter3::hi () "hi")
(export '(greeter3::hi) :greeter3)
(greeter3:hi) ; => "hi"
```

```lisp
(make-package :exp-demo :use nil)
(export (intern "PUB" :exp-demo) :exp-demo) ; => T
(multiple-value-list (find-symbol "PUB" :exp-demo)) ; => (EXP-DEMO::PUB :EXTERNAL)
(handler-case (export 'not-mine :exp-demo) (package-error (c) (package-error-package c))) ; => :EXP-DEMO
```

`export` より*前*に書いた参照は、Common Lisp と同様にエラーです。その時点ではまだ外部シンボルではありません。

1点の相違: 最初に名前が現れた後で export されたシンボルは、コロン2つ (`greeter3::hi`) で表示されます。ここでは修飾子は表示時に計算されるのではなく、シンボルに保持されているためです。どちらの綴りも同じシンボルを指します。
