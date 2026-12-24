# HTTP サーバ（http-handler）

（[TCP ソケットガイド](tcp-sockets.md)の `http-hello.lisp` のように）
`read-line`/`write-line` で HTTP を手書きする方法も勉強になりますが、
素朴なリクエスト/レスポンス型のサーバであれば
[`rontolisp:http-handler`](../reference/functions/rontolisp-http-handler.md)
がパースを引き受けてくれます。ハンドラは Clack の環境プロパティリスト
（`:request-method` / `:path-info` / `:query-string` / `:headers` /
`:raw-body` / ...）を受け取り、Clack のレスポンスリスト
`(status headers body)` を返します。これは
[Clack Web アプリケーション](clack.md)のプロトコルそのものであり、Clack
アプリケーションがリクエストごとの変換なしで serve できる理由です:

```console
(defun handle (env)
  (list 200 '(:content-type "text/plain")
        (list (format nil "Hello from rontolisp!~%~a ~a~%"
                      (getf env :request-method) (getf env :path-info)))))

(rontolisp:http-handler 'handle 8080)
```

これを `app.lisp` として保存し
（[`examples/net/http-handler.lisp`](https://github.com/making/rontolisp/blob/develop/examples/net/http-handler.lisp)
としても同梱されています）、以下の 3 つのバックエンドのいずれかで実行します。

## ハンドラの契約

ハンドラは Clack の環境プロパティリストを受け取ります。キーは以下のとおりで、
常にすべて存在します:

| env キー | 値 |
|---------|-------|
| `:request-method` | メソッドの大文字化・intern 済みキーワード（`:GET`、`:POST`、...）。`(eq m :POST)` が動きます |
| `:script-name` | アプリケーションのマウントポイント（パーセントデコード済み）— コンテキストパス配下にデプロイした [Servlet war](#compiled-to-a-servlet-war) 以外では `""` |
| `:path-info` | パーセントデコード済みのリクエストパス（マウントポイントを取り除いたもの） |
| `:query-string` | 最初の `?` より後ろの生のテキスト、なければ `nil` |
| `:server-name` / `:server-port` | `Host` ヘッダがあればそこから、なければリスナーの値 |
| `:server-protocol` | キーワード。例: `:HTTP/1.1` |
| `:request-uri` | 生のリクエストターゲットそのまま（エンコードされたまま、クエリ込み） |
| `:url-scheme` | `"http"` または `"https"` |
| `:remote-addr` / `:remote-port` | インタープリタ、JVM、ネイティブ実行ファイルでは実際のピア。WASI コンポーネントでは `nil`（`wasi:http@0.3.0` はピアのアクセサを公開しません） |
| `:headers` | **小文字化した**ヘッダ名をキーとする `equal` ハッシュテーブル — `(gethash "content-type" (getf env :headers))` で引きます。重複したヘッダは `", "` で結合され、`nil` になることはありません |
| `:content-type` / `:content-length` | 上のテーブルから（なければ `nil`。`:content-length` は整数） |
| `:raw-body` | リクエストボディ（下記） |

デフォルトの `:raw-body` は rontolisp の**非同期**ストリームです。読む
ハンドラは
`(rontolisp:await (rontolisp:read-all (getf env :raw-body)))` で読み尽くし、
[`rontolisp:async-defun`](../reference/special-forms/rontolisp-async-defun.md)
として定義する必要があります。ディレクティブのオプション引数
`(rontolisp:http-handler 'handle 8080 :raw-body :buffered)` を付けると、
代わりにボディを先に全部読み切り、**同期**のインメモリな bivalent
ストリーム — `read-line`/`read-char` *と* `read-byte`/`read-sequence`
の両方で読め、本物の `file-position` を持つ — として渡します。これが
Clack アプリケーション（lack-request、http-body）が必要とする形です。
ボディの無いリクエスト (`Content-Length` も `Transfer-Encoding` も無いもの) では
`:raw-body` は `nil` になり、`Content-Length: 0` で送られた空のボディは空のストリームに
なります。

ハンドラは Clack の位置引数のレスポンスリスト `(status headers body)`
を返します:

- `status` — **必須**の整数。car が整数でなければエラーを送出します。
- `headers` — キーワード plist（`'(:content-type "text/plain")`、慣用形）
  またはドット対の alist — 後者を受け付けるので
  [`rontolisp:fetch`](http-fetch.md) の結果の `:headers` をそのまま渡せ
  ます。同名の繰り返しはそれぞれが独立したヘッダ行になり（`:set-cookie`
  の繰り返しは構造上正しくなります）、`content-length`/`transfer-encoding`
  は落とされます（サーバが計算します）。`nil` でも構いません。
- `body` — **文字列のリスト**（連結されます）、`nil` または省略（空の
  ボディ — 2 要素の `(status headers)` 形も有効です）、`(unsigned-byte 8)`
  ベクタ（フィルポインタまでが 1 バイトずつそのまま書き出されるので、バイナリの
  レスポンスはバイト単位で正確です。送るのはコピーなので、ハンドラはあとで
  書き換えてもかまいません）、または rontolisp のストリーム（例: プロキシした
  fetch のボディ）。
  **裸の文字列はエラーを送出します** — これは意図的で、文字列を拒否する
  Clack に忠実な挙動です。pathname のボディは「このファイルを serve せよ」を
  意味し (lack の静的ファイルミドルウェアが返します)、ここでは独立した値
  なので、トランスポートが配信できるようになるまで未対応として拒否されます。関数のレスポンスは Clack の delayed 形です —
  `(lambda (responder) ... (funcall responder (list 200 nil (list "later"))))`。
  この関数は、`rontolisp:async-lambda` のように future を返してもかまいません。その場合、
  どのバックエンドでも、future が確定した時点でレスポンスが終わります。
  responder にヘッダーまでの `(list status headers)` だけを渡すと、Clack の
  streaming writer が返ります。writer は `(funcall writer chunk &key start end close)`
  の形で呼びます。チャンクは文字列または `(unsigned-byte 8)` ベクタで、ボディと同じく
  コピーを送ります。それ以外の値はエラーになります。インタープリタ、JVM、
  `wasmtime serve` のコンポーネントは、チャンクを書き込むたびに送信します。
  ネイティブ実行ファイル、war、リアクターは、レスポンスが終わってからボディ全体を送信し、
  文字列とオクテットが混ざったボディはエラーにします。ヘッダーを渡したあとで関数がコンディションを
  通知すると、チャンクを書き込むたびに送信するトランスポートではボディが途中で切れ、
  クライアントはこれを転送の失敗として読みます。
  それ以外のトランスポートではまだ何も送っておらず、500 になります。
  レスポンスをまだ何も送っていないハンドラーがコンディションを通知すると、どの
  バックエンドでも `text/plain` の `Internal Server Error` を持つ 500 になります。
  コンディションの報告は標準エラー出力に書き、クライアントには送りません
  （インタープリタと JVM では、続けて例外のスタックトレースも出力します）。

Clack 以前の契約で書かれたハンドラの移行では、次の落とし穴に注意して
ください: レスポンス側は（上記のエラーで）大きな音を立てて失敗しますが、
リクエスト側は静かに失敗します — 移行しきれていないハンドラの
`(getf env :method)` は単に `nil` を返すだけです。

*クライアント*側は変わっていません: [`rontolisp:fetch`](http-fetch.md) は
これまでどおり `(:status <integer> :headers <alist> :body <stream>)` の
結果 plist を返します。

## インタープリタで実行する

`http-handler` はポート 8080 でブロッキングの組み込み HTTP サーバを起動し
（リクエストごとに 1 つの仮想スレッド）、プロセスが `Ctrl-C` で停止されるまで
処理を続けます。

```console
$ rontolisp app.lisp
$ curl http://127.0.0.1:8080/hello
Hello from rontolisp!
GET /hello
```

リスナーはループバックではなく**ワイルドカード**アドレス (`0.0.0.0`、
デュアルスタック) にバインドされるため、ホスト側が許可していれば他のマシンから
そのまま到達できます。ディレクティブにアドレス引数はありません。バインド先を
選びたい場合 — ループバックのみ、あるいは特定のインターフェース — は、同じ
アプリケーションを [`clack:clackup`](clack.md) 経由で serve してください。
`clackup` の `:address` のデフォルトは `127.0.0.1` です。

## JVM クラスにコンパイルする

同じソースは **JVM クラス** にもコンパイルでき、同じ方式で提供します。この
クラスは自己完結しています。提供に使う組み込みサーバが正規の名前のままクラスの
隣に出力されるので、クラスパスに必要なのは出力ディレクトリ自身だけです。

```console
$ rontolisp app.lisp -o App.class
$ ls
App.class  am/  app.lisp
$ java -cp . App
$ curl http://127.0.0.1:8080/hello
Hello from rontolisp!
GET /hello
```

`App.class` の隣にある `am/ik/rontolisp/runtime/` がそのサーバです。JDK の外を
一切 import しない数個のクラスファイルで、[JVM ライブラリ](jvm-library.md)が
`RontoFloatArray` ハンドルを引き渡すのと同じ仕組みです。提供を行わない
プログラムは従来どおり 1 ファイルだけにコンパイルされます。

jar にコンパイルすれば同梱されるので、成果物はそれ単体で動きます。

```console
$ rontolisp app.lisp -o app.jar
$ java -jar app.jar
```

[Maven プラグイン](../compiling/maven-plugin.md#a-lisp-project)も同じように
`target/classes` へ書き出すので、`src/main/lisp` に置いたサービスはビルドが
作る jar にそのまま入ります。

## Servlet war にコンパイルする

同じソースは **Servlet war** にもコンパイルでき、Servlet 6 対応のコンテナ
（Tomcat 10.1/11、Jetty 12、および現行の Jakarta EE サーバ）に無設定・無改変で
デプロイできます。

```console
$ rontolisp app.lisp -o app.war
$ cp app.war $CATALINA_HOME/webapps/ROOT.war
```

war には `web.xml` もプログラムクラス名を書いたファイルも入っていません。
コンテナがコンパイル済みクラス自体を発見し（JVM クラス出力が既に実装している
ハンドラインタフェースを実装しているため）、`/*` にサーブレットを登録します。
ポートはコンテナが所有するので、`rontolisp:http-handler` に書かれたポートは
コンパイル時に 1 行の警告とともに無視されます。`--maven-coordinates` と
`--emit-pom` は jar と同じように使えます。

war は**非ルートのコンテキストパス**配下（`ROOT.war` ではなく `myapp.war`
としてのデプロイ）でも正しく動きます。コンテナのマウントポイントは
`:script-name` としてハンドラに届き、`:path-info` は残りの部分だけを
持つので、ルーターは war がどこにマウントされても同じルートにマッチします。
`:script-name` が `""` にならないのはこのトランスポートだけです。

サーブレットは**デフォルトで非同期**です。各リクエストはコンテナのスレッドを
解放し、ハンドラは専用の仮想スレッドで実行されます。これは他のすべての
rontolisp トランスポートが守るリクエストごと 1 仮想スレッドの規則そのものです。
仮想スレッドを設定済みのコンテナでは `rontolisp.async` コンテキストパラメータ
を `false` にしてオプトアウトできます。チェーン内のフィルタが非同期対応を
宣言していない場合、war はリクエストを失敗させる代わりに、このパラメータ名を
示す警告を 1 回出して同期パスにフォールバックします。

war には後から独自の `web.xml`（フィルタ、セキュリティ制約、
`<session-config>`）を追加できます。`metadata-complete="true"` や
`<absolute-ordering/>` の下でもイニシャライザは動作し続けます。

知っておくべき 2 つの失敗の形:

- シグナルするトップレベルフォームは `ExceptionInInitializerError` として現れ、
  **デプロイ**を失敗させます — コンテナは 500 を返し続ける代わりに webapp の
  失敗として報告します。
- ハンドラのスロットはプロセスごとではなく webapp ごとです。webapp は各自の
  クラスローダを持つので、1 つのコンテナに rontolisp の war を複数並べて
  デプロイできます。

[Clack](clack.md) のアプリケーションも同じように war にコンパイルできます。
出力が `.war` なら `clack:clackup ... :server :rontolisp` が Servlet
トランスポートを選ぶので、ソースを変更する必要はありません。

[Maven プラグイン](../compiling/maven-plugin.md#a-war-project)は
`<packaging>war</packaging>` プロジェクトの `src/main/lisp` から同じ war を
ビルドします。プラグインのパラメータ 1 つ (`<servlet>true</servlet>`) が
`-o app.war` の代わりになります。

## WASI HTTP コンポーネントにコンパイルする

さらに **WASI HTTP コンポーネント** にもコンパイルでき、`wasmtime serve`
（wasmtime 50+）で動作します。

```console
$ rontolisp app.lisp -o app.wasm --component
$ wasmtime serve app.wasm
$ curl http://127.0.0.1:8080/hello
Hello from rontolisp!
GET /hello
```

この場合モジュールは `wasi:http/handler@0.3.0`（非同期の WASI 0.3 HTTP
world）をエクスポートし、ソケットはホストが所有するため `port` 引数は無視
されます。コンポーネントは WebAssembly GC プロポーザルと例外処理
プロポーザル（Lisp で書かれた HTTP グルーがボディの終端検出に使用）を
使い、どちらも wasmtime 50+ ではデフォルトで有効です。ハンドラは
**コールバック非同期リフト**のエクスポートで、
サスペンドしたハンドラ（タイマ・fetch・ボディ読みの await）は制御をホスト
に返し、各完了イベントはコンポーネントのコールバック経由で届けられます —
いずれも同じくデフォルト有効な基本のコンポーネントモデル非同期
ABI の一部であり、ゲートされた機能フラグは不要です。レスポンスは従来どおり
`canon task.return` を通じてタスクの途中で届けられ、その後にボディが
ストリームされます。

クライアントがレスポンスのボディをゆっくり読んでも、ほかのリクエストは待たされません。
そのあいだもインスタンスは応答します。Clack の streaming writer にクライアントが読むより速く
渡したチャンクは、インスタンスのメモリで順番を待ちます。コンポーネントの writer は、
クライアントがすべて受け取ると確定する future を返します (ほかのバックエンドでは `nil`)。
その戻り値を await するハンドラは、クライアントが読むより速くは書きません:

```console
(lambda (env)
  (rontolisp:async-lambda (responder)
    (let ((writer (funcall responder (list 200 nil))))
      (dotimes (i 1000) (rontolisp:await (funcall writer (chunk i)))))))
```

await しないハンドラでは、16 MiB を超えて待っているときの writer の呼び出しはその場で待ちます。
クライアントが読み進めるまで、そのインスタンスはほかのリクエストに応答しません。

あるリクエストのハンドラから、別のリクエストの responder を呼ぶこともできます。このとき
渡したヘッダーはすぐには送り出されません。コンポーネントは、そのレスポンスが終わってから
全体を送信します。

上の例にホスト側フラグは不要です。唯一ゲートされる表面は `wasi:sockets`
です。TCP ソケット層に届くプログラム — `rontolisp:tcp-*`、`usocket`、
およびそれらを参照する quickload されたライブラリ（Clack アプリケーションが
該当）— は `wasi:sockets/types@0.3.0` もインポートするため、serve 時は
`wasmtime serve -S cli=y -S inherit-network=y app.wasm` とします。
フラグが無いとインスタンス化が
`instance export 'tcp-socket' has the wrong type` で失敗します。詳細は
[TCP ソケット](tcp-sockets.md)を参照してください。

## その他の WASI HTTP ランタイム

このコンポーネントがホストに要求するのは `wasi:http` **0.3**（非同期）と
wasm-GC です。wasmtime 50+ がこれをホストし、**wasmCloud** もホストします:
`wash` 2.11.0 以降が、プロジェクトマニフェストに
`dev.wasm_proposals: [gc, exception-handling, component-model-async]` を
指定した `wash dev` で実行します。インストールは
`curl -fsSL https://wasmcloud.com/sh | bash` で行ってください（wash 2.11.0
で検証済み）。なお別リポジトリ `wasmCloud/wash` からタグ指定で取得できる
バイナリは別系統の古い版で、2.0.0-rc.x は `wasi:http` を **0.2** しか提供せず、
インターフェース抽出の段階でコンポーネントを拒否します。

**Spin** も 4.2.2 以降で実行できます — 組み込みの wasmtime が 49.0.2（4.3.0 では 50.0.1）で、
WebAssembly GC と例外処理のプロポーザルがデフォルトで
有効なので、フラグは不要です。プログラムの隣に `spin.toml` を置きます:

```toml
spin_manifest_version = 2

[application]
name = "rontolisp-http-handler"
version = "0.1.0"

[[trigger.http]]
route = "/..."
component = "hello"

[component.hello]
source = "app.wasm"

[component.hello.build]
command = "rontolisp app.lisp -o app.wasm --component"
```

```console
$ spin build && spin up
Serving http://127.0.0.1:3000
$ curl http://127.0.0.1:3000/hello
Hello from rontolisp!
GET /hello
```

ソケットは Spin が所有し **3000** 番で待ち受けるため、ここでも `port` 引数は
無視されます。ハンドラが [`rontolisp:fetch`](http-fetch.md) を呼ぶ場合は、
接続先ホストをコンポーネントの `allowed_outbound_hosts` に登録する必要が
あります — Spin はデフォルトで外向き HTTP を拒否します:

```toml
[component.dog]
source = "app.wasm"
allowed_outbound_hosts = ["https://dog.ceo"]
```

これより古い Spin では代わりになりません。4.1.0 から 4.2.1 が組み込んでいる wasmtime には
[コンディションの捕捉に必要な修正](../compiling/wasm.md)がなく、4.0.2 の wasmtime 44 は
リリース版の `wasi:http@0.3.0` ではなく `wasi:http@0.3.0-rc-2026-03-15`
スナップショットを話すため、インポートのリンクに失敗します。
**jco** もまだ実行できません — 0.3 の非同期 ABI が未実装です。

## グレースフルシャットダウン

ディレクティブが起動したサーバは、**終了時にドレインします**。プロセスに
終了が要求されると — コンテナやオーケストレータからの SIGTERM、Ctrl-C に
よる SIGINT — 待ち受けソケットは直ちに閉じられて新しい接続を受け付けなく
なり、すでに処理中のリクエストには接続を切る前に最大 **30 秒** の猶予が
与えられます。ローリングデプロイの終わりに接続リセットではなく完全な
レスポンスが返るのはこのためです:

```console
$ java -jar app.jar &
$ curl http://127.0.0.1:8080/slow &   # a handler that takes a while
$ kill %1                             # SIGTERM: the /slow response still arrives
```

30 秒という値は `rontolisp.http.shutdown-grace` システムプロパティ、または
`RONTOLISP_HTTP_SHUTDOWN_GRACE` 環境変数（単位は秒）で変更できます。`0` に
すると処理中のリクエストも直ちに切断されます。値はプラットフォームが許す
期限より短く設定してください — Kubernetes は
`terminationGracePeriodSeconds`（デフォルト 30）の経過後に SIGKILL を送るため、
それより長い猶予期間は決して使い切れません。

これはインタープリタとコンパイル済み JVM クラス / jar が使う JDK サーバの
振る舞いです。[Servlet war](#compiled-to-a-servlet-war) はコンテナの流儀で、
[WASI コンポーネント](#compiled-to-a-wasi-http-component)はホストの流儀で
ドレインします。どちらもソケットを所有していないため、シャットダウンの
扱いはここには従いません。

プログラム内部からの明示的な停止（`clack:stop`）はグレースフルでは
**ありません**。これは意図的な設計です。ハンドラが自分自身のサーバを停止
することがあり、そこで待ってしまうと停止を要求したリクエスト自身を待つ
ことになるためです。

## クエリ文字列

`:path-info` は（パーセントデコード済みの）パスのみを保持するため、
ルーティングの比較は完全一致で書けます。リクエストにクエリ文字列がある
場合は、最初の `?` より後ろの生のテキストが `:query-string` として別途
渡されます（クエリが無ければ `nil`）。URL ライブラリの
クエリ文字列関数
[`rontolisp:query-param`](../reference/functions/rontolisp-query-param.md) と
[`rontolisp:query-params`](../reference/functions/rontolisp-query-params.md)
でパースしてください（どちらもキーと値を URL デコードし、`nil` も受け付け
ます）:

```console
(defun handle (env)
  (list 200 '(:content-type "text/plain")
        (list (format nil "Hello, ~a!~%"
                      (or (rontolisp:query-param (getf env :query-string) "name")
                          "world")))))

(rontolisp:http-handler 'handle 8080)
```

```console
$ curl 'http://127.0.0.1:8080/greet?name=ronto%20lisp'
Hello, ronto lisp!
$ curl http://127.0.0.1:8080/greet
Hello, world!
```

## ハンドラから他のサービスを呼び出す

[`rontolisp:fetch`](http-fetch.md) は 3 つのバックエンドすべてで、サービング中の
ハンドラ内でも動作します。古典的なプロキシ／アグリゲータの形が書けます。
await するハンドラは非同期関数なので、`defun` ではなく
[`rontolisp:async-defun`](../reference/special-forms/rontolisp-async-defun.md)
で定義してください:

```console
(rontolisp:async-defun handle (env)
  (let ((res (rontolisp:await
              (rontolisp:fetch "http://127.0.0.1:9000/upstream"))))
    (list (getf res :status) (getf res :headers) (getf res :body))))

(rontolisp:http-handler 'handle 8080)
```

fetch の結果の `:headers` alist はそのままレスポンスの `headers` スロットに、
`:body` ストリームは `body` スロットに入ります — ストリームはサーバが
読み尽くします。ストリームのチャンクは上流のオクテットそのもので途中で何も
デコードされないため、中継はバイト単位で正確です: 入ってきた画像がそのまま
画像として出ていきます。

WASI コンポーネントバックエンドでは、外向きリクエストの機構も同じコンポーネント
に同梱されます — serve と serve+fetch は 1 つのコンポーネント形状で、
インポートする `wasi:http/client@0.3.0` は `wasmtime serve` がデフォルトで
提供します（`-S http=y` は不要です）:

```console
$ rontolisp proxy.lisp -o proxy.wasm --component
$ wasmtime serve proxy.wasm
```

完全な例は
[`examples/net/dog-fetcher.lisp`](https://github.com/making/rontolisp/blob/develop/examples/net/dog-fetcher.lisp)
です。[wasmCloud の dog-fetcher の例](https://wasmcloud.com/docs/v1/examples/rust/component/dog-fetcher/)
の再現で、リクエストごとに dog.ceo API からランダムな犬の画像 URL を取得して
JSON で応答します。

## 状態を保つ: グローバル変数ではなくストアへ

インタープリタと JVM ではサーバは 1 つの長命プロセスなので、グローバルなハッシュ
テーブルはリクエストを跨いで生き残ります。**serve されるコンポーネントではそう
なりません** — しかもその壊れ方は「毎回リセットされる」よりも厄介です。
インスタンスがどれだけ生きるかはホストの判断であり、ホストごとに異なります:

| ホスト | インスタンスの寿命 |
|---|---|
| `wasmtime serve` | 128 リクエストで破棄 (`--max-instance-reuse-count`) |
| Spin | 128 リクエスト (wasmtime の既定値をそのまま継承) |
| wasmCloud `wash dev` | 1 リクエスト — 常に新しいインスタンス |

つまりグローバル変数は、実行中ずっと残るわけでもリクエストごとに戻るわけでも
ありません。wasmtime と Spin では 128 リクエストごとにトップレベルが再実行され、
ハンドラがグローバルに溜めたものはそこで消えます。トップレベルの副作用は
冪等に書き、残さなければならない状態はコンポーネントの外に置いてください。

したがって状態を保つ方法は、それをコンポーネントの外 — ハンドラが*呼ぶ* WIT
インターフェース — に置くことです。束縛には
[`rontolisp:wit-import`](../reference/functions/rontolisp-wit-import.md)
を使います。serve されるコンポーネントは、それを固定の `wasi:http`
表面と並べてインポートします:

```console
(rontolisp:wit-import "wit/keyvalue.wit"
                      :interface "wasi:keyvalue/store@0.2.0-draft"
                      :package kv)

(defun handle (env)
  (let* ((page (getf env :path-info))
         (bucket (kv:open ""))
         (seen (kv:bucket-get bucket page))
         (hits (+ 1 (if seen (parse-integer seen) 0))))
    (kv:bucket-set bucket page (princ-to-string hits))
    (list 200 nil (list (format nil "~a: ~a hits~%" page hits)))))

(rontolisp:http-handler 'handle 8080)
```

```console
$ rontolisp page-hits-server.lisp -o server.wasm --component
$ wasmtime serve -S keyvalue=y server.wasm
```

同じソースがインタープリタと JVM でも動きます。そこでは Lisp で書かれた
[プロバイダ](../reference/functions/rontolisp-wit-provide.md)
がインターフェースに応答します。コンポーネントでカウントが実際に*残る*かどうかは
ホストの都合です: wasmtime 組み込みのキーバリュープロバイダはリクエストごとに
空から始まるインメモリストアなので (実測: どのリクエストも 1 hit を返します)
残りませんが、プロセス外のプロバイダをリンクするホスト (たとえば wasmCloud の
`wash dev`) なら残ります。実例は
[`examples/wit/keyvalue`](https://github.com/making/rontolisp/tree/develop/examples/wit/keyvalue)
にあります。

## スループットと、コンポーネントが払っているコスト

単純なハンドラであれば 3 つのバックエンドは同程度です。1 台のマシンでの計測
(同時接続 16、10 秒のクローズドループ、`"Hello " + :path-info` を返すハンドラ、
wasmtime 47.0.2、`wasmtime serve` は既定設定):

| バックエンド | requests/s | mean | p99 |
|---|---|---|---|
| インタープリタ | 33 900 | 0.47 ms | 0.99 ms |
| JVM クラス | 36 600 | 0.44 ms | 0.88 ms |
| WASI コンポーネント | 24 500 | 0.65 ms | 1.19 ms |

コンポーネントの差はハンドラではなく**インスタンス化**です。ホストはインスタンス
ごとにトップレベル全体 (`_start`) を 1 回実行し、`--max-instance-reuse-count`
リクエストごとにインスタンスを破棄します。このつまみを下げるとコストが見えます —
`--max-instance-reuse-count 1` では同じコンポーネントのスループットは上表の
1/3 程度まで落ちます。リクエストごとにインスタンス化を丸ごと払うからです。

知っておく価値のある帰結が 2 つあります:

- **トップレベルに何を置くかが効き、その度合いはホスト次第**。トップレベルの
  処理はインスタンスごとに 1 回なので、wasmtime と Spin では 128 リクエストに
  償却されますが、wasmCloud では*毎リクエスト*払います（同じハンドラが
  wasmtime の 24500 rps に対して 7900 rps）。`ql:quickload "clack"` する
  プログラムと素の `rontolisp:http-handler` のプログラムが wasmtime 上では
  ほぼ同じ速度なのにまさにこの理由で、wasmCloud 上では目に見えて差が出ます。
- **ツリーシェイキングはここでは速度ではなくサイズのため**。コンパイル済みのコア
  モジュールをシェイクし (serve コンポーネントで数 %、serve でない
  コンポーネントなら 90% 減ることもあります)、インスタンス化はわずかに
  短くなりますが、定常状態の 1 リクエストあたりのコストは変わりません。

## 制限

リクエスト／レスポンスのヘッダは WASI コンポーネントを含むすべての
バックエンドで受け渡しされます。ハンドラは環境の `:headers`
（小文字化したヘッダ名をキーとする `equal` ハッシュテーブル）を読み取り、
レスポンスの `headers` 要素は書き戻されます。

serve コンポーネントのハンドラ内でも `random`、時刻系の組み込み関数、
`print`（ホストの標準出力への出力）はすべて動作します — コンポーネントが
これらを、すべての `wasi:http` ホストが提供する `wasi:random`・`wasi:clocks`・
`wasi:cli` インタフェースへブリッジするためです。`uiop:getenv` もホストの
環境変数を読みます — serve コンポーネントは `wasi:cli/environment@0.3.0` を
インポートするので、`wasmtime serve --env NAME=value`（または
`-S inherit-env=y`）がハンドラに届きます。ファイルストリームは利用
できません。
詳細は
[`rontolisp:http-handler`](../reference/functions/rontolisp-http-handler.md)
のリファレンスページを参照してください。

HTTP の *クライアント* 側には `rontolisp:fetch` を使ってください —
[HTTP リクエストガイド](http-fetch.md)を参照してください。（任意の TCP
プロトコルや TLS など）生のソケットレベルで扱う場合は
[TCP ソケットガイド](tcp-sockets.md)を参照してください。
