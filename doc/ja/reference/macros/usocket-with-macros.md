# usocket:with-client-socket usocket:with-connected-socket usocket:with-server-socket usocket:with-socket-listener usocket:with-mapped-conditions

`(usocket:with-client-socket (socket-var stream-var host port &rest connect-args) body...)` --
`(usocket:with-connected-socket (var socket-form) body...)` --
`(usocket:with-server-socket (var socket-form) body...)` --
`(usocket:with-socket-listener (socket-var host port &rest listen-args) body...)` --
`(usocket:with-mapped-conditions (&optional socket host) body...)`

usocket の便利マクロ群です。最初の 4 つは本体の間だけソケットを束縛し、終了後に
閉じます。`with-client-socket` は接続し(`connect-args` は
`usocket:socket-connect` にそのまま渡ります)、さらに `stream-var` に
ソケットのストリームを束縛します(`nil` を渡すとこの束縛を省略)。
`with-socket-listener` は listen します(`listen-args` は
`usocket:socket-listen` にそのまま渡ります)。`with-connected-socket` と
`with-server-socket`(このシムではエイリアス)は `usocket:socket-accept`
呼び出しのような既存のソケットフォームをラップします。

```lisp
(usocket:with-socket-listener (listener "127.0.0.1" 0)
  (usocket:with-client-socket (client stream "127.0.0.1" (usocket:get-local-port listener))
    (write-line "ping" stream)
    (usocket:with-connected-socket (server (usocket:socket-accept listener))
      (read-line server)))) ; => "ping"
```

展開が本体を
[`unwind-protect`](../special-forms/unwind-protect.md) で包むため、ソケットは
**あらゆる**脱出時に閉じられます -- 通常復帰、本体内で通知されたエラー、
`return`/`return-from` のいずれでも(本家 usocket のセマンティクス)。
`rontolisp:with-arena` と同じく組み込みマクロ展開なので、`funcall`/`apply` に
渡すことはできません。

`with-mapped-conditions` は、処理系のソケットのコンディションを usocket のものとして
通知しながら本体を実行します。ソケットの `:receive-timeout` を過ぎた読み取りは、
ほかの場所では通常の `error` ですが、ここでは `usocket:timeout-error` を通知します。
それ以外のコンディションはそのまま伝わります(ソケット操作は自分で
`usocket:socket-error` を通知します)。`socket` と `host` は受理しますが使いません。

```lisp
(usocket:with-socket-listener (listener "127.0.0.1" 0)
  (usocket:with-client-socket (client stream "127.0.0.1" (usocket:get-local-port listener))
    (setf (usocket:socket-option client :receive-timeout) 0.1)
    (handler-case (usocket:with-mapped-conditions (client) (read-line stream))
      (usocket:timeout-error () :timeout)))) ; => :TIMEOUT
```

## バックエンドごとの対応

- **インタープリタ**、**JVM**、**WASM コンポーネント**、**ネイティブ実行ファイル**
  (`--native`): 下地のソケット関数が動くところならどこでも(展開は全バックエンド
  共通)。
- **ブラウザプレイグラウンド**: 非対応。
