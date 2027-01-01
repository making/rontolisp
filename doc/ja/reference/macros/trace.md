# trace

`(trace name...)` / `(trace)`

名指した関数 (シンボルまたは `(setf name)` のリスト。評価されません) をトレースします。
呼び出しのたびに、名前と引数の行と、返した値の行 (値を返さずに抜けたときは
`exited non-locally`) を `*trace-output*` に出力します。各行は、トレース中の呼び出しの
中での深さで始まり、その分だけ字下げされます。直接の呼び出し、関数値を通した呼び出し、
関数自身の再帰のすべてが対象です。

トレースした名前のリストを返します。`(trace)` はトレース中のすべての名前を古い順に
返します。トレース中の名前をもう一度トレースすると、警告を出して先に解除します。
関数のない名前、マクロ、特殊形式、名前でないものは、警告を出すだけでトレースしません。

```lisp
(defun twice (x) (* x 2))
(trace twice) ; => (TWICE)
(twice 21) ; => 42
(trace) ; => (TWICE)
(untrace) ; => T
```

`(twice 21)` は次の行を出力します。

```console
  0: (TWICE 21)
  0: TWICE returned 42
```

トレース中の名前を `defun` や `defmethod` で定義し直すと、新しい定義もトレースされます。
[`symbol-function`](../functions/symbol-function.md) や
[`fdefinition`](../functions/fdefinition.md) への [`setf`](setf.md) で入れた関数は
トレースされません。

SBCL のオプション (`:report`、`:break` など) は使えません。マクロの展開もトレースしません。

## バックエンドサポート

4 バックエンドすべてです。コンパイルしたプログラムが
[`eval`](../functions/eval.md) に渡すコードからは呼べません。`trace` を呼ばない
プログラムは変わらずコンパイルされます。
