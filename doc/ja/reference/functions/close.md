# close

`(close stream &key abort)`

以前に `open` が返したストリームを閉じ、`t` を返します。`:abort` は受け付けますが、動作は変わりません。書き込んだ内容はファイルに残ります (SBCL は `:abort t` で閉じたファイルを削除します)。閉じた後にストリームを読み書きまたはフラッシュする演算子は、全バックエンドで `#<STREAM> is closed` と報告する `stream-error` をシグナルします。もう一度閉じても何もせず `t` を返します。`*standard-output*` を含む標準ストリームは閉じても残り、`t` を返します。複合ストリーム（`make-two-way-stream`、`make-echo-stream`、`make-concatenated-stream`、`make-broadcast-stream`）を閉じると閉じるのはそれ自身だけで、`t` を返し、それに対する `open-stream-p` は `nil` になり、構成要素は開いたままです。ストリームでない値は、ストリームでないクラスや構造体のインスタンスも含めて、期待型 `stream` の `type-error` をシグナルします。全バックエンドで動作します。ほとんどのコードでは `with-open-file` マクロを使うことが望ましく、これは本体が途中で抜けた場合でも対応する `close` を自動で行ってくれます。

```console
(let ((s (open "out.txt" :output)))
  (write-line "done" s)
  (close s))
```

ここではストリームを出力用に開いて書き込み、その後閉じています。`close` の呼び出しはバッファをフラッシュし、ファイルディスクリプタを解放します。
