# flet

`(flet ((name lambda-list body...)...) body...)`

本体に対して局所関数を束縛します。Lisp-2 のため各名前は関数名前空間にのみ存在し、呼び出し位置（`(name args...)`）と `#'name` から参照されます。裸の `name` は変数参照のままです。定義同士（および自分自身）は互いに見えません -- 定義本体は同名の外側の関数を参照します（再帰には [`labels`](labels.md) を使ってください）。ラムダリストは `defun` と同じ拡張（`&optional`/`&rest`/`&key`/`&aux`）をサポートします。`name` にはキーワード、`nil`、`t` (標準の関数を名前としないため) や、局所のライタ `(setf place)` も指定できます: `(setf (place args...) value)` はこれを値を先頭にして呼び出し、そのプレースへの変更マクロ（`incf`、`push` など）や `check-type` の `store-value` リスタートも同様で、`#'(setf place)` はこれを指します。局所の `place` だけを定義しても読み取りに限られ、プレースのライタはグローバルのものです。

`let` で束縛したラムダと本体の書き換えに展開されるため、局所関数は通常のクロージャです。周囲の変数を捕捉でき、`#'name` を通じて `mapcar`/`funcall`/`apply` に渡せます。

```lisp
(flet ((sq (x) (* x x))
       (dbl (x) (* 2 x)))
  (list (sq (dbl 3)) (mapcar #'sq '(1 2 3)))) ; => (36 (1 4 9))
```
