# Spring Framework の上のアノテーションのコントローラー

Spring MVC のアノテーション（`@RestController`、`@GetMapping`、`@PathVariable`、
`@RequestParam`、`@RequestBody`、`@ExceptionHandler`）で書いたコントローラーは、
Spring Framework 自身の `spring-webmvc` 7.1.0 の上で、[サブセット](index.md)のどのターゲットでも動きます。
`spring-webmvc` は、ソース jar からプログラムと一緒に、プログラムが到達する範囲でコンパイルされます
（[Spring Framework 自身の上で](webmvc-fn.md#on-spring-framework-itself)）。ソースは JDK で動かすものと同じで、
変更は要りません。レスポンスも JDK と同じです。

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
コンパイルしたプログラムにはクラスファイルがないため使えません。

## 宣言するもの

- **パラメーター名。** アノテーションが名前を書かないパラメーター（`@PathVariable String name`）の名前を、
  Spring はクラスから読みます。javac がそれを残すのは `-parameters` のときだけです。
  [`--java-parameters`](index.md#parameter-names---java-parameters) でコンパイルしてください。
  アノテーションに名前を書く方法もあります（`@PathVariable("name")`）。
- **到達可能性メタデータ**（[到達可能性メタデータによるリフレクション](index.md#reflection-from-reachability-metadata)）。
  [Spring Framework の上の WebMvc.fn](webmvc-fn.md#on-spring-framework-itself) が宣言するものに加えて、次のものです。
  - Spring のハンドラーマッピングが `handle` メソッドを名前で探す 3 つのクラス。
    `org.springframework.web.servlet.handler.AbstractHandlerMethodMapping$EmptyHandler`、
    `org.springframework.web.servlet.mvc.method.RequestMappingInfoHandlerMapping$HttpOptionsHandler`、
    `$HttpHeadQueryHandler` です。
  - コントローラーが使う、`@AliasFor` の属性を持つアノテーションそれぞれの `proxy`。
    Spring はこれを JDK のプロキシとして合成します。`RequestMapping`（`@GetMapping` などの裏にあるもの）、
    `PathVariable`、`RequestParam`、`ExceptionHandler` です。
  - `java.lang.reflect.ParameterizedType`、
    `org.springframework.core.SerializableTypeWrapper$SerializableTypeProxy`、
    `java.io.Serializable` の `proxy`。Spring はジェネリックなパラメーターや戻り値の型
    （`Map<String, Object>`、`ResponseEntity<String>`）をこれで包みます。

  JDK での実行を `native-image` のトレースエージェントにかけると、プロキシが列挙されます。
  [`examples/java/rest-controller`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller/src/main/resources)
  はメタデータを `src/main/resources` に置いています。

単純な型のパラメーター（`@RequestParam int a`）は、Spring の既定のプロパティエディター（`java.beans`、
[使える JDK のクラス](classes.md)）が変換します。`int` でない値はそこで `NumberFormatException` になり、
コントローラーの `IllegalArgumentException` の `@ExceptionHandler` が応答します。JDK と同じです。

## JSON

ボディは、アダプターに渡したコンバーターが読み書きします。例のコンバーターは
[tiny-json](https://github.com/making/tiny-json) のものです。`JsonObject`、`JsonArray`、`JsonNode` と、
単純な値の `Map` や `List` を扱います。数値は、Jackson が `Object` に束縛するときと同じ型
（`Integer`、`Long`、`BigInteger`、`Double`）になります。ほかのクラスは引き受けないので、
プログラムのクラスがリフレクションで束縛されることはありません。

## `@EnableWebMvc` の下で

Spring Boot を使わない Spring MVC のアプリケーションの多くが書く構成でも動きます。アノテーションで
構成するコンテキストに、`@EnableWebMvc` の構成クラスとコントローラーをクラスで渡します。ハンドラーマッピング、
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
AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext();
context.register(WebConfig.class, HelloController.class);
// the DispatcherServlet and the server as above
```

次のものは扱いません。

- **コンポーネントスキャン**（`@ComponentScan`、`scan(..)`）。パッケージのクラスファイルを読みますが、
  コンパイルしたプログラムにはクラスファイルがありません。クラスをひとつずつ登録してください。
- **プロキシされる `@Configuration`**。Spring は `@Bean` メソッドを持つ構成クラスのサブクラスを CGLIB で
  作ります。CGLIB はプログラムの実行時にクラスを定義するため、Spring 自身のメッセージ
  （`Could not enhance configuration class`）で失敗します。`proxyBeanMethods = false` と書き、
  別の `@Bean` メソッドが必要とする bean はパラメーターで受け取ってください。

到達可能性メタデータには、上で挙げたものに加えて、Spring の構成がリフレクションで作るものを宣言します。
コンテキストが名前で登録するプロセッサー（`ConfigurationClassPostProcessor`、
`AutowiredAnnotationBeanPostProcessor`、`EventListenerMethodProcessor`、`DefaultEventListenerFactory`）、
`DelegatingWebMvcConfiguration` のコンストラクタと `setConfigurers`、`WebMvcConfigurationSupport` の
`@Bean` メソッド、それらが返すもののクラスです。例の項目はこれらを、`AnnotationConfigWebApplicationContext`
を条件にして挙げています。

## 例

[`examples/java/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller)
は、上のコントローラーと起動のコードを Maven プロジェクトにしたものです。インタプリタ、JVM、
`wasmtime serve` のコンポーネント、Cloudflare Worker
（[`examples/cloudflare-workers/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/rest-controller)）
のどれでも、JDK と同じレスポンスを返します。Worker のモジュールは約 4.2 MB、gzip で 1.4 MB です
（[`--optimize=closed`](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)）。
Spring Framework の上の WebMvc.fn の hello world は 3.9 MB、gzip で 1.3 MB です。`webmvc` プロファイル
（`mvn -Pwebmvc`、Worker は `./build.sh WebMvcApplication`）は、同じコントローラーを `@EnableWebMvc` の
下で動かします。その Worker は約 5.1 MB、gzip で 1.6 MB です。この Worker の起動処理（Spring MVC 自身の
設定が作る Bean）は、モジュールに残されます。コンパイル時に実行しても、モジュールが小さく
ならないためです。1 つ目の Worker も、起動処理をコンパイル時に実行すると、圧縮後のモジュールは
小さくなりません。それでも、その `build.sh` は `-Drontolisp.startup-image=true` でコンパイル時の実行を
指定しています。モジュールが 0.1 MB 小さくなり、インスタンスの最初のリクエストも短くなるためです
（[起動処理をコンパイル時に実行する](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)）。
