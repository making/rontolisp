# macroexpand-1

`(macroexpand-1 form)`

`form` の演算子がユーザーマクロ([`defmacro`](../special-forms/defmacro.md) で定義)または組み込みマクロの場合に 1 段階だけ展開し、それ以外の場合はフォームをそのまま返します。展開されるのはトップレベルの演算子だけで、サブフォームには手を付けません。展開するのは [`macro-function`](macro-function.md) が非 nil を返す演算子と正確に同じです: `(return 1)` は `(RETURN-FROM NIL 1)` に展開され、関数呼び出しである `(typep x 'integer)` はそのまま返ります。`handler-case`、`handler-bind`、`restart-case`、`restart-bind`、`check-type`、`assert`、`ccase`、`ctypecase` と、rontolisp が特殊形式として実行する定義形式は内部フォームに展開されます。コードウォーカーがそれをどこに出力しても元のフォームとして実行されます: `(handler-case f (error (c) c))` は `(%HANDLER-CASE F 'ERROR #'(LAMBDA (C) C))`、`(handler-bind ((error h)) f)` は `(%HANDLER-BIND 'ERROR H F)`、`(ccase p ((1 2) a))` は `(%CCASE P '(1 2) #'(LAMBDA NIL A))`、`(check-type p string)` は `(%CHECK-TYPE P 'STRING "The value of P")`、`(defun f (x) x)` は `(%DEFUN 'F #'(LAMBDA (X) (BLOCK F X)))`、`defmacro`、`defvar`、`defparameter`、`defconstant`、`defclass`、`defgeneric`、`defmethod`、`defstruct`、`defsetf`、`deftype`、`defpackage`、`define-condition`、`define-symbol-macro`、`define-setf-expander`、`define-compiler-macro`、`in-package` は `(%DEFINITION 'form)` になります。`(multiple-value-list f)` は `(MULTIPLE-VALUE-CALL #'LIST F)` に、`(nth-value n f)` は `(NTH N (MULTIPLE-VALUE-LIST F))` に展開されます。`multiple-value-bind` は、変数を `&optional` パラメータとして持つ `lambda` に対する `multiple-value-call` に展開されます。`typecase` と `etypecase` は、プログラムが定義できる型と、プログラムがサブタイプを定義できる型を `typep` で判定します。コードウォーカーが出力した `error` や `standard-object` の節は、プログラムが定義したコンディションやクラスのインスタンスも受け取ります。`vector` や `pathname` のように、標準の述語では判定できない型も `typep` で判定します。複数の場所への `setf` は場所ごとの `setf` に展開されます。スロット、プロパティ、ハッシュテーブル、配列の要素のように、標準の演算子では書き込めない場所への `setf` は、これも内部フォームに展開されます: `(setf (slot-value o 'n) v)` は `(%SETF 'SLOT-VALUE O 'N V)` になります。

2 番目の値は Common Lisp の `expanded-p` フラグです: `(multiple-value-list (macroexpand-1 '(unless c x)))` は `((IF C NIL X) T)` になります。シンボルマクロを名指すシンボルは展開形に展開されます。束縛が保持するオブジェクトそのものなので、マクロがそこへ書き込み、後のマクロがそれを読むことができます。環境引数は nil か、マクロの `&environment` パラメータが保持する値です。後者はそのマクロの呼び出し位置でスコープにある [`symbol-macrolet`](../macros/symbol-macrolet.md) の名前を参照し、前者は [`define-symbol-macro`](../special-forms/define-symbol-macro.md) の名前だけを参照します。`macrolet` のマクロはどちらでも見つかります。

コンパイルパスでコンパイル時に展開結果へ畳み込まれるのは**リテラル**のクォートされた引数だけです。計算された引数はコンパイル済みプログラムに届き、そこでは持ち込まれた行テーブルから展開します: 実行中に定義されたマクロ([`(setf macro-function)`](macro-function.md) や評価された `defmacro`)、`when`・`unless`・`cond`・`and`・`or`・`lambda`・`setf` を含む `eval` の表の組み込みマクロ、そして残っているライブラリ関数が引用データを評価・コンパイルしてその名前を綴るライブラリのマクロ(プログラムが `macroexpand` や `macroexpand-1` を実行時に呼ぶ場合はその引用データが綴るライブラリのマクロ)です。それ以外のフォームはそのまま返して `expanded-p` は nil になり、表が答えないマクロの呼び出しには `macroexpand-1: a compiled program cannot expand a macro at run time` をシグナルします。これは [`macro-function`](macro-function.md) のスタブがそこで返すのと同じ答えで、「展開されなくなるまで展開する」という定番のループがどのバックエンドでも停止するのはこのためです。

組み込みの反復マクロは、コードウォーカーが読める標準の演算子に展開します。`dolist`、`dotimes`、`do`、`do*`、`loop`、`prog` は `block` と `tagbody` を返します。`*macroexpand-hook*` は渡された展開関数を呼び出します。これを通して呼ぶ展開関数のためのもので、ここでの展開はこの変数を参照しません。

```lisp
(macroexpand-1 '(unless c x)) ; => (IF C NIL X)
```

```lisp
(defmacro my-when (test &body body)
  `(if ,test (progn ,@body) nil))
(macroexpand-1 '(my-when (> 2 1) 'a 'b)) ; => (IF (> 2 1) (PROGN 'A 'B) NIL)
```

マクロでないフォームはそのまま返されます:

```lisp
(macroexpand-1 '(+ 1 2)) ; => (+ 1 2)
```
