# provide

`(provide module-name)`

モジュールをロード済みとして登録し、以後同じ名前の [`require`](require.md) がファイルをロードせずに戻るようにします。`t` を返します。`module-name` は文字列指示子 (キーワード、シンボル、文字列、文字) で、すでに provide 済みの名前を再度 provide しても no-op です。`require` で読み込まれるファイルは自身で `provide` を呼ぶことが期待されます (慣習的には先頭のフォームとして。これにより相互に require し合うファイルも停止できます)。

`provide` は名前を文字列として `*modules*` の現在の束縛に加えます。バックエンドの分担は `require` と同じです: インタプリタでは通常のランタイム関数です。JVM/WASM のコンパイルパスでは、リテラルなトップレベルの `provide` はコンパイル時ディレクティブとしてそこで消費されるため、`*modules*` は `nil` のままです。他のフォームの内側にネストした `provide` は、名前を計算してもよく、実行時に名前を `*modules*` に加え、ネストした `require` がそれを見つけます。計算された引数を持つトップレベルの `provide`、マクロが展開して生じる `provide`、関数値として取り出した `#'provide` はコンパイルエラーです。

```lisp
(provide :my-module) ; => T
```

```lisp
(provide :my-module)
(require :my-module) ; => NIL
```

この `require` はモジュールが同じプログラム内ですでに provide 済みのため即座に戻ります — `my-module.lisp` というファイルは探されません。
