# find-symbol

`(find-symbol string [package])`

[`intern`](intern.md) と似ていますが新しく作りません。`package`(省略時はカレントパッケージ)がその名前で**アクセス可能**にしているシンボルを返し、なければ nil を返します。アクセス可能とは、パッケージに**存在する**シンボル([`intern`](intern.md)・[`export`](export.md)・[`import`](import.md)・[`shadowing-import`](shadowing-import.md)・[`shadow`](shadow.md) がメンバーテーブルに記録したもの、あるいはそのパッケージの下で行われた定義 -- `defun` はインターンです)、use しているパッケージから**継承した**シンボル(そのパッケージのエクスポート)、`cl` を通じて届く標準名、キーワードのいずれかです。Common Lisp と同じく、シンボルは読まれた時点でインターンされます: ソースがそのパッケージの下で読んだ名前(引数名、クォートされたデータ、別の場所で書かれた `pkg::name`)は、それを読んだフォーム以降そのパッケージに存在します(エクスポートされていなければ `:internal`)。`(find-symbol (string (car form)) pkg)` で分岐するマクロはこれを前提にしています。[`unintern`](unintern.md) が取り除いた名前はもはやパッケージ自身のものではありません。パッケージを指さない指定子(`nil` を含む)は、Common Lisp と同じく [`package-error-package`](package-error-package.md) が指定子である `package-error` を通知します -- オプションのシステムを調べるときは先に [`find-package`](find-package.md) で確かめます。

文字列でない値は、演算子名を付けた `type-error` を通知します(`FIND-SYMBOL: The value 5 is not of type STRING`)。wasm-GC バックエンドでは捕捉フォームを含むプログラムの場合に限り、含まなければ引数を検査しません。

Common Lisp との差異: コンパイルバックエンド(JVM/WASM)でも、プログラムが定義したパッケージ(プログラム自身の `defpackage`、またはロードしたシステムの `defpackage`)は、名前とパッケージの書き方によらずインタプリタと同じ答えを返します: パッケージが持つ名前にはそのシンボルを、持たない名前には `nil` とステータス `nil` を返します。パッケージが持つのは、ソースがそのパッケージの下で読んだ名前(引数名、クォートされたデータ、別の場所で書かれた `pkg::name`)、定義が読まずに導出する名前(`defstruct` のコンストラクタ、コピー関数、述語、アクセサ)、インポートまたは継承した名前(`cl` を通じて届く標準名を含みます。そうした探索を持つプログラムは標準名の表を持ちます)、プログラムの実行中に [`intern`](intern.md) が作った名前です。コンパイルされたプログラムが持つ表は最初からプログラム全体のものなので、後ろのフォームが読む名前は、そのフォームが実行される前でも見つかります。それ以外の場所では、何も答えない名前から今もシンボルが**生成**されます。`cl-user` では、計算された名前は常にシンボル(`:internal`)になり(`cl` そのものを探す場合も同じで、標準の名前一覧とは照合されず `:external` になります)、リテラルの名前はコンパイル時に cl シンボル、プログラムが読んだ名前、プログラム自身の `defun` に対して畳み込まれます -- 実行中に定義された変数やマクロはそこからは見えません(インタプリタは生きたイメージを調べます)。事前登録のパッケージ(`uiop`、`bordeaux-threads`、`closer-common-lisp`)では、計算された名前は `PKG:NAME`(`:external`)を作り、[`intern`](intern.md) と同じく、プログラムにその名前の内部シンボルがあればそれを返します。プログラム自身のパッケージでも、コンパイラがその中身をすべては知らない場合はシンボルを生成します(`PKG::NAME`、`:internal`): 実行中にクラスをリンクする JVM プログラム(フォームを評価する Clojure プログラム)の場合と、処理系自身のソースがそのパッケージの下で名前を読む場合です。1 引数形式で計算された標準名のステータスは、多値フォームがその場で読むか、プログラムが別の理由で標準名の表を持つかしない限り `:internal` のままです。プログラムが [`make-package`](make-package.md) で作ったパッケージは、すべてのバックエンドでメンバーテーブルを持ちます。マクロ本体での探索はコンパイル中に実行されるので、インタプリタと同じものが見えます。関数オブジェクト `#'find-symbol` も同じ 2 つの値を返します。コンパイルバックエンドではその引数は計算された値として扱われます。

パッケージに `common-lisp`(または `cl`)を渡した場合、答えは**標準の**名前一覧になります。CLHS 11.1.2.1 によりこのパッケージは 978 個の標準名すべてをエクスポートするので、rontolisp がその演算子を実装しているかどうかに関わらず名前は見つかります。エクスポートされていることと定義されていることは別の話です -- そうした名前に対して `fboundp`・`macro-function`・`special-operator-p` は依然として `nil` を返し、呼び出せば `undefined-function` が通知され、プログラム側で `defun` することもできます。`cl` を use するパッケージはそれらの名前を同じように継承し(`:inherited`)、`t` と `nil` はそれ自身として返ります。

第 2 の値はそのパッケージにおける ANSI のアクセス可能性ステータス — `:external`、`:inherited`、`:internal`、あるいはパッケージがその名前を提供しないときは `nil` — を返します。2 つの値は同時に `nil` になります:

```lisp
(multiple-value-list (find-symbol "CAR" 'common-lisp)) ; => (CAR :EXTERNAL)
```

```lisp
(multiple-value-list (find-symbol "CAR")) ; => (CAR :INHERITED)
```

```lisp
(find-symbol "car") ; => NIL
```

```lisp
(find-symbol "cond") ; => NIL
```

```lisp
(find-symbol "no-such-name") ; => NIL
```

```lisp
(defun greet (n) n)
(find-symbol "greet") ; => NIL
```

```lisp
(and (find-package :simple-date) (find-symbol "TIMESTAMP" :simple-date)) ; => NIL
```

```lisp
(handler-case (find-symbol "X" "NO-SUCH-PKG")
  (package-error (e) (package-error-package e))) ; => "NO-SUCH-PKG"
```

```lisp
(multiple-value-list (find-symbol "FUNCTION-KEYWORDS" 'common-lisp)) ; => (FUNCTION-KEYWORDS :EXTERNAL)
```

```lisp
(fboundp 'function-keywords) ; => NIL
```

```lisp
(defpackage :fs-demo (:use :cl))
(multiple-value-list (find-symbol "CAR" :fs-demo)) ; => (CAR :INHERITED)
(find-symbol "NEVER-INTERNED" :fs-demo) ; => NIL
(eq (find-symbol "T" :fs-demo) t) ; => T
```

```lisp
(defpackage :fs-read (:use :cl))
(in-package :fs-read)
(defun op-kind (form) (case (car form) (add :sum) (t :other)))
(in-package :cl-user)
(multiple-value-list (find-symbol "ADD" :fs-read)) ; => (FS-READ::ADD :INTERNAL)
```

```lisp
(defpackage :fs-own (:use :cl))
(in-package :fs-own)
(defstruct pt x)
(in-package :cl-user)
(defun fs-find (a b) (multiple-value-list (find-symbol (concatenate 'string a b) :fs-own)))
(fs-find "MAKE-" "PT") ; => (FS-OWN::MAKE-PT :INTERNAL)
(fs-find "MAKE-" "LINE") ; => (NIL NIL)
(multiple-value-list (intern "LINE" :fs-own)) ; => (FS-OWN::LINE NIL)
(fs-find "LI" "NE") ; => (FS-OWN::LINE :INTERNAL)
```

```lisp
(defpackage :fs-std (:use :cl))
(multiple-value-list (find-symbol (string-upcase "car") :fs-std)) ; => (CAR :INHERITED)
```

```lisp
(defpackage :fs-lib (:use) (:export #:helper))
(defpackage :fs-app (:use :cl :fs-lib))
(multiple-value-list (find-symbol "HELPER" :fs-app)) ; => (FS-LIB:HELPER :INHERITED)
(eq (intern (string-upcase "helper") :fs-app) 'fs-lib:helper) ; => T
```
