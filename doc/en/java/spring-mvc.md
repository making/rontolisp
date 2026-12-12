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

Each bean is registered by the program. A component scan, which reads the class files of a
package that a compiled program has none of, goes through Spring's AOT engine
([below](#component-scanning-through-springs-aot-engine)).

## What to declare

- **Parameter names.** Spring reads the name of a parameter whose annotation names none
  (`@PathVariable String name`) from the class, where javac keeps it only with `-parameters`:
  compile with [`--java-parameters`](index.md#parameter-names---java-parameters). Or name it
  in the annotation (`@PathVariable("name")`).
- **Reachability metadata** ([Reflection from reachability
  metadata](index.md#reflection-from-reachability-metadata)), what `native-image` needs too:
  - Commons Logging's `java.util.logging` logger and a `proxy` of each annotation with
    `@AliasFor` attributes the controller uses, which Spring synthesizes as a JDK proxy:
    `RequestMapping` (behind `@GetMapping` and the like), `PathVariable`, `RequestParam`,
    `ExceptionHandler`;
  - with this bootstrap, which leaves `DispatcherServlet` its default strategies, the classes
    `DispatcherServlet.properties` lists and the two resources Spring reads by computed
    names, as [WebMvc.fn on Spring Framework](webmvc-fn.md#on-spring-framework-itself)
    declares them. A [component scan](#component-scanning-through-springs-aot-engine) needs
    none of them.

  Spring's lookups by constants need no entry, as on a JDK: a class literal and a constant
  name, also through a helper (`ClassUtils.getMethod(EmptyHandler.class, "handle")`), and a
  constant name looked up in a class Spring computes (`getMethod("close")` of a bean's class,
  `NoSuchMethodException` where the class has no such method).

  Spring wraps no generic type in a proxy, as in a native image
  ([Deviations](deviations.md#what-differs): `org.graalvm.nativeimage.imagecode`).

  `native-image`'s tracing agent lists the proxies of a run on a JDK.
  [`examples/java/rest-controller`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller/src/main/resources)
  keeps the metadata in its `src/main/resources`, what only `Application` needs under the
  condition `"typeReached": "com.example.Application"`.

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

## Component scanning through Spring's AOT engine

The configuration most Spring MVC applications without Spring Boot write serves too: the
main class is the configuration, whose `@ComponentScan` finds the controller and an
`@EnableWebMvc` configuration. Spring MVC's own configuration makes the handler mapping, the
adapter and the other strategies, and a `WebMvcConfigurer` customizes them.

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

A component scan reads the class files of a package, and a compiled program has none.
Spring's answer for a native image is the answer here: its AOT engine refreshes the context
where the program is built, on a JDK, and writes what the scan, the conditions and the bean
definitions decided as Java source -- an `ApplicationContextInitializer` and the bean
definitions, made with no reflection -- beside the runtime hints as reachability metadata.
The [Maven plugin](../compiling/maven-plugin.md#process-aot)'s `process-aot` goal runs it, as
Spring Boot's does, and its `wasm` goal compiles what it generated with the program. The
program takes the way it takes in a native image, where `AotDetector.useGeneratedArtifacts()`
is true ([Deviations](deviations.md#what-differs): `org.graalvm.nativeimage.imagecode`); on a
JDK the same jar scans its classes, and starts from the generated ones under
`-Dspring.aot.enabled=true`.

Reachability metadata declares, beside the engine's, the logger and the proxies of [What to
declare](#what-to-declare): Spring MVC's configuration makes the strategies, and the destroy
method Spring infers of each `@Bean` (a `close` or `shutdown` method it looks up by name)
needs no entry.

Not covered: **a proxied `@Configuration`**. Spring makes a subclass of a configuration with
`@Bean` methods by CGLIB, which defines a class where the program runs; it fails with
Spring's own message (`Could not enhance configuration class`). Write
`proxyBeanMethods = false`, and pass a bean another `@Bean` method needs as its parameter.

## The example

[`examples/java/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller)
is the controller and the bootstrap above in a Maven project; on the interpreter, the JVM, a
component under `wasmtime serve` and a Cloudflare Worker
([`examples/cloudflare-workers/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/rest-controller))
it answers as a JDK does. The Worker's module is some 3.5 MB, 1.3 MB with gzip
([`--optimize=closed`](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed));
WebMvc.fn's hello world on Spring Framework is 3.2 MB, 1.2 MB with gzip. Its `webmvc`
profile (`mvn -Pwebmvc`, `./build.sh WebMvcApplication` for the Worker) serves the same
controller through the component scan and Spring's AOT engine: a Worker of some 4.3 MB,
1.6 MB with gzip, whose first request under node takes 0.3 s. Each module is smaller for its
start-up run where the program is compiled, and an instance's first request shorter;
`build.sh` asks for that outright (`-Drontolisp.startup-image=true`), which compiles the
program once
([The Start-Up Run Where the Program Is Compiled](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)).
