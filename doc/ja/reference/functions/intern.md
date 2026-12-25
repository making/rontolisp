# intern

`(intern string [package])`

`package`(省略時は**カレントパッケージ**、Common Lisp の `*package*` の意味論)において `string` を名前とするシンボルを返します(ケース変換なし)。アクセス可能なシンボルはそのホームの綴りを保ち、未知の名前はそのパッケージのシンボルになり、**メンバーテーブルに記録されます**。以降の [`find-symbol`](find-symbol.md) はそれを返し、[`do-symbols`](../macros/do-symbols.md) はそれを列挙します。rontolisp のシンボルは名前で比較されるため、結果はクォートされたリテラルを含め同じ綴りのどのシンボルとも `eq` になります — これにより、`(in-package p)` の下でのマクロ時の `(intern (concatenate ...))` がそのファイル内のリテラルな `defun` と同じ関数を指せます。すでにパッケージ修飾を含む文字列 (`"LIB:WIDGET"`。コロンは 1 つでも 2 つでも同じ) は、その文字列全体を名前とする新しいシンボルではなく、その修飾が指すシンボルを返します。そのため実行時に得られた正規の綴り — 例えば [`type-of`](type-of.md) がクラスから読み取る型名 — はそのまま往復します。`(intern name :keyword)` はキーワードを作り、パッケージ引数は任意のパッケージ指定子 — キーワード、文字列、変数に保持されたパッケージ値 — を受け付けます。存在しないパッケージは [`package-error-package`](package-error-package.md) が指定子である `package-error` を通知し、何も作りません。`find-symbol` と同様、第 2 の値としてインターン**前**にその名前が持っていたアクセス可能性ステータスを返します(新しい名前では Common Lisp と同じく `nil`)。関数オブジェクト `#'intern` も同じ省略可能なパッケージを受け取り、同じ 2 つの値を返します。 名前 `"T"` と `"NIL"` はすべてのバックエンドで `t` と `nil` そのものを返します — この 2 つはその綴りのシンボルではなく、単一のオブジェクトです。

Common Lisp からの相違点: コンパイル系バックエンドでは、読み込み/コンパイル時パッケージへのパッケージ修飾付き `intern` はシンボルの綴りを生成します。コンパイルされたプログラムの `defpackage` では、エクスポートしていない名前は内部綴り `PKG::NAME` になってダブルコロンのリテラルと `eq` になり、エクスポートした名前は `PKG:NAME` になります。計算された指定子が組み込みパッケージ(`uiop`、`bordeaux-threads` など)を指すときは `PKG:NAME` を生成し、プログラムに内部シンボル `PKG::NAME` があればそれを返します。修飾を含む文字列も、コロンの数にかかわらず、プログラムにあるシンボルを返します。プログラムのどこにもない名前は、与えられたコロンの数のままのシンボルになります(インタプリタでは、パッケージがエクスポートしていない名前はコロン 2 つの綴りになります)。新しい名前の第 2 の値は、`cl-user` とプログラムが定義したパッケージではインタプリタと同じく `nil` で、以降の [`find-symbol`](find-symbol.md) はその名前を返します。組み込みパッケージ、そのほか `find-symbol` がどの名前にもシンボルを生成する場所では、`nil` ではなく生成した綴りのステータス(組み込みパッケージでは `:external`、それ以外は `:internal`)になります。1 引数形式の第 2 の値は、呼び出しを多値フォームが直接含むときに正しく読めます。呼び出しの値を返す関数を経由すると `:internal` になります。パッケージがすでに届く名前は、[`find-symbol`](find-symbol.md) と同じくそのシンボルを返します: インポート、再エクスポート、`:use` で継承したシンボル(`cl` を通じて届く標準名を含む)、`defpackage` が記録したメンバー(`:shadow`、`:intern`)です。プログラムが [`make-package`](make-package.md) で作ったパッケージはすべてのバックエンドでメンバーテーブルを持ち、そこへの intern はインタプリタとまったく同じようにメンバーを記録します。

文字列でない値は、演算子名を付けた `type-error` を通知します(`INTERN: The value 5 is not of type STRING`)。wasm-GC バックエンドでは捕捉フォームを含むプログラムの場合に限り、含まなければ引数を検査しません。

```lisp
(intern "hello") ; => |hello|
```

```lisp
(defpackage :in-std (:use :cl))
(funcall (intern (string-upcase "list") :in-std) 1 2) ; => (1 2)
```

```lisp
(eq (intern "foo") 'foo) ; => NIL
```

```lisp
(list (eq (intern "T") t) (eq (intern "NIL") nil)) ; => (T T)
```

```lisp
(defvar *level* 7)
(symbol-value (intern "*LEVEL*")) ; => 7
```

```lisp
(defpackage :evt (:use :cl) (:export :fire))
(in-package :evt)
(defun fire (x) (list :fired x))
(in-package :cl-user)
(funcall (intern "FIRE" :evt) 7) ; => (:FIRED 7)
```

```lisp
(defpackage :in-int (:use :cl) (:export :run))
(list (eq (intern "HELPER" :in-int) 'in-int::helper)
      (eq (intern "RUN" :in-int) 'in-int:run)) ; => (T T)
```

```lisp
(make-package :in-demo :use nil)
(find-symbol "FRESH" :in-demo) ; => NIL
(multiple-value-list (intern "FRESH" :in-demo)) ; => (IN-DEMO::FRESH NIL)
(multiple-value-list (intern "FRESH" :in-demo)) ; => (IN-DEMO::FRESH :INTERNAL)
(multiple-value-list (find-symbol "FRESH" :in-demo)) ; => (IN-DEMO::FRESH :INTERNAL)
```

```lisp
(handler-case (intern "X" "NO-SUCH-PKG")
  (package-error (e) (package-error-package e))) ; => "NO-SUCH-PKG"
```
