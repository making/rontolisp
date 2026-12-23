# Annotated controllers on Spring Framework: `rest-controller/`

A controller of Spring MVC's annotations,
[`HelloController`](src/main/java/com/example/HelloController.java), behind a
`DispatcherServlet` that [`Application`](src/main/java/com/example/Application.java) starts on
[`servlet-httpserver`](https://github.com/making/rontolisp/tree/develop/servlet-httpserver),
over Spring Framework's own `spring-webmvc` 7.1.0, compiled with the program from its sources
jars. No Spring Boot and no `@EnableWebMvc`: the context holds the controller, a
`RequestMappingHandlerMapping` and a `RequestMappingHandlerAdapter` given the converters.

| Request | Answer |
| --- | --- |
| `GET /` | `Hello World!` |
| `GET /hello/Spring` | `Hello, Spring!`; `?greeting=Hi` for `Hi, Spring!` |
| `GET /add?a=2&b=3` | `5`; `b` is 1 when absent, no `a` is a 400, `a=x` the exception handler's 400 |
| `GET /fail` | the exception handler's 400 |
| `POST /echo` | a JSON object as tiny-json's `JsonObject`, answered inside another |
| `POST /kind` | any JSON value as a `JsonNode`, and its kind |
| `POST /map` | a JSON object as a `Map<String, Object>`, answered with the class of each member |

A body of another type than `application/json` is a 415, a path no method maps a 404. The
JSON is [tiny-json](https://github.com/making/tiny-json)'s, read and written by its
`am.ik.json.spring.TinyJsonHttpMessageConverter`:
tiny-json's values, and a `Map` or a `List` of plain values, its numbers as Jackson binds them
to an `Object` (`Integer`, `Long`, `BigInteger`, `Double`). No class of the application is
bound by reflection.

The parameters are named by their declarations (`@PathVariable String name`): the pom compiles
with javac's `-parameters` (`maven.compiler.parameters`), and the plugin with
`--java-parameters`. What Spring finds by a name it computes where the program runs is
declared by the reachability metadata in
[`src/main/resources`](src/main/resources/META-INF/native-image/com.example/rest-controller/reachability-metadata.json):
Commons Logging's logger, and on the condition that `Application` is reached the classes
`DispatcherServlet.properties` lists but the handler mapping and adapters, which its context has
a bean in the place of, and the two resources Spring reads
([Annotated controllers on Spring Framework](../../../doc/en/java/spring-mvc.md)). The JDK
proxies of the annotations Spring synthesizes need no entry.

It is a Maven project ([`examples/java/`](../README.md)) and listens on the port of the `PORT`
environment variable, 8080 without one:

```bash
cd examples/java/rest-controller
mvn package               # target/rest-controller.wasm, a component, and target/worker/
mvn exec:exec             # JDK
wasmtime serve --addr 127.0.0.1:8080 target/rest-controller.wasm
```

```bash
curl http://localhost:8080/hello/Spring
curl -H 'Content-Type: application/json' -d '{"x": 1, "y": [2.5]}' http://localhost:8080/map
```

```
Hello, Spring!
{"received":{"x":1,"y":[2.5]},"types":{"x":"Integer","y":"ArrayList"}}
```

The component is compiled
[`closed`](../../../doc/en/compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed),
with its start-up run where it is compiled
([`startupImage`](../../../doc/en/compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed))
`config` (the start time Spring's context keeps, `StaticWebApplicationContext.startupDate`, is
written again where an instance starts):
1.69 MB (gzip -9 0.90 MB) against 10.9 MB (2.3 MB) at the default level, and `wasmtime serve`
compiles it in 12 s of CPU time instead of 140 before it listens. An instance takes one
request at a time; the handlers wait for nothing, and sixteen requests at once are answered as
fast as at the default level, the host starting a dozen instances for them at either level. The
start-up's `PORT` is the build's, none: `wasmtime serve --addr` picks the port.

[`WebMvcApplication`](src/main/java/com/example/WebMvcApplication.java) serves the same
controller under `@EnableWebMvc`, as an application without Spring Boot is written: it is the
configuration, whose `@ComponentScan` finds the controller and
[`WebConfig`](src/main/java/com/example/WebConfig.java), whose `WebMvcConfigurer` adds the
converter. `mvn -Pwebmvc package` takes it as the main class and runs Spring's AOT engine on
it before the `wasm` goal (the plugin's `process-aot`): the component starts from the
initializer and the bean definitions it generated in `target/spring-aot/main`, as a native
image does. On a JDK, `mvn -Pwebmvc exec:exec` scans the classes, and
`mvn -Pwebmvc prepare-package exec:exec -Dspring.aot.enabled=true` starts from the generated
ones. Of the metadata, the engine's hints need only Commons Logging's logger beside them: the
rest is conditioned on `Application`, which this main does not reach ([Component scanning through Spring's AOT
engine](../../../doc/en/java/spring-mvc.md#component-scanning-through-springs-aot-engine)).

[`spring-proxies/`](../spring-proxies/README.md) shows Spring's proxies: a proxied
`@Configuration` and class-based AOP proxies.

`mvn package` writes the Cloudflare Worker of
[`cloudflare-workers/rest-controller/`](../../cloudflare-workers/rest-controller) too, in
`target/worker/`, from a second execution of the `wasm` goal; under `-Pwebmvc`, the one of
`WebMvcApplication`.
