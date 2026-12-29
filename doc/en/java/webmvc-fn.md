# A WebMvc.fn application

Routes written as functions, in the style of Spring MVC's
[functional endpoints](https://docs.spring.io/spring-framework/reference/web/webmvc-functional.html)
(WebMvc.fn), serve on every target of the [subset](index.md), on
[`webmvc-fn-lite`](https://github.com/making/rontolisp/tree/develop/webmvc-fn-lite) or on
Spring Framework's own `spring-webmvc` ([below](#on-spring-framework-itself)).
`webmvc-fn-lite` is a part of WebMvc.fn under the names and the signatures of Spring
Framework's classes, on the Servlet API alone, so that the same source compiles against both;
a program on it is a fraction of the size. It lives in this repository for now and depends on
nothing of rontolisp. It is not Spring Framework and not a product of its authors.

The routes:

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

What starts them, a `DispatcherServlet` on [a servlet container](servlet.md):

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

(the imports are Spring Framework's: `org.springframework.web.servlet.function`,
`org.springframework.web.servlet.function.support`, `org.springframework.web.servlet`,
`org.springframework.web.servlet.mvc.annotation`, `org.springframework.web.servlet.mvc.support`,
`org.springframework.web.context.support`, `org.springframework.http.converter`,
`org.springframework.http.converter.json`; and `am.ik.servlet.httpserver.ServletHttpServer`)

The handler adapter and the two exception resolvers are what `DispatcherServlet` would make
for handler functions anyway; on Spring Framework, a context holding them keeps it from
making its defaults for annotated controllers too, and the program is smaller
([below](#mvcfn-or-annotated-controllers)). A context without them works the same.

The module's sources jar joins the program's
[source path](index.md#using-a-third-party-library) beside the container's. Both are
released under rontolisp's version; the newest is on
[Maven Central](https://central.sonatype.com/artifact/am.ik.spring/webmvc-fn-lite):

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

## What is there

Routes (`GET` .. `OPTIONS`, `route`, `add`), routes nested under a path or a predicate
(`path`, `nest`), filters (`filter`, `before`, `after`), error handlers (`onError`); the
predicates by method, path, header fields and parameters with `and`, `or` and `negate`;
path variables, `**` and `{*rest}`; a request's parameters, fields, attributes and body
(`body(Class)`); a response's status, fields and body. The full list, and what is not there,
is in the module's
[README](https://github.com/making/rontolisp/blob/develop/webmvc-fn-lite/README.md). A
member that is not there is `cannot find symbol` where the program is compiled: nothing is
ignored.

Three classes have Spring Framework's names and less behind them:

- **`JacksonJsonHttpMessageConverter` has no Jackson.** It writes and reads the values JSON
  has: a `Map`, a `Collection`, a `String`, a `Number`, a `Boolean`, `null`, an enum constant
  as its name. A body is read into a `Map` or a `List` (`request.body(Map.class)`). An
  object of a class of the program's own -- a record, a bean -- is refused by its name:
  mapping one needs reflection.
- **`DispatcherServlet`** dispatches to handler functions alone: no controllers, no views.
  It runs them through the context's `HandlerAdapter`s and answers an exception through its
  `HandlerExceptionResolver`s; where the context has none, through a `HandlerFunctionAdapter`,
  a `ResponseStatusExceptionResolver` and a `DefaultHandlerExceptionResolver`, as Spring
  Framework does for a handler function.
- **`StaticWebApplicationContext`** holds the objects it is handed by name; it injects
  nothing.

A regular expression in a path variable (`{id:[0-9]+}`) is refused when the route is made.

## The same source on a JDK

`javac` compiles the two classes against the module's jar and they run on
`servlet-httpserver` as any [Servlet application](servlet.md) does. Against Spring
Framework's own jars (`spring-webmvc`, with Jackson for the JSON converter) the same source
compiles unchanged, and answers the same: the module's tests run one application on both
and compare every answer. `servlet-httpserver` runs Spring Framework too, under a JDK: its
`ServletContainerInitializer` asks for classes with `@HandlesTypes`, which the container
[hands it](servlet.md#annotations) from the class path.

[`examples/java/hello-mvcfn/`](https://github.com/making/rontolisp/tree/develop/examples/java/hello-mvcfn)
shows it in a Maven project: `mvn -Pspring exec:exec` runs the same source on
`spring-webmvc` in the place of the module.

[`examples/java/mvcfn/`](https://github.com/making/rontolisp/tree/develop/examples/java/mvcfn)
is a small JSON API written this way -- a nested path, path variables, a query parameter, a
request body, a filter and an error handler -- with how to run it on the four targets and
on a JDK. Its JSON is [tiny-json](https://github.com/making/tiny-json)'s, read and written by
tiny-json's own `am.ik.json.spring.TinyJsonHttpMessageConverter` in the place of
`JacksonJsonHttpMessageConverter`.
[`examples/java/shiori/`](https://github.com/making/rontolisp/tree/develop/examples/java/shiori)
is a web application of HTML pages written this way: its handlers answer the text of
jmustache's templates, and a form is read from `params()` by a YAVI schema.

## On Spring Framework itself

`spring-webmvc` 7.1.0 and what it depends on are compiled from their sources jars with the
program, as far as it reaches them (`--java-source-dep org.springframework:spring-webmvc:7.1.0`),
on every target. What Spring finds by a name it computes where the program runs is declared
by [reachability metadata](index.md#reflection-from-reachability-metadata), as `native-image`
needs it: the classes `DispatcherServlet.properties` lists, which `DispatcherServlet` makes
when the context holds no bean of their kinds, Commons Logging's `java.util.logging`
logger, and the two resources Spring reads by computed names, `DispatcherServlet.properties`
and `META-INF/spring.factories`, so the output carries those and not every file of the jars
([Resources](index.md#resources)). `examples/java/hello-mvcfn` and `examples/java/mvcfn` keep
it in their `src/main/resources`
([`hello-mvcfn`'s](https://github.com/making/rontolisp/tree/develop/examples/java/hello-mvcfn/src/main/resources)):
on `webmvc-fn-lite` none of the classes and resources it names is there, and nothing of it
is used. `mvn -Pspring package` compiles either on `spring-webmvc`. Both answer as a JDK
does on it, on the interpreter, the JVM, a component and a Cloudflare Worker
([`examples/cloudflare-workers/hello-mvcfn-spring/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/hello-mvcfn-spring)),
which `hello-mvcfn`'s `mvn -Pspring package` writes in `target/worker/`.

The price is size: the hello world's Worker module is 0.48 MB, 0.32 MB with gzip, where
`webmvc-fn-lite`'s is 0.20 MB. It is compiled
[`--optimize=closed`](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed): at
`--optimize=size` it is 4.1 MB, 1.5 MB with gzip. There each function a thread can be
suspended in has a second form, which Spring's synchronized regions make of most of what the
program reaches, and the start-up is in the module; at `closed` no thread leaves a function in
its middle, and the module is
[what a request can reach from the started program](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed).

Controllers of Spring MVC's annotations (`@RestController`) on Spring Framework are
[Annotated controllers on Spring Framework](spring-mvc.md).

### MVC.fn or annotated controllers

On Spring Framework, MVC.fn is the smaller of the two. `DispatcherServlet` makes the default
of each kind of strategy its context holds no bean of, from the classes
`DispatcherServlet.properties` lists: for the handler adapters and the exception resolvers,
those of annotated controllers (`RequestMappingHandlerAdapter`,
`ExceptionHandlerExceptionResolver`) beside those of handler functions, and a program that
makes them carries them. A context holding a `HandlerFunctionAdapter`, a
`ResponseStatusExceptionResolver` and a `DefaultHandlerExceptionResolver`, as the bootstrap
above does, gets the handler functions' alone and answers the same: without a
`@ControllerAdvice` bean, `ExceptionHandlerExceptionResolver` answers no exception. Its
runtime hints then name four defaults, not eleven. The Cloudflare Worker modules
(`--optimize=closed`):

| Program | Worker module | gzip -9 |
| --- | --- | --- |
| [`hello-mvcfn`](https://github.com/making/rontolisp/tree/develop/examples/java/hello-mvcfn), MVC.fn | 0.48 MB | 0.32 MB |
| [`mvcfn`](https://github.com/making/rontolisp/tree/develop/examples/java/mvcfn), MVC.fn | 1.34 MB | 0.74 MB |
| [`rest-controller`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller), `@RestController` ([Annotated controllers](spring-mvc.md)) | 1.50 MB | 0.83 MB |

So `mvcfn` is some 11% smaller than `rest-controller`, with gzip too, and without the three
beans it is some 6% larger. The other defaults (the
locale resolver, the view resolver, the view name translator, the flash map manager) are
some 0.03 MB more, not worth four beans of the program's own.
