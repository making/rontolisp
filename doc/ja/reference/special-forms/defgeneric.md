# defgeneric

`(defgeneric name (param...) option...)`

総称関数を定義し、それを返します。[`add-method`](../functions/add-method.md) とその仲間を使うプログラムではメタオブジェクト、それ以外では `#'name` が返す関数です。メソッドは [`defmethod`](defmethod.md) で追加します。指定子は**任意の**必須引数に書け、呼び出しは最も特定的なマッチするメソッドを実行します（引数は左優先でランク付け）。マッチするメソッドがなければエラーを通知します。`defgeneric` は省略可能で、最初の `defmethod` が暗黙に総称関数を作りますが、`defgeneric` を書くと全メソッドが合同であるべきラムダリストを宣言できます（[defmethod](defmethod.md#lambda-list-congruence)）。既存のメソッドが合同でない `defgeneric` は `program-error` を通知し、総称関数は元のまま残ります。`defgeneric` を再評価すると、以前の `(:method ...)` 節が定義したメソッドは取り除かれます。コンパイルパスでは `defgeneric` はトップレベル以外の位置でもサポートされます。`let`/`let*` の本体の中（`(:method ...)` 節はその束縛を閉じ込められます）、条件式、ループ、関数本体の中のいずれでもかまいません。同じ名前の 2 回目の `defgeneric` で必須引数の数を変えられるのは、それより前のフォームが最初の定義を呼び出しえない場合だけです。それ以外ではビルドが拒否されます。総称関数は通常の関数なので `#'name` や `funcall` が使えます。呼び出しは引数を評価した後の総称関数を実行するので、引数が定義したクラスやメソッドもその呼び出しに加わります。 `name` には setf 関数名 `(setf reader)` も書けます（[defmethod](defmethod.md) 参照）。

ラムダリストは必須引数の後に `&optional`/`&rest`/`&key` を続けられ（ディスパッチャは末尾を選択されたメソッドへ転送します）、インラインの `(:method [qualifier] (param...) body...)` 節で `defgeneric` 内にメソッドを定義できます。`(:documentation "...")` は記録して無視され、`(declare ...)` も無視されます。`(:argument-precedence-order param...)` は必須引数の特定子を比較する順序を、優先度の高いものから指定します(既定は左から順)。`(:argument-precedence-order y x)` なら、適用可能な 2 つのメソッドのうち `y` の特定子がより特定的なほうが先に実行されます。`(:generic-function-class C)` と `(:method-class C)` は総称関数とそのメソッドのメタオブジェクトのクラスを指定します([`add-method`](../functions/add-method.md) を参照)。

`(:method-combination NAME [:most-specific-first | :most-specific-last])` は CLHS の**短形式**メソッド結合 — `progn`、`and`、`or`、`+`、`list`、`nconc`、`append`、`max`、`min` — を選択します。この場合、有効メソッドは「結合名を修飾子に持つ適用可能なすべてのメソッド」をその演算子で結合したものになり、順序は特定的なものから先（`:most-specific-last` を指定すると逆順）です。`:around` メソッドは通常どおり結合結果全体を包みます。結合が認識しない修飾子を持つメソッド（結合名のないプライマリや `:before`/`:after`）は定義された位置で追加され、適用されるメソッドにそれが含まれる呼び出しでエラーをシグナルします。適用できるプライマリメソッドがない呼び出しは、どの `:around` メソッドも実行される前にエラーをシグナルします（CLHS 7.6.4–7.6.6）。プライマリメソッドは結合名を修飾子として持ちます: `(defmethod encode-slots progn ((o point)) ...)`。

```lisp
(defclass shape () ())
(defclass square (shape) ())
(defgeneric describe-parts (x) (:method-combination list))
(defmethod describe-parts list ((x shape)) 'shape)
(defmethod describe-parts list ((x square)) 'square)
(describe-parts (make-instance 'square)) ; => (SQUARE SHAPE)
```

[`define-method-combination`](../macros/define-method-combination.md) で定義したコンビネーションも同じように引数付きで選べます。`standard` は既定のものを指します。その他のオプションは、定義が実行される位置で `program-error` をシグナルします。`:method` と `declare` 以外のオプションを 2 度書くこと、必須パラメータを 1 度ずつ挙げていない `:argument-precedence-order`、存在しないコンビネーションも同じです。標準のマクロと特殊オペレータの名前（`when`、`if` など）は総称関数の名前にできません。その名前の `defgeneric` と `defmethod` も `program-error` です。

```lisp
(defgeneric area (shape)
  (:documentation "The area of a shape."))
(defmethod area (shape) 0)
(defmethod area ((shape (eql :unit-square))) 1)
(list (area :unit-square) (area :dot) (funcall #'area :unit-square)) ; => (1 0 1)
```

適用可能なメソッドがない総称関数の呼び出しはエラー（`No applicable method: G on INTEGER`）を通知するため、ここでは実行例ではなく静的に示します:

```console
(defgeneric g (x))
(g 1)
```
