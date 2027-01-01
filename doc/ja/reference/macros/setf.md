# setf

`(setf place value [place2 value2 ...])`

汎用的な代入です。`value` を `place` で指定した場所に格納し、その値を返します。単純な変数のほかに、サポートされる place としてリストのアクセサ `car`、`cdr`、`nth`、`first` から `fourth`、`rest`、および `caXXXr` の合成、さらに `elt` (実行時にリスト/文字列/ベクタをディスパッチします。リストのセルとベクタ ([`make-string`](../functions/make-string.md) で確保した可変バッファを含む) はその場で書き換えられますが、文字列リテラルは [`(setf (char ...))`](../functions/char.md) と同様に作り直して再束縛されるため、place は**変数**でなければならず、書き込み前に作ったエイリアスは古い内容を見続けます) があり、既存の構造の特定のスロットをその場で変更できます。適切なプリミティブな変更操作（`rplaca`／`rplacd` など）に展開されます。place の部分フォームは値より先に評価されるため、末尾収集イディオム `(setf (cdr tail) (setf tail (list x)))` は古い tail に連結します。

```lisp
(let ((x (list 1 2 3))) (setf (second x) 99) x) ; => (1 99 3)
```

複数の place/value ペアは逐次的に代入され (後のペアは前のペアの効果を参照できます)、最後の値が返されます。

```lisp
(let ((x (list 1 2 3))) (setf (car x) 9 (second x) 8) x) ; => (9 8 3)
```

`(setf (getf place indicator) value)` はプロパティリストに書き込みます。指示子に対応するセルが既にあればその**値セル**を直接書き換え (同じリストのエイリアスからも更新が見えます)、なければ対を先頭に cons して結果を `place` へ書き戻します。place の 3 番目の部分フォームは `getf` のデフォルト値であり、評価はされますが書き込まれません。

```lisp
(let ((p (list :a 1))) (setf (getf p :b) 2) p) ; => (:B 2 :A 1)
```

`(setf (values place...) form)` は、各 place の部分フォーム、`form` の順に評価し、`form` の値を 1 つずつ各 place に格納して（足りない分は nil）、place と同じ個数の値を返します。

```lisp
(let (q r) (list (multiple-value-list (setf (values q r) (floor 17 5))) q r)) ; => ((3 2) 3 2)
```

組み込みの place のほかに、`defstruct` のアクセサ、CLOS の `:accessor`、そしてユーザー定義の *setf 関数* (`(defun (setf name) ...)`、または総称関数版の `(defmethod (setf name) ...)` — [defmethod](../special-forms/defmethod.md) 参照) も place になります。`(setf (name arg...) value)` は新しい値を先頭にして書き込み関数を呼び出します。評価の順序は place の引数が先（左から右）で、値はその後です。setf 関数の定義については [defun](../special-forms/defun.md) を参照してください。どの定義も place にしていない演算子の place も、同じく `(setf name)` 関数の呼び出しになり、Common Lisp と同様にフォームの実行時に関数を探します。関数はファイルの後方で定義しても、`(setf (fdefinition '(setf name)) fn)` で設定してもかまいません。関数がなければ、そのフォームは `(setf name)` を名前とする `undefined-function` を通知します（コンパイラはコンパイル時に警告します）。サポートされた place ではない Common Lisp の標準名、たとえば `(setf (length x) 3)` は、フォームの展開時に拒否されます（`setf does not support place: LENGTH`）。`(setf (apply #'name arg...) value)` は同じ関数を `apply` で呼び出し、新しい値を展開される引数の前に渡します。`name` は `#'name` と書く必要があり、標準名のうちこの形で place になるのは `aref`、`svref`、`bit`、`sbit` です。 `(setf (symbol-function 'name) fn)` / `(setf (fdefinition 'name) fn)` はグローバルな関数定義をインストールします（[symbol-function](../functions/symbol-function.md) 参照）。

```lisp
(defvar *mode* :xml)
(defun (setf my-mode) (m) (setq *mode* m))
(setf (my-mode) :html5)
*mode* ; => :HTML5
```

標準のアクセサにも、新しい値を先頭の引数に取る `(setf name)` 関数があります: `car` をはじめとするすべての `c...r`、`first` から `tenth`、`rest`、`nth`、`elt`、`aref`、`svref`、`row-major-aref`、`char`、`schar`、`bit`、`sbit`、`fill-pointer`、`gethash`、`get`、`slot-value`、`symbol-value`、`symbol-plist`、`symbol-function`、`fdefinition`、`macro-function`、`compiler-macro-function`、`find-class`、`class-name`、`documentation`、`readtable-case`、`logical-pathname-translations`。このうち `class-name` と `documentation` のものは総称関数です: プログラムが `(setf class-name)` や `(setf documentation)` に定義したメソッドは、その場所への `setf` でも動きます。

```lisp
(let ((v (vector 1 2 3)))
  (mapc #'(setf svref) '(:a :b) (list v v) '(0 2))
  v) ; => #(:A 2 :B)
```
