# usocket:host-to-hostname usocket:vector-quad-to-dotted-quad usocket:get-host-by-name

`(usocket:host-to-hostname host)` -- `(usocket:vector-quad-to-dotted-quad quad)`
-- `(usocket:get-host-by-name name)`

usocket のホスト指定子を扱う関数で、SBCL 上の上流 usocket と同じ答えを返します。
`host-to-hostname` は上流が受け付ける指定子をすべて文字列として描画します: `nil` は
ワイルドカードホスト `"0.0.0.0"`、文字列はそのまま、4 要素のベクタ（またはオクテット
4 個のリスト）とホストバイトオーダの 32 ビット整数はドット区切り表記、16 オクテットは
上流の表記（大文字の 16 進数で、最初のゼログループの並びを `::` と書く）になります。
`vector-quad-to-dotted-quad` は 4 オクテットに対するその答えを返します。

```lisp
(list (usocket:host-to-hostname nil)
      (usocket:host-to-hostname "example.com")
      (usocket:host-to-hostname #(192 168 0 1))
      (usocket:host-to-hostname 2130706433)
      (usocket:host-to-hostname #(32 1 13 184 0 0 0 0 0 0 0 0 0 0 0 1))) ; => ("0.0.0.0" "example.com" "192.168.0.1" "127.0.0.1" "2001:DB8::1")
```

`get-host-by-name` は NAME の最初のアドレスを `(unsigned-byte 8)` のベクタで返します
（4 オクテットのものが 16 オクテットのものより先）。数値で書いたアドレス（C の
`inet_addr` が読む形式と RFC 4291 の形式。数値の `%` スコープは捨てる）と、大文字小文字を
問わない `localhost` はシムが読み、リゾルバには問い合わせません。それ以外の名前は
ターゲットのリゾルバに問い合わせます: インタプリタと JVM では JDK、`--native` では
ランナー、WASM コンポーネントでは `wasi:sockets/ip-name-lookup`（`-S
allow-ip-name-lookup=y` が必要）です。アドレスのない名前は
`usocket:ns-host-not-found-error`（`ns-error` の一種で、`usocket:host-or-ip` が名前を
返す）を通知します。コロンを含む、または最後のラベルが数値なのにアドレスでない文字列も、
問い合わせずに同じ通知をします。引数は文字列が必要で、`nil` は
`ns-host-not-found-error`、それ以外は `type-error` を通知します。

```lisp
(list (usocket:get-host-by-name "127.0.0.1")
      (usocket:get-host-by-name "LocalHost")
      (usocket:get-host-by-name "::1")) ; => (#(127 0 0 1) #(127 0 0 1) #(0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 1))
(usocket:host-to-hostname (usocket:get-host-by-name "127.0.0.1")) ; => "127.0.0.1"
(handler-case (usocket:get-host-by-name "no-such-host.invalid")
  (usocket:ns-host-not-found-error (c) (usocket:host-or-ip c))) ; => "no-such-host.invalid"
```

再現しないもの: インターフェース名によるスコープ（インターフェースを調べないため
`fe80::1%eth0` は見つからない）、`get-hosts-by-name`、上流のその他の `ns-` エラー
（`ns-try-again-error` など）。失敗はすべて `ns-host-not-found-error` で、その報告に
リゾルバの言葉が入ります。

## バックエンドサポート

`host-to-hostname` と `vector-quad-to-dotted-quad` は純粋な Lisp で、WASM Preview 1 を
含むどのバックエンドでも同じ答えを返します。`get-host-by-name` はインタプリタ、JVM、WASM コンポーネント、ネイティブ実行
ファイルで同じ答えを返します。名前解決の許可のない WASM コンポーネントでも数値のアドレスと
`localhost` は読め、名前は見つかりません。素の Preview 1 モジュールにはリゾルバがなく、
数値のアドレスと `localhost` は答えますが、名前を問い合わせると呼び出し時エラーになります。
