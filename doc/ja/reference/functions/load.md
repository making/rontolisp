# load

`(load filespec &key verbose print if-does-not-exist external-format)`

`filespec` が指すファイル、または `filespec` に渡された入力ストリームを読み込み、その中のすべてのトップレベルフォームをグローバル環境で評価し、`t` を返します。開けないファイルは `file-error` をシグナルします。その `file-error-pathname` は渡された `filespec` そのもので、レポートは `LOAD: cannot open file <filespec>` です。`:if-does-not-exist` は実際に機能します。偽の値を渡すと、ファイルが存在しない場合にエラーを通知せず `nil` を返します。これにより `(load "optional-config.lisp" :if-does-not-exist nil)` が使えます。残る 3 つは受け付けたうえで無視されます。`load` は進捗出力を行わないため `:verbose` と `:print` には何もすることがなく、どのバックエンドも UTF-8 で読むため選択できる別の `:external-format` は存在しません。オプションの値は、使われるかどうかにかかわらず、書かれた順にすべて評価されます。これ以外のキーワードは、`:allow-other-keys` が真でない限り `program-error` です。読み込んだファイル内の `defun` や `setq` などの定義は後続のコードから引き続き利用できます。`filespec` はまず [`*default-pathname-defaults*`](merge-pathnames.md) とマージされます。その結果が相対パスなら、その `load` を書いたファイルのディレクトリ（トップレベルの `load` ならエントリファイル）からの相対で解決されるため、どのワーキングディレクトリから実行しても `(load "sibling.lisp")` を見つけられます。標準の Common Lisp はこれをワーキングディレクトリから解決するため、そちらでも動かすプログラムは `(load (merge-pathnames "sibling.lisp" *load-truename*))` と書きます。これはどちらでも同じファイルを指します（ファイルを読み込んでいる間は、実行するプログラムファイル自身も含め、`*load-pathname*` が渡されたとおりのパスを、`*load-truename*` がその絶対パスを、どちらも文字列で保持します。Common Lisp はパス名を束縛します）。コンパイラはこの書き方をリテラルパスと同じように展開します（[コンパイル時インクルード](../../compiling/dynamic.md#compile-time-include)）。コンパイル出力では、読み込まれた定義はランタイムの `eval` インタプリタのグローバル環境に存在するため、`eval` を通して到達できます (例: `(load "lib.lisp")` の後に `(eval '(square 5))`)。途中で終わるフォーム（閉じていない `#|` を含みます）、何も閉じない `)`、リスト先頭のドット、ドットの後ろに 2 つ以上のオブジェクトが続くリストは、それより前のフォームを評価した後に捕捉可能なエラーをシグナルします。インタプリタでは `end-of-file` または `reader-error`、コンパイル出力では `simple-error` です。3 つすべてのバックエンドで動作します。WASM の `load` は WASI `path_open` でファイルを読むため、モジュールはディレクトリを許可して実行する必要があります (例: `wasmtime run --dir . prog.wasm`)。

```console
(load "lib.lisp")
(eval '(square 5))
(load "optional.lisp" :if-does-not-exist nil)
```

`square` を定義するファイルを読み込んだ後、その定義は `eval` を通して呼び出されます。WASM バックエンドはパスはプリオープンされたディレクトリに対して解決されます。相対パスは最初の 1 つ、絶対パスは名前がそのパスの最長の接頭辞になるプリオープンディレクトリに対して解決されます。そのため `--dir` が必要です。

ストリームは現在の位置から終わりまで読まれます。各フォームは、その前のフォームを実行した後に読まれ、ストリームは開いたまま残ります。読み込みの間、`*load-pathname*` と `*load-truename*` は、どちらもそのストリームのファイルを開いたときのパスを保持し、ファイルのないストリームでは `nil` です。コンパイル出力では、`load` が実行時に開くファイルについても、両方が渡されたとおりのパスを保持します。

```lisp
(with-input-from-string (s "(setq load-x 41) (defun load-f () (+ load-x 1))")
  (load s)
  (funcall 'load-f))
;; => 42
```

`load` は意図的に冪等では**ありません**: 同じファイルを 2 回ロードすると 2 回評価されます (Common Lisp と同じ)。一度だけロードするモジュールセマンティクスには [`require`](require.md) / [`provide`](provide.md) を参照してください。
