# vector-push-extend

`(vector-push-extend value vector &optional extension)`

[`vector-push`](vector-push.md) と同様ですが、ベクタが満杯の場合に nil を返す代わりにバッキングストレージを拡張するため、プッシュは常に成功し、新しいインデックスが返されます。`:adjustable` で作成されたかどうかに関係なく、フィルポインタを持つ任意のベクタを拡張できます (一般的な慣行に合わせています。[`adjustable-array-p`](adjustable-array-p.md) はフラグをそのまま報告します)。フィルポインタのないベクタには `type-error` を通知します ([`fill-pointer`](fill-pointer.md))。文字ベクタは文字でない `value` を拒否し、`vector-push-extend` の名前でデータにその値、期待型に `character` を持つ `type-error` を通知します。検査はベクタ、拡張量、値の順に行われ、いずれも拡張より先なのでベクタは元のままです。

`extension` は拡張する要素数で、容量にそのまま加算されます。プッシュには 1 要素が必要なので、0 の場合は 1 増えます (SBCL は 0 を拒否します)。`nil` を渡した場合は省略した場合と同じです。それ以外で `[0, array-dimension-limit)` の範囲外の値は、`vector-push-extend` の名前でデータにその値、期待型に `(integer 0 (limit))` を持つ `type-error` を通知します (満杯かどうかに関係なく。wasm-GC バックエンドでは捕捉するフォームを持つプログラムが必要で、なければ trap します)。拡張量を指定しない場合は容量が 2 倍になります (容量 0 のベクタは 1 に拡張されます)。そのため、プッシュのループはプッシュ回数に対して線形のままです。新しい容量はすべてのバックエンドで同一であり、[`array-dimension`](array-dimension.md) で観測できます。

拡張はプッシュされた要素と新しい容量の間のスロットを開けます。これらは配列の次元より下にあるため `aref` で読み取ることができ、そのベクタの要素型自身のゼロ値を保持します。これは [`make-array`](make-array.md) が値を指定されなかった要素に与える値と同じです。文字ベクタなら `#\Space`、宣言された整数幅や浮動小数点型なら `0` または `0.0`、要素型 `t` なら `nil` です。

```lisp
(defparameter *v* (make-array 1 :fill-pointer 0 :adjustable t))
(vector-push-extend 10 *v*) ; => 0
(vector-push-extend 20 *v* 4) ; => 1
*v* ; => #(10 20)
(array-dimension *v* 0) ; => 5
(aref *v* 4) ; => NIL
(defparameter *s* (make-array 1 :element-type 'character :fill-pointer 1 :adjustable t))
(vector-push-extend #\a *s* 4) ; => 1
(aref *s* 4) ; => #\Space
```
