# trace

`(trace name...)` / `(trace)`

リテラルな関数名 (`f` または `(setf f)`) を包み、呼ばれるたびに呼び出し前は
`depth: (name args)`、呼び出し後は `depth: name returned values` の行を
`*trace-output*` に出力し、元の関数を呼んでその値を返します。コンパイラが直接呼び出しに
した呼び出しも関数値を通した呼び出しも包み、再帰は深さをインデントして出力します。
引数なしの `(trace)` は現在トレース中の名前のリストを古い順に返します。

```lisp
(defun twice (x) (* x 2))
(trace twice)
(twice 21) ; => 42
(trace) ; => (TWICE)
(untrace) ; => T
```

## バックエンドサポート

4 バックエンドすべてです。`trace` も `untrace` も名指さないプログラムは変わらず
コンパイルされます。
