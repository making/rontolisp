# symbol-package

`(symbol-package symbol)`

lite 版: [`find-package`](find-package.md) と同じキーワード形式を返すため、両者は `eq` で比較できます。キーワードには `:keyword`、パッケージ修飾されたシンボルにはその修飾子、標準シンボル(`t`、`nil`、およびエクスポートのみの標準名を含む)には `:cl`、それ以外には `:cl-user`、アンインターンされた (`#:`) シンボル -- あるいは [`unintern`](unintern.md) がホームパッケージから取り除いたシンボル -- には `nil` を返します。コンパイルされたバックエンドはホームをシンボルの綴りから読み、標準シンボルと `cl-user` のシンボルを、そのときプログラムが持つ標準名の表で区別します。読込/コンパイル時パッケージから unintern されたシンボルのホームはそのまま読み、プログラムが実行時に作ったパッケージから unintern されたシンボルには `nil` を返します。

シンボルでない値は、演算子名を付けた `type-error` を通知します(`SYMBOL-PACKAGE: The value 5 is not of type SYMBOL`)。wasm-GC バックエンドでは捕捉フォームを含むプログラムの場合に限り、含まなければ引数を検査しません。

```lisp
(symbol-package :foo) ; => :KEYWORD
```

```lisp
(symbol-package t) ; => :CL
```

```lisp
(symbol-package (read-from-string "mapcar")) ; => :CL
```
