# Spring Framework の上のアノテーションのコントローラー

Spring MVC のアノテーション（`@RestController`、`@GetMapping`、`@PathVariable`、
`@RequestParam`、`@RequestBody`、`@ExceptionHandler`）で書いたコントローラーは、
Spring Framework 自身の `spring-webmvc` 7.1.0 の上で、[サブセット](index.md)のどのターゲットでも動きます。
`spring-webmvc` は、ソース jar からプログラムと一緒に、プログラムが到達する範囲でコンパイルされます
（[Spring Framework 自身の上で](webmvc-fn.md#on-spring-framework-itself)）。ソースは JDK で動かすものと同じで、
変更は要りません。レスポンスも JDK と同じです。[Spring Boot のアプリケーション](#a-spring-boot-application)には、
起動のコードも宣言も要りません。その節より前の節は、Spring Boot を使わないアプリケーションのためのものです。

```console
@RestController
public class HelloController {

    @GetMapping("/hello/{name}")
    public String greet(@PathVariable String name, @RequestParam(defaultValue = "Hello") String greeting) {
        return greeting + ", " + name + "!";
    }

    @PostMapping("/map")
    public Map<String, Object> map(@RequestBody Map<String, Object> body) {
        return Map.of("keys", body.size());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String onIllegalArgument(IllegalArgumentException ex) {
        return "error: " + ex.getMessage();
    }

}
```

## 起動のコード

Spring Boot も `@EnableWebMvc` も使いません。`DispatcherServlet` に渡すコンテキストに、
コントローラー、その `@RequestMapping` のメソッドを見つけるハンドラーマッピング、それを呼ぶハンドラーアダプターを
入れます。アダプターにはボディのコンバーターを渡します。コンテキストにない戦略は `DispatcherServlet` の既定のものになります。

```console
StaticWebApplicationContext context = new StaticWebApplicationContext();
context.registerBean("helloController", HelloController.class, HelloController::new);
context.registerBean(DispatcherServlet.HANDLER_MAPPING_BEAN_NAME, HandlerMapping.class,
        RequestMappingHandlerMapping::new);
context.registerBean("requestMappingHandlerAdapter", HandlerAdapter.class, () -> {
    RequestMappingHandlerAdapter adapter = new RequestMappingHandlerAdapter();
    adapter.setMessageConverters(List.of(new StringHttpMessageConverter(),
            new ByteArrayHttpMessageConverter(), new TinyJsonHttpMessageConverter()));
    return adapter;
});
ServletHttpServer.builder()
    .port(8080)
    .servlet("dispatcherServlet", new DispatcherServlet(context),
            servlet -> servlet.urlPatterns("/").loadOnStartup(1))
    .start();
```

bean はすべてプログラムが登録します。コンポーネントスキャンはパッケージのクラスファイルを読みますが、
コンパイルしたプログラムにはクラスファイルがないため、Spring の AOT エンジンを通します
（[後述](#component-scanning-through-springs-aot-engine)）。

## 宣言するもの

- **パラメーター名。** アノテーションが名前を書かないパラメーター（`@PathVariable String name`）の名前を、
  Spring はクラスから読みます。javac がそれを残すのは `-parameters` のときだけです。
  [`--java-parameters`](index.md#parameter-names---java-parameters) でコンパイルしてください。
  アノテーションに名前を書く方法もあります（`@PathVariable("name")`）。
- **到達可能性メタデータ**（[到達可能性メタデータによるリフレクション](index.md#reflection-from-reachability-metadata)）。
  `native-image` も必要とするものです。
  - Commons Logging の `java.util.logging` のロガー。
  - この起動のコードでは `DispatcherServlet` が既定の戦略を使うため、`DispatcherServlet.properties` が
    挙げるクラスのうちコンテキストに bean のない戦略のものと、Spring が計算した名前で読む 2 つのリソース。
    [Spring Framework の上の WebMvc.fn](webmvc-fn.md#on-spring-framework-itself) と同じ宣言です。
    [コンポーネントスキャン](#component-scanning-through-springs-aot-engine)ではどれも要りません。

  Spring が定数で検索するメンバーには、JDK と同じく項目は要りません。クラスリテラルと定数の名前で
  検索するもの（ヘルパーを通すものも含みます。`ClassUtils.getMethod(EmptyHandler.class, "handle")`）と、
  Spring が計算したクラスで定数の名前を検索するもの（bean のクラスの `getMethod("close")`。そのメソッドが
  ないクラスでは `NoSuchMethodException`）です。

  Spring はネイティブイメージの中と同じく、総称型をプロキシで包みません
  （[言語との差異](deviations.md#what-differs)の `org.graalvm.nativeimage.imagecode`）。
  Spring が JDK のプロキシとして合成するアノテーション（`@AliasFor` の属性を持つもの。`@GetMapping`
  などの裏にある `RequestMapping`、`PathVariable`、`RequestParam`、`ExceptionHandler`）にも項目は
  要りません。プログラムが書いているアノテーションインタフェースの並びには、プロキシクラスが
  用意されるためです。

  [`examples/java/rest-controller`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller/src/main/resources)
  はメタデータを `src/main/resources` に置き、`Application` だけが必要とするものには
  `"typeReached": "com.example.Application"` の条件を付けています。そのコンテキストはハンドラーマッピングと
  ハンドラーアダプターを持つので、既定の戦略はそれ以外のものです。

単純な型のパラメーター（`@RequestParam int a`）は、Spring の既定のプロパティエディター（`java.beans`、
[使える JDK のクラス](classes.md)）が変換します。`int` でない値はそこで `NumberFormatException` になり、
コントローラーの `IllegalArgumentException` の `@ExceptionHandler` が応答します。JDK と同じです。

## JSON

ボディは、アダプターに渡したコンバーターが読み書きします。例のコンバーターは
[tiny-json](https://github.com/making/tiny-json) の `am.ik.json.spring.TinyJsonHttpMessageConverter`
です（`spring-web` は tiny-json の optional な依存です）。`JsonObject`、`JsonArray`、`JsonNode` と、
単純な値の `Map` や `List` を扱います（`new TinyJsonHttpMessageConverter(false)` なら、`Map` と `List` は
ほかのコンバーターに任せます）。数値は、Jackson が `Object` に束縛するときと同じ型
（`Integer`、`Long`、`BigInteger`、`Double`）になります。ほかのクラスは引き受けないので、
プログラムのクラスがリフレクションで束縛されることはありません。Spring Boot のアプリケーションでは、
スターターが入れる Jackson のコンバーターが使われます（[Spring Boot のアプリケーション](#a-spring-boot-application)）。

## Spring の AOT エンジンによるコンポーネントスキャン

Spring Boot を使わない Spring MVC のアプリケーションの多くが書く構成でも動きます。メインクラスが構成クラスで、
その `@ComponentScan` がコントローラーと `@EnableWebMvc` の構成クラスを見つけます。ハンドラーマッピング、
アダプターなどの戦略は Spring MVC 自身の構成が作り、`WebMvcConfigurer` がそれをカスタマイズします。

```console
@Configuration(proxyBeanMethods = false)
@EnableWebMvc
public class WebConfig implements WebMvcConfigurer {

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.addCustomConverter(new TinyJsonHttpMessageConverter());
    }
}
```

```console
@Configuration(proxyBeanMethods = false)
@ComponentScan
public class WebMvcApplication {

    public static void main(String[] args) throws Exception {
        GenericWebApplicationContext context = new GenericWebApplicationContext();
        if (AotDetector.useGeneratedArtifacts()) {
            AotApplicationContextInitializer
                .forInitializerClasses(WebMvcApplication.class.getName() + "__ApplicationContextInitializer")
                .initialize(context);
        }
        else {
            new AnnotatedBeanDefinitionReader(context).register(WebMvcApplication.class);
        }
        // the DispatcherServlet and the server as above
    }
}
```

コンポーネントスキャンはパッケージのクラスファイルを読みますが、コンパイルしたプログラムにはクラスファイルが
ありません。ネイティブイメージに対する Spring の解決策が、ここでの解決策です。Spring の AOT エンジンは、
プログラムをビルドする場所の JDK でコンテキストをリフレッシュし、スキャン、条件、bean 定義で決まったことを
Java のソース（`ApplicationContextInitializer` と、リフレクションを使わない bean 定義）として書き出し、
実行時ヒントを到達可能性メタデータとして書き出します。[Maven プラグイン](../compiling/maven-plugin.md#process-aot)の
`process-aot` ゴールが Spring Boot と同じようにこれを実行し、`wasm` ゴールが生成物をプログラムと一緒に
コンパイルします。プログラムはネイティブイメージの中と同じ道をたどり、`AotDetector.useGeneratedArtifacts()`
は true です（[言語との差異](deviations.md#what-differs)の `org.graalvm.nativeimage.imagecode`）。JDK では
同じ jar がクラスをスキャンし、`-Dspring.aot.enabled=true` のときは生成されたクラスから起動します。

プログラムの到達可能性メタデータは、エンジンのものに加えて、[宣言するもの](#what-to-declare)のロガーを
宣言します。戦略は Spring MVC の構成が作ります。Spring が `@Bean` ごとに推論する破棄メソッド（名前で探す
`close` メソッドか `shutdown` メソッド）には項目は要りません。

### プロキシされる構成クラスと AOP プロキシ

`proxyBeanMethods = false` を書かない `@Configuration` は**プロキシされます**。その `@Bean` メソッドを
ほかのメソッドや Spring が呼ぶと、2 つ目のインスタンスではなく bean が返ります。Spring はこのような
構成クラスのサブクラスを CGLIB で作ります。プログラムの実行時にはクラスを定義できないので、ネイティブイメージと
同じく、AOT エンジンがプログラムをビルドする場所でサブクラスをクラスファイル（サブクラスと、そのメソッドプロキシが
引く 2 つの `FastClass`）として書き出し、`process-aot` がプログラムのクラスの横に置きます。サブセットは
ソースが宣言しないクラスをクラスファイルから読む（[サードパーティのライブラリを使う](index.md#using-a-third-party-library)）
ので、これらのクラスはプログラムと一緒にコンパイルされ、もう一度呼ばれた `@Bean` メソッドはどのバックエンドでも
bean を返します。AOT エンジンの生成物から起動しないプログラムは、ネイティブイメージと同じく、Spring 自身の
メッセージ（`Could not enhance configuration class`）で失敗します。そこでは `proxyBeanMethods = false` と書き、
別の `@Bean` メソッドが必要とする bean はパラメーターで受け取れば、生成物は要りません。

Spring AOP のクラスベースのプロキシも同じように動きます。`@Scope(proxyMode = ScopedProxyMode.TARGET_CLASS)`
を付けた `@Bean`、クラス型の `@Lazy` パラメーター、インターフェースを持たないクラスを助言する
`ProxyFactoryBean` は、いずれも `DefaultAopProxyFactory.createAopProxy` を通り、`Class.isSynthetic()` と
`Class.isSealed()` を問い合わせます。AOT エンジンはそれぞれの CGLIB プロキシクラス（自分のコールバックを
持つ `Factory`）もクラスファイルとして書き出し、サブセットは構成クラスのサブクラスと同じくそれを読むので、
プロキシは JDK と同じように答えます。`Class.isSynthetic()` が `true` を返すのはラムダのクラスだけです。

[`examples/java/spring-proxies`](https://github.com/making/rontolisp/tree/develop/examples/java/spring-proxies)
が両方を示します。プロキシされる `WebConfig` の `@Bean` メソッドを `configureMessageConverters` が呼び
（`GET /converter` は `true` と答えます）、スコープ付きプロキシ、`@Lazy` の注入、助言付き `ProxyFactoryBean` が
あります（`GET /proxy` は `hello lazy advised:hello` と答えます）。

## Spring Boot のアプリケーション

Spring Boot 4.2.0 のアプリケーションは、Spring Initializr が書く形のままコンパイルできます。
`@SpringBootApplication` と `SpringApplication.run`、スターターの自動構成、コンポーネントスキャン、
`application.properties`、`@Value`、スターターが既定で入れる Jackson による JSON が使えます。
起動のコードも、構成クラスも、コンバーターも、アプリケーション自身の到達可能性メタデータも要りません。
レスポンスは JDK と同じです。

```console
@SpringBootApplication
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

}
```

ビルドは、Spring Boot が GraalVM のネイティブイメージのために行うビルドと同じで、`native-image` の位置に
`wasm` ゴールが入ります。Spring Boot 自身の `process-aot` が、アプリケーションをビルドする場所の JDK で
自動構成とその条件を評価します。[Maven プラグイン](../compiling/maven-plugin.md#process-aot)の `wasm`
ゴールは、その生成物をプログラムと一緒にコンパイルし、Spring Boot と Spring Framework は、そこから到達する
範囲をソース jar からコンパイルします。`mvn package` の 1 回で、jar とモジュールができます。

```xml
<plugin>
	<groupId>org.springframework.boot</groupId>
	<artifactId>spring-boot-maven-plugin</artifactId>
	<executions>
		<execution>
			<id>process-aot</id>
			<goals>
				<goal>process-aot</goal>
			</goals>
		</execution>
	</executions>
</plugin>
<plugin>
	<groupId>am.ik.rontolisp</groupId>
	<artifactId>rontolisp-maven-plugin</artifactId>
	<version>${rontolisp.version}</version>
	<executions>
		<execution>
			<goals>
				<goal>wasm</goal>
			</goals>
			<configuration>
				<component>true</component>
				<optimize>closed</optimize>
				<startupImage>all</startupImage>
			</configuration>
		</execution>
	</executions>
</plugin>
```

コンポーネントは、アプリケーションを 1 本のスレッドで動かします
（[`--optimize=closed`](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)）。
起動処理はコンパイル時に実行されます（`startupImage` は `all`）。インスタンスが開始するときには
`SpringApplication.run` は終わっているので、最初のリクエストには 0.1 秒で応答します。そうでない場合は
1.1 秒以上かかります。**Spring Boot が起動時にホストに尋ねるものも、ここで固定されます**（`config` と
`all` の答え）。環境変数も、モジュールの横の設定ファイルも「ない」ものになるため、デプロイ先で
`SERVER_PORT` や `SPRING_APPLICATION_JSON` を設定しても何も変わりません。アプリケーションの設定は
`application.properties` に書きます
（[レベルと固定されるもの](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)）。
`config` ではなく `all` なのは、開始時に作り直せない形で、ヒープが時計を残すからです
（logback が最後に書式化した日時のキャッシュ（`CachingDateFormatter`））。別の時計での `config` の
2 回目の実行がこれを見つけてイメージを採用せず、`all` は logback の開始時刻、Spring Boot の
プロパティのキャッシュが持つ `Instant`、Jackson のシンボルテーブルのシードも含めてビルドの時刻を
残します。起動時にデプロイ先の環境を読むアプリケーションでは、`startupImage` を指定しません。既定の
`auto` では、そうした起動処理はモジュールに残されます。`closed` のインスタンスはリクエストを 1 つずつ
処理し、`java.net.http.HttpClient` で送ったリクエストの応答が届くまで、ほかのリクエストを受け取りません
（[リクエストは 1 つずつ](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)）。
`RestClient.create()` は、クラスパスにほかの HTTP クライアントのライブラリがない JDK と同じく、
このクライアントを選びます。

もう 1 つ実行を足すと、Cloudflare Worker ができます。モジュール、グルー、エントリーが 1 つのディレクトリに
書き出され、`wrangler.jsonc` はそのエントリーを Worker の `main` として指します。

```xml
<execution>
	<id>worker</id>
	<goals>
		<goal>wasm</goal>
	</goals>
	<configuration>
		<outputFile>${project.build.directory}/worker/worker.wasm</outputFile>
		<noWasi>true</noWasi>
		<hostOutput>true</hostOutput>
		<optimize>closed</optimize>
		<emitWorkerEntry>true</emitWorkerEntry>
		<startupImage>all</startupImage>
	</configuration>
</execution>
```

ほかのサーバーにリクエストを送るアプリケーション（Spring の `RestClient` や
`java.net.http.HttpClient` を使うもの）では、Worker の実行に `<hostFetch>true</hostFetch>` を
加えます。WASI のないモジュールには `wasi:http` がないので、クライアントのリクエストは Worker 自身の
`fetch` で送られます。コントローラーがテキストでないボディ（アップロードや、そのまま転送するバイト列）を
受け取る場合は、`<hostBoundary>streaming</hostBoundary>` も加えます。既定の境界はどのボディもテキストと
して渡すからです
（[ボディ境界の選択](../guides/wasm-host-boundary.md#choosing-the-body-boundary---host-boundary)）。
コンポーネントにはどちらも加えません。リクエストもボディも `wasi:http` で扱うからです。
`RestClient.create()` は JDK と同じく Jackson で JSON を読み書きします。JDK では
クラスパスにあるクラスからコンバーターを選び、ここではソースパスにあるクラスから選びます。
[`examples/java/spring-boot-rest-client/`](https://github.com/making/rontolisp/tree/develop/examples/java/spring-boot-rest-client)
はそうしたアプリケーションで、コントローラーが受け取ったリクエストをほかのサーバーに送り、その応答を
返します。
[`examples/cloudflare-workers/spring-boot-rest-client/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/spring-boot-rest-client)
にその Worker の `wrangler.jsonc` があります。応答は JDK と同じです。相手のサーバーから見える
リクエストのうち、ボディの送り方（フレーミング）とホストが加えるヘッダーは、送信するホストによって
違います（[HTTP クライアント](deviations.md#the-http-client)）。

依存は Spring Initializr のものと 1 点だけ違います。`spring-boot-starter-webmvc` の代わりに、
そのスターターが入れるものを別の Web サーバーで入れるスターターを使います。最新のバージョンは
[Maven Central](https://central.sonatype.com/artifact/am.ik.servlet/servlet-httpserver-spring-boot-starter-webmvc)
で確認できます。

```xml
<dependency>
	<groupId>am.ik.servlet</groupId>
	<artifactId>servlet-httpserver-spring-boot-starter-webmvc</artifactId>
	<version>{{rontolisp-release}}</version>
</dependency>
```

| `spring-boot-starter-webmvc` から外すもの | 理由 | 代わりにアプリケーションが使うもの |
| --- | --- | --- |
| `spring-boot-starter-tomcat` | Tomcat はコンパイルできない | [`servlet-httpserver-spring-boot`](https://github.com/making/rontolisp/tree/develop/servlet-httpserver-spring-boot)。その自動構成が `servlet-httpserver` を Web サーバーにする。JDK でも同じ |
| `org.yaml:snakeyaml` | Spring Initializr が書かないファイルのために Worker のモジュールが 0.15 MB（gzip 後で 57 KB）大きくなる | `application.properties`。`application.yaml` を使うアプリケーションは `org.yaml:snakeyaml` を自分で依存に加える |

ロギングはスターターのままです。`spring-boot-starter-logging` の logback が、どのターゲットでも
JDK でも Spring Boot の書式でログを書きます。SnakeYAML を依存に加えると、インタープリター、JVM バックエンド、
コンポーネント、Worker は `application.yaml` を読みます。

Jackson は、Spring Boot の依存管理が選ぶ 3.1 を、Spring と同じくソース jar からコンパイルします。
ハンドラーが返すレコードやマップを書き、`@RequestBody` のレコードを読みます。Spring Boot のエラーページも
その JSON です（`{"timestamp":"..","status":404,"error":"Not Found","path":"/nope"}`）。
Jackson がリフレクションで束縛するクラスは、`process-aot` がネイティブイメージのために登録するもの、
つまりハンドラーメソッドの引数と戻り値の型です。小数を含む数値も JDK と同じに読みます。
jackson-core が FastDoubleParser からシェーディングしたパーサーは、サブセットのものを使います
（[サードパーティのライブラリを使う](index.md#using-a-third-party-library)）。

JDK との違いはログにあり、レスポンスにはありません。Spring Boot は、`Starting` と `Started` の行から、
プログラムに値がないもの（プロセス ID、ユーザー、プロセスの稼働時間）を省きます。
プロセス ID はどの行でも `???` になります。最初の行は、ネイティブイメージと同じく
`Starting AOT-processed Application` です。Java のバージョンは、サブセットが従うリリースの `25` です。

**起動の失敗**（ポート使用中、不正な設定）は、インタプリタ、JVM バックエンド、Preview 1 wasm では JDK と同じく
失敗の解析と末尾の `Action` 行を出し、ステータス 1 で終わります。Preview 1 のモジュールは待ち受けできず
（`HttpServer` が `an HttpServer needs a transport: ...` で失敗します）、そこでは不正な設定だけを比べられます。
`wasmtime serve` のコンポーネントは同じ最終行をログに出し、i32 の終了ステータス 1 でトラップします。wasmtime は
`Exited with i32 exit status 1` と報告し、配信は続けたまま 500 を返します。Worker は最初のリクエストで同じ最終行を
ログに出してトラップします。グルーは 500 を返し、Worker にプロセスの終了ステータスはありません。コンパイル時の
起動処理が例外を投げた Worker は、起動処理をモジュールに残します。

**プロキシされる `@Configuration`**（`@Bean` メソッドを持つアプリケーションクラスや、ほかの構成クラス）は、
[上](#component-scanning-through-springs-aot-engine)と同じく動きます。Spring Boot の `process-aot` は
その CGLIB のサブクラスをクラスファイルとして書き出してプログラムのクラスの横にコピーし、`wasm` ゴールが
それを読みます。

[`examples/java/spring-boot-webmvc/`](https://github.com/making/rontolisp/tree/develop/examples/java/spring-boot-webmvc)
がこの形のアプリケーションで、
[`examples/cloudflare-workers/spring-boot-webmvc/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/spring-boot-webmvc)
にその Worker の `wrangler.jsonc` があります。`mvn package` のあと `npx wrangler dev` で動きます。
この例で測った値は次のとおりです。

| | サイズ | gzip -9 | 起動 |
| --- | --- | --- | --- |
| コンポーネント（`wasmtime serve`） | 3,356,388 B | 1,902,513 | インスタンスの最初のリクエストは 0.09〜0.14 秒 |
| 起動処理を残したコンポーネント | 3,714,073 B | 1,931,227 | 1.1〜1.3 秒。このときインスタンスが起動する |
| `<optimize>size</optimize>` のコンポーネント | 12,859,015 B | 3,953,383 | 2.5〜2.6 秒 |
| 既定のレベルのコンポーネント | 23,631,549 B | 4,866,768 | 1.7〜1.8 秒 |
| Worker（`startupImage` `all`） | 3,247,312 B | 1,865,615 | node 24 での最初のリクエストは、メモリを LZ4 で格納したとき 220〜346 ms。Huffman 符号で格納した現在は、インスタンスの生成が約 6 ms 長くなる |
| 起動処理をモジュールに残した Worker | 3,583,842 B | 1,889,164 | 1.2〜1.3 秒 |

Jackson によって Worker のモジュールは 1.0 MB（gzip 後で 0.45 MB）大きくなりますが、Cloudflare の
無料プランの Worker に許される gzip 後 3 MiB に収まります。残りは 1,280 KB です。`mvn package` は 2 つのモジュールを同時にコンパイルし、約 5 分かかり、メモリを約 10 GB 使います（`-Xmx8g` では 7 GB です。マシンの負荷が高く、JVM のヒープを広げられるときは 10 GB を超えます）。Maven を実行する JVM のヒープの上限が 6 GiB に満たないときは 1 つずつコンパイルし、約 10 分かかり、メモリを約 5.5 GB 使います（[`concurrent`](../compiling/maven-plugin.md#wasm) でどちらかに決められます）。Linux では、2 回目以降のビルドを rontolisp のネイティブバイナリでコンパイルします（[`engine`](../compiling/maven-plugin.md#wasm)）。モジュールは同じで、時間も約 5 分のままですが、プロセッサ時間は約半分になり、メモリはモジュールごとのプロセスが約 4 GB ずつ使います。何も変えないビルドは何も再コンパイルしません。起動のコードを手で書いた同じ種類の
コントローラーの Worker（下の[例](#the-example)）は 1.50 MB です。

## 例

[`examples/java/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller)
は、上のコントローラーと起動のコードを Maven プロジェクトにしたものです。インタプリタ、JVM、
`wasmtime serve` のコンポーネント、Cloudflare Worker
（[`examples/cloudflare-workers/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/rest-controller)）
のどれでも、JDK と同じレスポンスを返します。Worker のモジュールは約 1.50 MB、gzip で 0.83 MB です
（[`--optimize=closed`](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)）。
Spring Framework の上の WebMvc.fn の hello world は 0.48 MB、gzip で 0.32 MB です
（[MVC.fn かアノテーションのコントローラーか](webmvc-fn.md#mvcfn-or-annotated-controllers)）。
[Spring Boot のアプリケーション](#a-spring-boot-application)と同じく、`mvn package` が `wasm` ゴールの
2 つ目の実行で Worker を `target/worker/` に書き出します。`webmvc` プロファイル（`mvn -Pwebmvc package`）は、
同じコントローラーをコンポーネントスキャンと Spring の AOT エンジンで動かします。その Worker は約 1.7 MB、
gzip で 0.9 MB で、node での最初のリクエストは 0.3 秒です。どちらのモジュールも、起動処理をコンパイル時に
実行すると小さくなり、インスタンスの最初のリクエストも短くなります。コンポーネントの実行は
`startupImage` で `config` を指定し（起動処理の `PORT` は未設定）、Worker の実行は既定のレベルで起動処理を
実行します。Spring のコンテキストが保持する開始時刻（`StaticWebApplicationContext.startupDate`）は、
インスタンスの開始時に読み直して書き込みます
（[起動処理をコンパイル時に実行する](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)）。
コンポーネントも `closed` でコンパイルし、1.57 MB、gzip で 0.86 MB です（既定のレベルでは 10.4 MB と 2.3 MB）。

[`examples/java/spring-proxies/`](https://github.com/making/rontolisp/tree/develop/examples/java/spring-proxies)
は、そのようなアプリケーションで Spring のプロキシ（プロキシされる `@Configuration` とクラスベースの AOP
プロキシ）を示します。プロファイルなしで `process-aot` と `wasm` ゴールがビルドし、JDK と同じように答えます
（[プロキシされる構成クラスと AOP プロキシ](#proxied-configurations-and-aop-proxies)）。
