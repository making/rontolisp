# define-setf-expander

`(define-setf-expander name lambda-list body...)`

`(setf (name args...) value)` の展開方法を定義します。本体(通常はバッククォートを使うフォーム生成器)は展開時に実行され、ラムダリストにプレースの引数フォームが束縛された状態で、setf 展開の 5 値を [`values`](../functions/values.md) で返す必要があります: 一時変数、その値フォーム、ストア変数、ストアフォーム、アクセスフォームです。本体は `name` という名前のブロックの中にあり、定義が現れるレキシカル環境で評価されるため、定義を囲むローカル関数、ローカルマクロ、シンボルマクロ、`let` の束縛が見えます (コンパイル系のバックエンドでは、`let` の束縛は値が定数でプログラムが代入しないものに限ります)。ラムダリストはマクロのものと同じです。`&whole` はプレース全体を受け取り、パラメータにはパターンも書けます。`&environment` パラメータはプレースの位置で有効なシンボルマクロを保持し、[`get-setf-expansion`](../functions/get-setf-expansion.md) でサブプレースを展開するときに渡します。すべてのバックエンドで動作します(コンパイラは展開器をコンパイル時に実行します)。`setf` テンプレート内のシンボルは [`defmacro`](../special-forms/defmacro.md) と同様に定義側パッケージで解決されます。`name` がマクロでもあるとき、`setf` はマクロの展開ではなく展開器を使います。展開がそのような呼び出しである [`symbol-macrolet`](symbol-macrolet.md) の名前への `setf` も同じです。同じ名前のローカル関数やローカルマクロは展開器より優先されます。

プレースに書き込む標準の演算子は、どれも `name` が作るプレースを受け付けます: [`setf`](setf.md)、[`psetf`](psetf.md)、[`shiftf`](shiftf.md)、[`rotatef`](rotatef.md)、[`incf`](incf.md)、[`decf`](decf.md)、[`push`](push.md)、[`pushnew`](pushnew.md)、[`pop`](pop.md)、[`remf`](remf.md)、[`define-modify-macro`](define-modify-macro.md) のマクロです。`getf`、`the`、`ldb`、`mask-field`、`values` のプレースの中に書いても同じです。`uiop:appendf` と `uiop:latest-timestamp-f`、および [`ccase`](ccase.md)、[`ctypecase`](ctypecase.md)、[`check-type`](check-type.md)、[`assert`](assert.md) の `store-value` リスタートも受け付けます。読み取りにはアクセスフォームを使うため、プレースと同名の関数は不要です。`check-type` だけは、プレースをフォームとして評価するため、同名の関数を呼び出します。

```lisp
(defun my-first (x) (first x))
(define-setf-expander my-first (place)
  (let ((store (gensym)))
    (values '() '() (list store)
            `(progn (rplaca ,place ,store) ,store)
            `(my-first ,place))))
(let ((lst (list 1 2 3)))
  (setf (my-first lst) 99)
  lst) ; => (99 2 3)
```
