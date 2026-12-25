# file-length

`(file-length stream)`

**ファイル**ストリームが開いているファイルの長さを、そのストリームの要素単位で返します（より広い整数の `:element-type` で開いていなければバイト単位です。[`open`](open.md) を参照）。判定できない場合は `nil` を返します。ソケット、標準ストリーム、そしてすでにクローズされたハンドルが該当します。シノニムストリームは指す先のストリームの値を、ブロードキャストストリームは最後の構成要素の値を返します（構成要素がなければ `0`）。それ以外のストリームはファイルのものではないので `type-error` になります。文字列ストリーム、連結・双方向・エコーの各ストリーム、そして `t` です。出力ストリームは先にフラッシュされるので、ディスクに届いた分ではなく書き込まれた分を数えます。

**4つのバックエンドすべてが実際の値を返します**。インタプリタとJVMはストリームを開いたパスをstatし、2つのWASMバックエンドはディスクリプタ自体をstatします（Preview 1は `fd_filestat_get`、コンポーネントは `wasi:filesystem` の `descriptor.stat` を通じて）。`nil` を返すのは本当に長さを持たないものだけで、その範囲は他の2つが `nil` を返すものと同じです。ホストが通常ファイルとして報告しないものも同様に `nil` です。

```lisp
(with-input-from-string (s "abc")
  (handler-case (file-length s)
    (type-error () :no-file))) ; => :NO-FILE
```

```console
(with-open-file (in "data.txt")
  (print (file-length in)))
```
