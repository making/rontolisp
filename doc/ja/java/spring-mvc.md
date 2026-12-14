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
    public ResponseEntity<String> onIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body("error: " + ex.getMessage());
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
  `native-image` も必要とするものです。Spring の実行時ヒントとして Java で書きます。
  `META-INF/spring/aot.factories` が列挙する `RuntimeHintsRegistrar` で、そのヒントを Maven プラグインの
  [`runtime-hints`](../compiling/maven-plugin.md#runtime-hints) ゴールがメタデータとして書き出します
  （[コンポーネントスキャン](#component-scanning-through-springs-aot-engine)では AOT エンジンが書き出します）。
  - Commons Logging の `java.util.logging` のロガー。
  - この起動のコードでは `DispatcherServlet` が既定の戦略を使うため、`DispatcherServlet.properties` が
    挙げるクラスのうちコンテキストに bean のない戦略のものと、Spring が計算した名前で読む 2 つのリソース。
    [Spring Framework の上の WebMvc.fn](webmvc-fn.md#on-spring-framework-itself) と同じ宣言です。
    コンポーネントスキャンではどれも要りません。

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

  [`examples/java/rest-controller`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller/src/main/java/com/example/ApplicationRuntimeHints.java)
  はこれを `ApplicationRuntimeHints` で宣言し、`Application` だけが必要とするものには
  `onReachableType(Application.class)` の条件を付けています。そのコンテキストはハンドラーマッピングと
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

エンジンはプログラムの `RuntimeHintsRegistrar` も読みます。[宣言するもの](#what-to-declare)のロガーは
エンジンのメタデータに含まれます。戦略は Spring MVC の構成が作ります。Spring が `@Bean` ごとに推論する
破棄メソッド（名前で探す `close` メソッドか `shutdown` メソッド）には項目は要りません。

次のものは扱いません。**プロキシされる `@Configuration`** です。Spring は `@Bean` メソッドを持つ構成クラスの
サブクラスを CGLIB で作ります。CGLIB はプログラムの実行時にクラスを定義するため、Spring 自身のメッセージ
（`Could not enhance configuration class`）で失敗します。`proxyBeanMethods = false` と書き、
別の `@Bean` メソッドが必要とする bean はパラメーターで受け取ってください。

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
			</configuration>
		</execution>
	</executions>
</plugin>
```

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
		<startupImage>true</startupImage>
	</configuration>
</execution>
```

依存は Spring Initializr のものと 2 点で違います。Web サーバーを置き換え、2 つのライブラリを外します。

```xml
<dependency>
	<groupId>org.springframework.boot</groupId>
	<artifactId>spring-boot-starter-webmvc</artifactId>
	<exclusions>
		<exclusion>
			<groupId>org.springframework.boot</groupId>
			<artifactId>spring-boot-starter-tomcat</artifactId>
		</exclusion>
		<exclusion>
			<groupId>org.springframework.boot</groupId>
			<artifactId>spring-boot-starter-logging</artifactId>
		</exclusion>
		<exclusion>
			<groupId>org.yaml</groupId>
			<artifactId>snakeyaml</artifactId>
		</exclusion>
	</exclusions>
</dependency>
<dependency>
	<groupId>am.ik.servlet</groupId>
	<artifactId>servlet-httpserver-spring-boot</artifactId>
	<version>0.1.0-SNAPSHOT</version>
</dependency>
```

| 外すもの | 理由 | 代わりにアプリケーションが使うもの |
| --- | --- | --- |
| `spring-boot-starter-tomcat` | Tomcat はコンパイルできない | [`servlet-httpserver-spring-boot`](https://github.com/making/rontolisp/tree/develop/servlet-httpserver-spring-boot)。その自動構成が `servlet-httpserver` を Web サーバーにする。JDK でも同じ |
| `spring-boot-starter-logging` | logback はコンパイルできない | `java.util.logging` の上の Spring Boot のロギング。書式は Spring Boot のもの |
| `org.yaml:snakeyaml` | Worker のモジュールが 0.15 MB 大きくなる | `application.properties`。`application.yaml` は読めない |

このロギングが名前で探すものは `servlet-httpserver-spring-boot` の到達可能性メタデータが宣言し、bean の項目は
`process-aot` が書き出します。アプリケーションが書くメタデータはありません。

Jackson は、Spring Boot の依存管理が選ぶ 3.1 を、Spring と同じくソース jar からコンパイルします。
ハンドラーが返すレコードやマップを書き、`@RequestBody` のレコードを読みます。Spring Boot のエラーページも
その JSON です（`{"timestamp":"..","status":404,"error":"Not Found","path":"/nope"}`）。
Jackson がリフレクションで束縛するクラスは、`process-aot` がネイティブイメージのために登録するもの、
つまりハンドラーメソッドの引数と戻り値の型です。

JDK との違いはログにあり、レスポンスにはありません。Spring Boot は、`Starting` と `Started` の行から、
プログラムに値がないもの（プロセス ID、Java のバージョン、ユーザー、プロセスの稼働時間）を省きます。
プロセス ID はどの行でも `???` になります。最初の行は、ネイティブイメージと同じく
`Starting AOT-processed Application` です。JDK の側では、再パッケージした jar を `java -jar` で動かすと、
ログは `java.util.logging` 自身の 2 行の書式になります。`java.util.logging` はシステムクラスパスにある
フォーマッターしか見つけられず、Spring Boot のフォーマッターを使えないからです。`mvn spring-boot:run` の
ログは Spring Boot の書式です。

logback と YAML のほかに扱わないものは、[上](#component-scanning-through-springs-aot-engine)と同じ
**プロキシされる `@Configuration`** です。`process-aot` はその CGLIB のサブクラスをクラスファイルとして
書き出しますが、クラスファイルはコンパイルの対象ではないため、起動は Spring 自身のメッセージ
（`Could not enhance configuration class`）で失敗します。`proxyBeanMethods = false` と書いてください。

[`examples/java/spring-boot-webmvc/`](https://github.com/making/rontolisp/tree/develop/examples/java/spring-boot-webmvc)
がこの形のアプリケーションで、
[`examples/cloudflare-workers/spring-boot-webmvc/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/spring-boot-webmvc)
にその Worker の `wrangler.jsonc` があります。`mvn package` のあと `npx wrangler dev` で動きます。
この例で測った値は次のとおりです。

| | サイズ | gzip -9 | 起動 |
| --- | --- | --- | --- |
| コンポーネント（`wasmtime serve`） | 26,767,806 B | 5,788,559 | 最初のリクエストは 4.7〜4.8 秒。このときインスタンスが起動する |
| 同じものを `<optimize>size</optimize>` で | 17,156,080 B | 4,527,281 | 8.2〜8.4 秒 |
| Worker（`startupImage`） | 7,838,265 B | 2,813,242 | node 24 での最初のリクエストは 505〜521 ms |
| 起動処理をモジュールに残した Worker | 7,525,351 B | 2,606,223 | 2,149〜2,197 ms |

Jackson によって Worker のモジュールは 1.8 MB（gzip 後で 0.6 MB）大きくなりますが、Cloudflare の無料
プランの Worker に許される gzip 後 3 MiB に収まります。`mvn package` は、2 つのモジュールに約 11 分かかり、
メモリを約 6.4 GB 使います。何も変えないビルドは何も再コンパイルしません。起動のコードを手で書いた同じ種類の
コントローラーの Worker（下の[例](#the-example)）は 3.2 MB です。

## 例

[`examples/java/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller)
は、上のコントローラーと起動のコードを Maven プロジェクトにしたものです。インタプリタ、JVM、
`wasmtime serve` のコンポーネント、Cloudflare Worker
（[`examples/cloudflare-workers/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/rest-controller)）
のどれでも、JDK と同じレスポンスを返します。Worker のモジュールは約 3.2 MB、gzip で 1.2 MB です
（[`--optimize=closed`](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)）。
Spring Framework の上の WebMvc.fn の hello world は 2.7 MB、gzip で 1.0 MB です
（[MVC.fn かアノテーションのコントローラーか](webmvc-fn.md#mvcfn-or-annotated-controllers)）。`webmvc` プロファイル
（`mvn -Pwebmvc`、Worker は `./build.sh WebMvcApplication`）は、同じコントローラーをコンポーネントスキャンと
Spring の AOT エンジンで動かします。その Worker は約 4.0 MB、gzip で 1.5 MB で、node での最初のリクエストは
0.3 秒です。どちらのモジュールも、起動処理をコンパイル時に実行すると小さくなり、インスタンスの最初の
リクエストも短くなります。`build.sh` は `-Drontolisp.startup-image=true` でこれを明示的に指定しており、
コンパイルは 1 回で済みます
（[起動処理をコンパイル時に実行する](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)）。
