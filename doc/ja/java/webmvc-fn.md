# WebMvc.fn アプリケーション

Spring MVC の
[Functional Endpoints](https://docs.spring.io/spring-framework/reference/web/webmvc-functional.html)
（WebMvc.fn）の書き方でルーティングを関数として書いたプログラムは、[サブセット](index.md)の
すべてのターゲットで動きます。使うのは
[`webmvc-fn-lite`](https://github.com/making/rontolisp/tree/develop/webmvc-fn-lite) か、
Spring Framework 自身の `spring-webmvc` です（[後述](#on-spring-framework-itself)）。
`webmvc-fn-lite` は WebMvc.fn の一部を、Spring Framework と同じクラス名とシグネチャで、
Servlet API だけの上に実装したモジュールです。名前とシグネチャが同じなので、同じソースが
どちらに対してもコンパイルでき、これを使うプログラムはずっと小さくなります。いまはこの
リポジトリに置いてありますが、rontolisp には依存していません。Spring Framework そのもの
ではなく、その開発元の製品でもありません。

ルーティングは次のように書きます。

```console
package com.example;

public class Routing {

    public RouterFunction<ServerResponse> routes() {
        return RouterFunctions.route()
            .GET("/", request -> ServerResponse.ok().body("Hello World!"))
            .GET("/hello/{name}", request -> {
                Map<String, Object> greeting = new LinkedHashMap<>();
                greeting.put("hello", request.pathVariable("name"));
                greeting.put("shout", request.param("shout").isPresent());
                return ServerResponse.ok().body(greeting);
            })
            .build();
    }

}
```

起動するクラスでは、[Servlet コンテナ](servlet.md)に `DispatcherServlet` を登録します。

```console
package com.example;

public class Application {

    public static void main(String[] args) throws Exception {
        DispatcherServlet dispatcherServlet = new DispatcherServlet(applicationContext(new Routing().routes()));
        ServletHttpServer.builder()
            .port(8080)
            .servlet("dispatcherServlet", dispatcherServlet, servlet -> servlet.urlPatterns("/"))
            .start();
    }

    static StaticWebApplicationContext applicationContext(RouterFunction<ServerResponse> routes) {
        StaticWebApplicationContext applicationContext = new StaticWebApplicationContext();
        applicationContext.registerBean(DispatcherServlet.HANDLER_MAPPING_BEAN_NAME, HandlerMapping.class, () -> {
            RouterFunctionMapping mapping = new RouterFunctionMapping(routes);
            mapping.setMessageConverters(List.of(new StringHttpMessageConverter(),
                    new ByteArrayHttpMessageConverter(), new JacksonJsonHttpMessageConverter()));
            return mapping;
        });
        applicationContext.registerBean(DispatcherServlet.HANDLER_ADAPTER_BEAN_NAME, HandlerAdapter.class,
                HandlerFunctionAdapter::new);
        applicationContext.registerBean("responseStatusExceptionResolver", HandlerExceptionResolver.class,
                ResponseStatusExceptionResolver::new);
        applicationContext.registerBean("defaultHandlerExceptionResolver", HandlerExceptionResolver.class,
                DefaultHandlerExceptionResolver::new);
        return applicationContext;
    }

}
```

（import するのは Spring Framework のパッケージ `org.springframework.web.servlet.function`、
`org.springframework.web.servlet.function.support`、`org.springframework.web.servlet`、
`org.springframework.web.servlet.mvc.annotation`、`org.springframework.web.servlet.mvc.support`、
`org.springframework.web.context.support`、`org.springframework.http.converter`、
`org.springframework.http.converter.json` のクラスと、
`am.ik.servlet.httpserver.ServletHttpServer` です）

ハンドラーアダプターと 2 つの例外リゾルバーは、ハンドラー関数のために `DispatcherServlet` が
どのみち作るものです。Spring Framework の上では、これらを持つコンテキストにすると、
`DispatcherServlet` はアノテーションのコントローラー向けの既定も作らなくなり、プログラムが小さく
なります（[後述](#mvcfn-or-annotated-controllers)）。これらのないコンテキストでも同じように動きます。

モジュールのソース jar は、コンテナのものと並べてプログラムの
[ソースパス](index.md#using-a-third-party-library)に加わります。どちらも rontolisp と同じ
バージョンでリリースしています。最新のバージョンは
[Maven Central](https://central.sonatype.com/artifact/am.ik.spring/webmvc-fn-lite) で確認できます。

```bash
LIBS="--java-source-dep am.ik.servlet:servlet-httpserver:{{rontolisp-release}} --java-source-dep am.ik.spring:webmvc-fn-lite:{{rontolisp-release}}"
rontolisp com/example/Application.java $LIBS                                  # interpreter
rontolisp com/example/Application.java $LIBS -o App.class && java App         # JVM
rontolisp com/example/Application.java $LIBS -o app.wasm --component && wasmtime serve app.wasm
rontolisp com/example/Application.java $LIBS --native -o app && ./app         # native executable
rontolisp com/example/Application.java $LIBS -o worker.wasm --no-wasi --emit-worker-entry   # a reactor: a Cloudflare Worker
```

```
$ curl 'localhost:8080/hello/Ann?shout'
{"hello":"Ann","shout":true}
```

## 使えるもの

ルート（`GET` から `OPTIONS` まで、`route`、`add`）、パスや述語の下に入れ子にしたルート
（`path`、`nest`）、フィルター（`filter`、`before`、`after`）、エラーハンドラー（`onError`）が
使えます。述語は、メソッド、パス、ヘッダー、パラメーターで判定するものと、それらを組み合わせる
`and`、`or`、`negate` です。パスのパターンには、パス変数、`**`、`{*rest}` が書けます。
リクエストからはパラメーター、ヘッダー、属性、ボディ（`body(Class)`）を読めます。レスポンスには
ステータス、ヘッダー、ボディを指定できます。使えるメンバーと使えないメンバーの一覧は、
モジュールの
[README](https://github.com/making/rontolisp/blob/develop/webmvc-fn-lite/README.md) にあります。
用意していないメンバーを使うと、コンパイル時に `cannot find symbol` になります。黙って無視される
ことはありません。

次の 3 つのクラスは、名前は Spring Framework と同じですが、できることは限られます。

- **`JacksonJsonHttpMessageConverter` は Jackson を使いません。** 読み書きできるのは JSON の値に
  対応するものだけです。`Map`、`Collection`、`String`、`Number`、`Boolean`、`null` と、名前で
  書き出す enum 定数です。ボディは `Map` か `List` として読みます（`request.body(Map.class)`）。
  レコードや Bean など、プログラムが定義したクラスのオブジェクトは、クラス名を示して拒否します。
  オブジェクトと JSON の対応付けにはリフレクションが要るからです。
- **`DispatcherServlet`** が呼び出すのはハンドラー関数だけです。コントローラーもビューも
  ありません。ハンドラー関数はコンテキストの `HandlerAdapter` で呼び出し、例外はコンテキストの
  `HandlerExceptionResolver` で応答します。コンテキストにそれらがなければ、Spring Framework が
  ハンドラー関数に対してするのと同じく、`HandlerFunctionAdapter`、`ResponseStatusExceptionResolver`、
  `DefaultHandlerExceptionResolver` を使います。
- **`StaticWebApplicationContext`** は、渡されたオブジェクトを名前で保持するだけです。
  インジェクションはしません。

パス変数に正規表現を書いたパターン（`{id:[0-9]+}`）は、ルートを作る時点で拒否します。

## 同じソースを JDK で動かす

`javac` でこの 2 つのクラスをモジュールの jar に対してコンパイルすれば、ほかの
[Servlet アプリケーション](servlet.md)と同じように `servlet-httpserver` の上で動きます。
同じソースは、Spring Framework 自身の jar（`spring-webmvc` と、JSON のコンバーターが使う
Jackson）に対しても、変更なしでコンパイルできます。返すレスポンスも同じです。モジュールの
テストでは、1 つのアプリケーションを両方で動かし、すべてのレスポンスを比べています。
`servlet-httpserver` は JDK の上で Spring Framework も動かします。Spring Framework の
`ServletContainerInitializer` は `@HandlesTypes` でクラスを要求し、コンテナはそのクラスを
クラスパスから[渡します](servlet.md#annotations)。

[`examples/java/hello-mvcfn/`](https://github.com/making/rontolisp/tree/develop/examples/java/hello-mvcfn)
は、これを Maven プロジェクトで示します。`mvn -Pspring exec:exec` は、モジュールの代わりに
`spring-webmvc` に対して同じソースを動かします。

[`examples/java/mvcfn/`](https://github.com/making/rontolisp/tree/develop/examples/java/mvcfn)
は、この書き方の小さな JSON API です。入れ子のパス、パス変数、クエリーパラメーター、
リクエストボディ、フィルター、エラーハンドラーを使っています。4 つのターゲットと JDK で
動かす手順も、そこにあります。JSON は [tiny-json](https://github.com/making/tiny-json) の値で、
`JacksonJsonHttpMessageConverter` の代わりに、tiny-json 自身の
`am.ik.json.spring.TinyJsonHttpMessageConverter` が読み書きします。
[`examples/java/shiori/`](https://github.com/making/rontolisp/tree/develop/examples/java/shiori)
は、この書き方で HTML のページを返す Web アプリケーションです。ハンドラーは jmustache の
テンプレートで作った文字列を返し、フォームは `params()` から YAVI のスキーマで読みます。

## Spring Framework 自身の上で

`spring-webmvc` 7.1.0 と、それが依存するライブラリは、ソース jar からプログラムと一緒に、
プログラムが到達する範囲でコンパイルされます（`--java-source-dep org.springframework:spring-webmvc:7.1.0`）。
どのターゲットでも同じです。Spring が実行時に計算した名前で探すものは、`native-image` と同じく
[到達可能性メタデータ](index.md#reflection-from-reachability-metadata)で宣言します。
`DispatcherServlet.properties` が挙げるクラス（コンテキストにその種類の bean がないとき
`DispatcherServlet` が作るもの）、Commons Logging の `java.util.logging` のロガー、そして Spring が
計算した名前で読む 2 つのリソース `DispatcherServlet.properties` と `META-INF/spring.factories` です。
出力に含めるのはこの 2 つで、jar のすべてのファイルではありません（[リソース](index.md#resources)）。
`examples/java/hello-mvcfn` と `examples/java/mvcfn` は、このメタデータをそれぞれの
`src/main/resources` に置いています（[`hello-mvcfn` のもの](https://github.com/making/rontolisp/tree/develop/examples/java/hello-mvcfn/src/main/resources)）。
`webmvc-fn-lite` の上では、メタデータが挙げるクラスとリソースはどれもないので、何も使われません。
`mvn -Pspring package` は、どちらも `spring-webmvc` の上でコンパイルします。どちらも、
この上でも JDK と同じレスポンスを、インタプリタ、JVM、コンポーネント、Cloudflare Worker で返します
（[`examples/cloudflare-workers/hello-mvcfn-spring/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/hello-mvcfn-spring)）。
この Worker は `hello-mvcfn` の `mvn -Pspring package` が `target/worker/` に書き出します。

代わりにサイズが大きくなります。hello world の Worker モジュールは 0.48 MB、gzip で 0.32 MB です。
`webmvc-fn-lite` では 0.20 MB です。このモジュールは
[`--optimize=closed`](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed) でコンパイルします。
`--optimize=size` では 4.1 MB、gzip で 1.5 MB です。`size` では、スレッドが中断されうる関数が
2 つ目の形を持ちます。Spring の synchronized 領域のために、プログラムが到達するものの大半がそうなります。
起動処理もモジュールに入ります。`closed` ではスレッドが関数の途中で切り替わらず、モジュールに入るのは
[起動し終えたプログラムからリクエストが到達しうるもの](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)だけです。

Spring MVC のアノテーションのコントローラー（`@RestController`）を Spring Framework の上で動かす方法は
[Spring のアノテーションのコントローラー](spring-mvc.md)にあります。

### MVC.fn かアノテーションのコントローラーか

Spring Framework の上では、MVC.fn のほうが小さくなります。`DispatcherServlet` は、コンテキストに
bean のない種類のストラテジーごとに、`DispatcherServlet.properties` が挙げるクラスから既定を作ります。
ハンドラーアダプターと例外リゾルバーでは、ハンドラー関数のものに加えてアノテーションの
コントローラーのもの（`RequestMappingHandlerAdapter`、`ExceptionHandlerExceptionResolver`）も作り、
それらを作るプログラムはそれらを抱えます。上の起動クラスのように `HandlerFunctionAdapter`、
`ResponseStatusExceptionResolver`、`DefaultHandlerExceptionResolver` を持つコンテキストでは、
ハンドラー関数のものだけになり、応答は変わりません。`@ControllerAdvice` の bean がなければ、
`ExceptionHandlerExceptionResolver` はどの例外にも応答しないからです。実行時ヒントが挙げる既定も
11 から 4 になります。Cloudflare Worker のモジュール（`--optimize=closed`）は次のとおりです。

| プログラム | Worker モジュール | gzip -9 |
| --- | --- | --- |
| [`hello-mvcfn`](https://github.com/making/rontolisp/tree/develop/examples/java/hello-mvcfn)、MVC.fn | 0.48 MB | 0.32 MB |
| [`mvcfn`](https://github.com/making/rontolisp/tree/develop/examples/java/mvcfn)、MVC.fn | 1.34 MB | 0.74 MB |
| [`rest-controller`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller)、`@RestController`（[アノテーションのコントローラー](spring-mvc.md)） | 1.50 MB | 0.83 MB |

`mvcfn` は `rest-controller` より約 11% 小さくなります（gzip でも同じです）。3 つの bean がないと、`mvcfn` は約 6% 大きくなります。ほかの既定（ロケールリゾルバー、
ビューリゾルバー、ビュー名トランスレーター、フラッシュマップマネージャー）は合わせて約 0.03 MB で、
プログラム側で bean を 4 つ足すほどの差ではありません。
