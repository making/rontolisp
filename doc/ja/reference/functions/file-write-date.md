# file-write-date

`(file-write-date pathname)`

ファイルの最終更新時刻を[ユニバーサルタイム](get-universal-time.md) (1900-01-01 GMTからの秒数) で返します。判定できない場合は `nil` を返し、存在しないファイルや読めないファイルはこれに当たります。存在しないファイルや読めないファイルは `nil` を返すのでプローブとして使えますが、コンポーネントがワイルドカード `*` の場合は [`probe-file`](probe-file.md) と同じく指定子を運ぶ `file-error` を送出します。論理パス名は先に物理ファイルへ変換されます。パスの解釈は `open` と同じです。

4つのバックエンドすべてで動作します。2つのWASMバックエンドは `path_filestat_get` というWASIインポートを通じてパスをstatし（Preview 1は直接、`--component` は `wasi:filesystem` の `stat-at` 経由）、他の2つと同じくシンボリックリンクをたどります。1970年より前の日付のファイルは、インタプリタ、JVM、`--component` ではそのユニバーサルタイムを返します。Preview 1 ではwasmtimeがそのような時刻を0と報告するため、1970-01-01ちょうどのファイルと同じく `nil` を返します。`--no-wasi` モジュールにはファイルがないため、そこでは `nil` を返します。

```console
(let ((stamp (file-write-date "config.lisp")))
  (if stamp
      (print (decode-universal-time stamp))
      (print "unknown")))
```
