# ensure-directories-exist

`(ensure-directories-exist pathspec &key verbose)`

`pathspec` のディレクトリ部分を、欠けている親も含めて作成し、`pathspec` と、何かを作成したかどうかの2つの値を返します。ディレクトリ部分は最後の `/` までを含む部分なので、`"logs/app.log"` は `logs/` を作成してファイル自体には触れません。すでに `/` で終わる名前文字列はそれ自体がディレクトリです。`/` を含まない名前文字列は作業ディレクトリ内のファイルを指すので何も作成しません。プログラムが [`*default-pathname-defaults*`](merge-pathnames.md) を束縛しているときは、それとマージしたパスのディレクトリを作成し、1つめの値には渡された `pathspec` をそのまま返します。既存のディレクトリはエラーになりません。

`:verbose` に真を渡すと、作成が必要だったディレクトリを標準出力に表示します（`creating directory: logs/2026/`）。

4つのバックエンドすべてで動作します。2つのWASMバックエンドは `path_create_directory` というWASIインポートを通じて欠けている階層をすべて作成し（Preview 1は直接、`--component` は `wasi:filesystem` の `create-directory-at` 経由）、作成できなかった場合は通知します。[`file-write-date`](file-write-date.md) と違ってこの操作の契約には「判定できない」という答えがありません。実行後にディレクトリが存在するかしないかのどちらかです。

```console
(ensure-directories-exist "logs/2026/app.log")   ; => "logs/2026/app.log", T
(ensure-directories-exist "logs/2026/app.log")   ; => "logs/2026/app.log", NIL
(with-open-file (out "logs/2026/app.log" :direction :output)
  (write-line "started" out))
```
