# defmacro

`(defmacro name lambda-list body...)`

`name` という名前のユーザーマクロを定義し、名前シンボルを返します。マクロ呼び出しは引数フォームを**評価せずに**受け取ります。`body` は展開時にパラメータへ生のフォームを束縛して実行され、返したフォーム(展開形)が呼び出しの代わりに評価されます。ラムダリストはマクロラムダリストで、[`destructuring-bind`](../macros/destructuring-bind.md) と同様に引数フォームへ分配束縛されます: `&whole`、`&optional`(デフォルト値付き)、`&rest`/`&body` またはドット付き末尾、`&key`、`&aux` をサポートし、パターンは同ページに挙げた位置にネストできます。`&environment` は受け付けられ、そのパラメータは呼び出し位置でスコープにあるシンボルマクロを保持して [`macroexpand`](../functions/macroexpand.md) から読めます。シンボルマクロのないプログラムでは nil です。`constantp`/`get-setf-expansion` は受け取って無視します。このような拡張ラムダリストでは、余った引数フォームと足りない引数フォームは展開時に `program-error` を通知します。プレーンなラムダリスト(必須パラメータと末尾の `&rest`/`&body` 1 つ)では厳密な引数個数チェックが維持されます。標準オペレータ(`when`、`setf` など)は再定義できず、マクロは関数値を持ちません(`#'name` はエラーです)。

マクロ本体は通常、バッククォートのテンプレート構文で展開形を組み立てます。この構文はプログラム中のどこでも使えます。

- `` `form `` はカンマで unquote された箇所を除き `form` をクォートします
- `,expr` は `expr` の値を挿入します
- `,@expr` は `expr` の値(リスト)を周囲のリストに継ぎ足し(splice)ます
- `',@expr`（`'` または `#'` の直後の splice）は継ぎ足した要素から `(quote ...)`/`(function ...)` リストを構築します。慣用的な 1 要素の splice では結果は `'x`/`#'x` として読み戻せます
- `,.expr` は `,@expr` と同じく splice します(CL は継ぎ足したリストの破壊を許しますが、ここでは破壊しません)

ネストしたバッククォート(バッククォートテンプレートの中の別のバッククォート)はサポートされ、読み取り時に完全に展開されるため、`once-only` のような古典的なマクロ書きマクロも動作します。マクロ本体で変数捕捉のない一時変数を生成するには [`gensym`](../functions/gensym.md) を、展開結果を調べるには [`macroexpand-1`](../functions/macroexpand-1.md)/[`macroexpand`](../functions/macroexpand.md) を使用してください。

インタープリタはマクロ呼び出しを評価時に展開します(そのため `defmacro` は REPL や `load`/`eval` 経由でも動作します)。コンパイルパスでは、CLI が JVM/WASM コンパイラの実行**前に**すべてのマクロ呼び出しを完全展開して定義を取り除くため、コンパイル出力には通常のフォームだけが含まれます。したがってマクロは最初の使用より前に定義されている必要があります。トップレベルより下の `defmacro` (関数本体や `let` の中) もそこで登録されます。登録はフォームを実行したときではなくプログラムをコンパイルしたときで、フォームはその名前を返します。展開関数からは周囲のローカル関数、ローカルマクロ、シンボルマクロが見えます。周囲の `let` の変数が見えるのは、その束縛の初期値が定数で、本体がその変数に代入しない場合だけです。コンパイル済みプログラムが実行時に評価するフォームでは扱いが異なります。それまでに実行された `defmacro` (評価されるフォームがそのマクロ名を指しうる、トップレベルより下のもの、または `eval` に渡されたもの) が、以降に評価されるフォームの呼び出しを展開し、展開関数は周囲の変数を閉じ込めます([コンパイルされた eval の制限](../../guides/eval-limitations.md))。

```lisp
(defmacro my-unless (test &body body)
  `(if ,test nil (progn ,@body)))
(my-unless (> 1 3) 'a 'b) ; => B
```

```lisp
(defmacro swap! (a b)
  `(let ((__tmp ,a))
     (setq ,a ,b)
     (setq ,b __tmp)))
(setq x 1)
(setq y 2)
(swap! x y)
(list x y) ; => (2 1)
```

```lisp
(defmacro with-point ((x y) form &key (scale 1))
  `(destructuring-bind (,x ,y) ,form
     (list (* ,x ,scale) (* ,y ,scale))))
(with-point (px py) '(3 4) :scale 10) ; => (30 40)
```

```lisp
(flet ((doubled (form) `(* 2 ,form)))
  (defmacro twice (x) (doubled x)))
(twice 21) ; => 42
```
