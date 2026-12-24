# write-byte

`(write-byte byte stream)`

1 バイト（0 から 255 の整数）をバイナリ出力ストリーム（`:direction :output :element-type '(unsigned-byte 8)` で開いたストリーム）に書き込み、そのバイトを返します。4 つのバックエンドすべてで動作します。バイトは生のまま書き込まれ、改行などのフレーミングは付加されません。

`stream` は他のストリーム操作と同じ指定子を受け取ります。`t` は `*terminal-io*` の値（束縛しない限りプロセスの標準出力）、`nil` は現在の `*standard-output*`（束縛しない限りプロセスの標準出力）、`*error-output*` は標準エラー出力です。したがって `(write-byte b *standard-output*)` は標準出力に生のオクテットを出力し、同じ出力先への `princ` や `format` との順序も保たれます。

ファイルシステムに触れるため、`write-byte` はここでは実行可能な例ではなく静的に示します。

```console
(with-open-file (out "data.bin" :direction :output :element-type '(unsigned-byte 8))
  (write-byte 137 out)  ; => 137
  (write-byte 80 out)
  (write-byte 78 out)
  (write-byte 71 out))

(write-byte 137 *standard-output*)  ; one raw octet on stdout
```

これは 4 バイト `89 50 4E 47`（PNG シグネチャの先頭）を `data.bin` に書き込みます。インタプリタと JVM では 0-255 の範囲外の値はエラーになります。より広い型や符号付きの整数 `:element-type`（[`open`](open.md) を参照）で開いたストリームでは、1 回の呼び出しで 1 つの要素を、2 の補数のリトルエンディアンのオクテットとして書き込みます。広げた型の範囲外の値はすべてのバックエンドでエラーになります。
