# slot-value

`(slot-value object 'slot-name)`

[`defclass`](../special-forms/defclass.md) インスタンスのスロットを読み取ります。`setf` 可能な place でもあります。**リテラルのクォートされたシンボル**のスロット名は、コンパイル/展開時にスロットの固定位置へ解決されます。計算されたスロット名（変数や式）も全バックエンドで受け付けられ、実行時に名前でスロットを解決します。スロットはシンボルのパッケージによらず名前だけで見つかります。`(slot-value x 'other::s)` は別のパッケージで `s` として宣言したスロットを読みます（Common Lisp は [`slot-missing`](../functions/slot-missing.md) を呼びます）。`#'slot-value` はこの形の関数値です。リテラル名の場合、無関係な 2 つのクラスが同じスロット名を*異なる*位置で使っている場合は曖昧として拒否されます（1 つの継承チェーン内では位置は常に一致します。クラスごとに定義される `:accessor`/`:reader` 関数の使用を推奨します）。読み取りはオブジェクトの型を検査しません（`defstruct` アクセサと同様）。

プログラム中のどのクラスも宣言していないスロット名は、すべてのバックエンドで**実行時**エラー（`The slot X is missing`）になります。コンパイル時エラーではありません — インタプリタでの読み取りと同じ挙動で、[`handler-case`](handler-case.md) で捕捉できます。[`slot-missing`](../functions/slot-missing.md) メソッドを定義するとそのアクセスを引き受け、[`slot-unbound`](../functions/slot-unbound.md) メソッドは未束縛スロットの読み出しを引き受けます。

```lisp
(defclass user () ((name :initarg :name)))
(setq u (make-instance 'user :name "Alice"))
(setf (slot-value u 'name) (concatenate 'string (slot-value u 'name) "!"))
(slot-value u 'name) ; => "Alice!"
```
