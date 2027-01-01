# usocket:socket-server

`(usocket:socket-server host port function &optional arguments &key in-new-thread multi-threading name element-type reuse-address protocol timeout max-buffer-size)`

`host` と `port` で listen し、接続ごとにそのストリームと `arguments` を渡して
`function` を呼びます。接続はハンドラが戻ると閉じます。本家 usocket のサーバー
(システム `usocket-server`)です。

ハンドラの中では、相手のアドレスが `usocket:*remote-host*`(4 または 16 オクテットの
ベクタ)に、ポートが `usocket:*remote-port*` に入っています。ハンドラの外では
どちらも未束縛です。

```lisp
(defun greet (stream greeting)
  (write-line (format nil "~A, ~A from ~S!" greeting (read-line stream) usocket:*remote-host*)
              stream))

(multiple-value-bind (thread listener)
    (usocket:socket-server "127.0.0.1" 0 #'greet '("Hello") :in-new-thread t)
  (unwind-protect
      (usocket:with-client-socket (socket stream "127.0.0.1" (usocket:get-local-port listener))
        (write-line "rontolisp" stream)
        (read-line stream))
    (rontolisp:destroy-thread thread))) ; => "Hello, rontolisp from #(127 0 0 1)!"
```

- **呼び出したスレッドで動かす**(デフォルト)と、接続を 1 つずつ順に処理し、呼び出しは
  戻りません。ハンドラがエラーや `throw` で抜けるか、ハンドラがリスナー
  `usocket::*server*` を閉じると終わります。
- **`:in-new-thread t`** は専用のスレッドで動かし、listen を始めた時点でそのスレッドと
  リスナーを返します。スレッドの名前は `:name`(デフォルトは `"USOCKET Server"`)です。
  終わらせるには、スレッドに `rontolisp:destroy-thread`(または `bt2:destroy-thread`)を
  呼ぶか、リスナーを `usocket:socket-close` で閉じます。ハンドラのエラーでも終わり、
  `join-thread` がそのエラーを通知します。スレッドはデーモンなので、最後のフォームで
  サーバーを起動するプログラムは `join-thread` で待つ必要があります。
- **`:multi-threading t`** は接続ごとに新しいスレッドでハンドラを呼ぶので、1 つが待って
  いる間も他の接続を処理できます。エラーで終わるのはその接続だけで、エラーは
  `*error-output*` に報告されます。上のどちらとも組み合わせられます。

どの終わり方でも、リスナーは閉じます。`bordeaux-threads` をロードしたプログラム
(組み込みシステム `usocket-server` もロードします)では、スレッドはそのライブラリの
もので、`bt2:all-threads` に現れます。

`:element-type` と `:reuse-address` は
[`usocket:socket-listen`](usocket-socket-listen.md) と同じく受理して無視します。
`:timeout` と `:max-buffer-size` はデータグラムのサーバーのものです。
`:protocol :datagram`(UDP)はエラーを通知します。

例となるハンドラが 2 つ付属します。`usocket:default-tcp-handler` は
`Hello world!` を書き、`usocket:echo-tcp-handler` は相手が閉じるまで各行を
そのまま書き戻します。

## バックエンドごとの対応

- **インタープリタ**と **JVM**: フル対応。
- **WASM コンポーネント**と**ネイティブ実行ファイル**(`--native`): 呼び出したスレッドで
  動くサーバーのみ。モジュールのスレッドは 1 つなので、`:in-new-thread` と
  `:multi-threading` は listen する前にエラーを通知します。
- **WASM Preview 1**: ソケットがなく、呼び出すとエラーを通知します。
- **ブラウザプレイグラウンド**: 非対応。
