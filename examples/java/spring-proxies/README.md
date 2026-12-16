# Spring's proxies on Spring Framework: `spring-proxies/`

A Spring Framework 7.1.0 application without Spring Boot, written as
[`rest-controller`](../rest-controller/README.md)'s `WebMvcApplication` is: the configuration
[`Application`](src/main/java/com/example/Application.java) is the main class and its
`@ComponentScan` finds the controllers and the `@EnableWebMvc` configuration
[`WebConfig`](src/main/java/com/example/WebConfig.java). It shows the classes Spring makes by
CGLIB -- a proxied `@Configuration` and class-based AOP proxies -- which Spring's AOT engine
writes as class files where the program is built
([Proxied configurations and AOP proxies](../../../doc/en/java/spring-mvc.md#proxied-configurations-and-aop-proxies)).

| Request | Answer |
| --- | --- |
| `GET /converter` | `true`: the proxied `@Bean` method answers the one converter bean however often it is called |
| `GET /proxy` | `hello lazy advised:hello`: a scoped proxy, a `@Lazy` injection and an advised `ProxyFactoryBean` |

[`ConverterController`](src/main/java/com/example/ConverterController.java) maps
`GET /converter`: `WebConfig` is a proxied `@Configuration`, its `jsonConverter` `@Bean` method
called again by `WebConfig.configureMessageConverters` answers the converter bean Spring MVC
was given. [`ProxyController`](src/main/java/com/example/ProxyController.java) maps
`GET /proxy`: `WebConfig`'s `greeter` is a scoped proxy (`@Scope(proxyMode =
ScopedProxyMode.TARGET_CLASS)`), `service` is injected through a class-typed `@Lazy`
parameter, and `speaker` is a `ProxyFactoryBean` with an advice over a class with no
interface.

It is a Maven project ([`examples/java/`](../README.md)) and listens on the port of the `PORT`
environment variable, 8080 without one:

```bash
cd examples/java/spring-proxies
mvn package               # target/spring-proxies.wasm, a component, and target/worker/
mvn exec:exec             # JDK
wasmtime serve --addr 127.0.0.1:8080 target/spring-proxies.wasm
```

```bash
curl http://localhost:8080/converter
curl http://localhost:8080/proxy
```

```
true
hello lazy advised:hello
```

`mvn package` runs Spring's AOT engine on the application before the `wasm` goal (the
plugin's `process-aot`): the component starts from the initializer and the bean definitions it
generated in `target/spring-aot/main`, and compiles from the class files the engine wrote the
CGLIB subclasses of `WebConfig` and of the three class-based AOP proxies, as a native image
does. On a JDK, `mvn exec:exec` scans the classes, and
`mvn prepare-package exec:exec -Dspring.aot.enabled=true` starts from the generated ones.
Its reachability metadata in
[`src/main/resources`](src/main/resources/META-INF/native-image/com.example/spring-proxies/reachability-metadata.json)
is Commons Logging's logger alone; what the engine's hints need is generated beside the
sources.

`mvn package` writes a closed Cloudflare Worker module, its glue (`worker.js`) and its entry
(`index.js`) in `target/worker/` from a second execution of the `wasm` goal.

The JDK legs work; the wasm goal does not compile this application yet (the compiler
fails on the CGLIB `FastClass` Spring's AOT output holds), so its module sizes are not
measured yet.
