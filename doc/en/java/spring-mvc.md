# Annotated controllers on Spring Framework

A controller of Spring MVC's annotations -- `@RestController`, `@GetMapping`,
`@PathVariable`, `@RequestParam`, `@RequestBody`, `@ExceptionHandler` -- serves on every
target of the [subset](index.md) over Spring Framework's own `spring-webmvc` 7.1.0, compiled
with the program from its sources jars as far as the program reaches them
([On Spring Framework itself](webmvc-fn.md#on-spring-framework-itself)). The source is the
one a JDK runs, unchanged, and it answers as a JDK does.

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

## The bootstrap

No Spring Boot and no `@EnableWebMvc`: a `DispatcherServlet` over a context holding the
controller, the handler mapping that finds its `@RequestMapping` methods and the handler
adapter that calls them, given the converters of the bodies. The strategies the context has
none of are `DispatcherServlet`'s defaults.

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

Each bean is registered by the program: there is no component scanning, which reads the
class files of a package, and a compiled program has none.

## What to declare

- **Parameter names.** Spring reads the name of a parameter whose annotation names none
  (`@PathVariable String name`) from the class, where javac keeps it only with `-parameters`:
  compile with [`--java-parameters`](index.md#parameter-names---java-parameters). Or name it
  in the annotation (`@PathVariable("name")`).
- **Reachability metadata** ([Reflection from reachability
  metadata](index.md#reflection-from-reachability-metadata)), beside what
  [WebMvc.fn on Spring Framework](webmvc-fn.md#on-spring-framework-itself) declares:
  - three classes whose `handle` method Spring's handler mapping finds by name:
    `org.springframework.web.servlet.handler.AbstractHandlerMethodMapping$EmptyHandler`,
    `org.springframework.web.servlet.mvc.method.RequestMappingInfoHandlerMapping$HttpOptionsHandler`
    and `$HttpHeadQueryHandler`;
  - a `proxy` of each annotation with `@AliasFor` attributes the controller uses, which
    Spring synthesizes as a JDK proxy: `RequestMapping` (behind `@GetMapping` and the
    like), `PathVariable`, `RequestParam`, `ExceptionHandler`;
  - the `proxy` of `java.lang.reflect.ParameterizedType`,
    `org.springframework.core.SerializableTypeWrapper$SerializableTypeProxy` and
    `java.io.Serializable`, of which Spring wraps a generic parameter or return type
    (`Map<String, Object>`, `ResponseEntity<String>`).

  `native-image`'s tracing agent lists the proxies of a run on a JDK.
  [`examples/java/rest-controller`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller/src/main/resources)
  keeps the metadata in its `src/main/resources`.

A parameter of a simple type (`@RequestParam int a`) is converted by Spring's default
property editors, `java.beans` ([The JDK classes](classes.md)). A value that is no `int`
fails there with a `NumberFormatException`, which the controller's `@ExceptionHandler` of
`IllegalArgumentException` answers, as on a JDK.

## JSON

A body is read and written by the converters the adapter is given. The example's is
[tiny-json](https://github.com/making/tiny-json)'s: its `JsonObject`, `JsonArray` and
`JsonNode`, and a `Map` or a `List` of plain values, whose numbers are what Jackson binds to
an `Object` (`Integer`, `Long`, `BigInteger`, `Double`). It claims no other class, so no class
of the program is bound by reflection.

## Under `@EnableWebMvc`

The configuration most Spring MVC applications without Spring Boot write serves too: an
annotation-config context given an `@EnableWebMvc` configuration and the controller by their
classes. Spring MVC's own configuration makes the handler mapping, the adapter and the other
strategies, and a `WebMvcConfigurer` customizes them.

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

Not covered:

- **Component scanning** (`@ComponentScan`, `scan(..)`): it reads the class files of a
  package, and a compiled program has none. Register each class.
- **A proxied `@Configuration`**: Spring makes a subclass of a configuration with `@Bean`
  methods by CGLIB, which defines a class where the program runs; it fails with Spring's own
  message (`Could not enhance configuration class`). Write `proxyBeanMethods = false`, and
  pass a bean another `@Bean` method needs as its parameter.

Reachability metadata declares, beside the above, what Spring's configuration creates by
reflection: the processors the context registers by name (`ConfigurationClassPostProcessor`,
`AutowiredAnnotationBeanPostProcessor`, `EventListenerMethodProcessor`,
`DefaultEventListenerFactory`), the constructor of `DelegatingWebMvcConfiguration` and its
`setConfigurers`, the `@Bean` methods of `WebMvcConfigurationSupport`, and the classes of
what those answer. The example's entries name them, conditioned on
`AnnotationConfigWebApplicationContext`.

## The example

[`examples/java/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller)
is the controller and the bootstrap above in a Maven project; on the interpreter, the JVM, a
component under `wasmtime serve` and a Cloudflare Worker
([`examples/cloudflare-workers/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/rest-controller))
it answers as a JDK does. The Worker's module is some 3.5 MB, 1.3 MB with gzip
([`--optimize=closed`](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed));
WebMvc.fn's hello world on Spring Framework is 3.2 MB, 1.2 MB with gzip. Its `webmvc`
profile (`mvn -Pwebmvc`, `./build.sh WebMvcApplication` for the Worker) serves the same
controller under `@EnableWebMvc`: a Worker of some 4.2 MB, 1.5 MB with gzip, whose start-up
-- the beans of Spring MVC's own configuration -- is left to the module, which would be no
smaller for it. The first Worker's module is 0.09 MB smaller for its start-up run where the
program is compiled, though hardly smaller compressed, and an instance's first request
shorter; its `build.sh` asks for that outright (`-Drontolisp.startup-image=true`), which
compiles the program once
([The Start-Up Run Where the Program Is Compiled](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)).
