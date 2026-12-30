# Annotated controllers on Spring Framework

A controller of Spring MVC's annotations -- `@RestController`, `@GetMapping`,
`@PathVariable`, `@RequestParam`, `@RequestBody`, `@ExceptionHandler` -- serves on every
target of the [subset](index.md) over Spring Framework's own `spring-webmvc` 7.1.0, compiled
with the program from its sources jars as far as the program reaches them
([On Spring Framework itself](webmvc-fn.md#on-spring-framework-itself)). The source is the
one a JDK runs, unchanged, and it answers as a JDK does. [A Spring Boot
application](#a-spring-boot-application) needs no bootstrap and declares nothing: the
sections before it are for an application without Spring Boot.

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
  - Commons Logging's `java.util.logging` logger;
  - with this bootstrap, which leaves `DispatcherServlet` its default strategies, the classes
    `DispatcherServlet.properties` lists of the strategies the context has no bean of and
    the two resources Spring reads by computed names, as [WebMvc.fn on Spring
    Framework](webmvc-fn.md#on-spring-framework-itself) declares them. A [component
    scan](#component-scanning-through-springs-aot-engine) needs none of them.

  Spring's lookups by constants need no entry, as on a JDK: a class literal and a constant
  name, also through a helper (`ClassUtils.getMethod(EmptyHandler.class, "handle")`), and a
  constant name looked up in a class Spring computes (`getMethod("close")` of a bean's class,
  `NoSuchMethodException` where the class has no such method).

  Spring wraps no generic type in a proxy, as in a native image
  ([Deviations](deviations.md#what-differs): `org.graalvm.nativeimage.imagecode`). The
  annotations Spring synthesizes as JDK proxies, those with `@AliasFor` attributes
  (`RequestMapping` behind `@GetMapping` and the like, `PathVariable`, `RequestParam`,
  `ExceptionHandler`), need no entry either: the list of an annotation interface the
  program writes has its proxy class.

  [`examples/java/rest-controller`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller/src/main/resources)
  keeps the metadata in its `src/main/resources`, what only `Application` needs under the
  condition `"typeReached": "com.example.Application"`: its context has a handler mapping and
  a handler adapter, so the defaults are those of the other strategies.

A parameter of a simple type (`@RequestParam int a`) is converted by Spring's default
property editors, `java.beans` ([The JDK classes](classes.md)). A value that is no `int`
fails there with a `NumberFormatException`, which the controller's `@ExceptionHandler` of
`IllegalArgumentException` answers, as on a JDK.

## JSON

A body is read and written by the converters the adapter is given. The example's is
[tiny-json](https://github.com/making/tiny-json)'s `am.ik.json.spring.TinyJsonHttpMessageConverter`
(`spring-web` is an optional dependency of tiny-json): its `JsonObject`, `JsonArray` and
`JsonNode`, and a `Map` or a `List` of plain values, whose numbers are what Jackson binds to
an `Object` (`Integer`, `Long`, `BigInteger`, `Double`); `new TinyJsonHttpMessageConverter(false)`
leaves the `Map` and the `List` to another converter. It claims no other class, so no class
of the program is bound by reflection. A Spring Boot application has Jackson's converters
from its starter ([A Spring Boot application](#a-spring-boot-application)).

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

The program's reachability metadata declares, beside the engine's, the logger of [What to
declare](#what-to-declare): Spring MVC's configuration makes the strategies, and the destroy
method Spring infers of each `@Bean` (a `close` or `shutdown` method it looks up by name)
needs no entry.

### Proxied configurations and AOP proxies

A `@Configuration` that writes no `proxyBeanMethods = false` is **proxied**: a call of its
`@Bean` method, another method's or Spring's, answers the bean, not a second one. Spring makes
such a configuration's subclass by CGLIB. Where the program runs nothing can define a class,
so, as for a native image, the AOT engine writes the subclass where the program is built, as
class files (the subclass and the two `FastClass`es its method proxies index), which
`process-aot` puts beside the program's classes. The subset reads a class no source declares
from its class file ([Using a third-party library](index.md#using-a-third-party-library)), so
those classes are compiled with the program and a `@Bean` method called again answers the bean,
on every backend. A program that starts from no AOT engine's output still fails with Spring's
own message (`Could not enhance configuration class`), as a native image does: there,
`proxyBeanMethods = false`, with a bean another `@Bean` method needs taken as its parameter,
needs none.

Class-based AOP proxies of Spring AOP work the same way: a `@Bean` with
`@Scope(proxyMode = ScopedProxyMode.TARGET_CLASS)`, a class-typed `@Lazy` parameter and an
advised `ProxyFactoryBean` of a class with no interface each go through
`DefaultAopProxyFactory.createAopProxy`, which asks `Class.isSynthetic()` and
`Class.isSealed()`. The AOT engine writes each CGLIB proxy class as a class file too (a
`Factory` of its own callbacks); the subset reads it as it reads the configuration's
subclass, and the proxies answer as on a JDK. `Class.isSynthetic()` answers `true` for a
lambda's class alone.

[`examples/java/spring-proxies`](https://github.com/making/rontolisp/tree/develop/examples/java/spring-proxies)
shows both: a proxied `WebConfig` whose `@Bean` method `configureMessageConverters` calls
(`GET /converter` answers `true`), and a scoped proxy, a `@Lazy` injection and an advised
`ProxyFactoryBean` (`GET /proxy` answers `hello lazy advised:hello`).

## A Spring Boot application

A Spring Boot 4.2.0 application is compiled as Spring Initializr writes it:
`@SpringBootApplication` and `SpringApplication.run`, the starter's auto-configuration, the
component scan, `application.properties`, `@Value` and JSON through Jackson, the starter's
default. It has no bootstrap, no configuration class, no converter and no reachability
metadata of its own, and answers as on a JDK.

```console
@SpringBootApplication
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

}
```

The build is Spring Boot's for a GraalVM native image with the `wasm` goal in the place of
`native-image`. Spring Boot's own `process-aot` evaluates the auto-configuration and its
conditions where the application is built, on the JDK; the
[Maven plugin](../compiling/maven-plugin.md#process-aot)'s `wasm` goal compiles what it
generated with the program and, from their sources jars, what they reach of Spring Boot and
Spring Framework. One `mvn package` writes the jar and the module:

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

The component runs the application on one thread
([`--optimize=closed`](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)),
its start-up run where the module is compiled (`startupImage` `all`): `SpringApplication.run`
has ended when an instance starts, so a first request is answered in 0.1 s where it takes
1.1 s or more otherwise. **What Spring Boot asks its host as it starts is fixed with it**
(`config` and `all`'s answers): no environment variable and no configuration file beside the
module is there then, so `SERVER_PORT` or `SPRING_APPLICATION_JSON` in the deployment changes
nothing; `application.properties` configures the application
([the levels and what is fixed](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)).
`all` and not `config`, because the heap keeps the clock in a form nothing made again where
an instance starts makes -- the date logback formatted last (`CachingDateFormatter`'s cache):
`config`'s second run at another reading of the clock finds it and declines the image, and
`all` keeps the build's times, logback's start time, the `Instant`s of Spring Boot's property
caches and the seed of Jackson's symbol table among them. An application that reads
its deployment's environment as it starts leaves `startupImage` out: at `auto`, the default,
such a start-up is left to the module. At `closed` an instance answers one request at a time,
and a request it sends through `java.net.http.HttpClient` holds it until the reply is in
([one request at a time](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)).
`RestClient.create()` picks that client, as on a JDK with no other HTTP client library on
its class path.

A second execution writes a Cloudflare Worker -- the module, its glue and its entry in one
directory, which `wrangler.jsonc` names as the Worker's `main`:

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

An application that asks another server -- through Spring's `RestClient`, or
`java.net.http.HttpClient` itself -- gives the Worker's execution one parameter more,
`<hostFetch>true</hostFetch>`: a module with no WASI has no `wasi:http`, so what the client
asks is the Worker's own `fetch`. One whose controllers take a body that is no text -- an
upload, octets to send on -- gives it `<hostBoundary>streaming</hostBoundary>` as well, where
the default boundary hands every body over as text
([Choosing the Body Boundary](../guides/wasm-host-boundary.md#choosing-the-body-boundary---host-boundary)).
The component needs neither, its requests and bodies being `wasi:http`'s.
`RestClient.create()` reads and writes JSON with Jackson, as on a JDK: it finds the
converters by the classes on the class path, and here by the classes of the source path.
[`examples/java/spring-boot-rest-client/`](https://github.com/making/rontolisp/tree/develop/examples/java/spring-boot-rest-client)
is such an application, a controller that sends on what it is asked and answers with what
the other server answered, and
[`examples/cloudflare-workers/spring-boot-rest-client/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/spring-boot-rest-client)
its Worker's `wrangler.jsonc`. Its answers are a JDK's. What the other server sees of a
request is the host's that sends it: how the body is framed, and the fields the host adds
([The HTTP client](deviations.md#the-http-client)).

The dependencies are Spring Initializr's but one: a starter in the place of
`spring-boot-starter-webmvc`, which brings what that starter brings with another web server.
Its newest version is on [Maven Central](https://central.sonatype.com/artifact/am.ik.servlet/servlet-httpserver-spring-boot-starter-webmvc).

```xml
<dependency>
	<groupId>am.ik.servlet</groupId>
	<artifactId>servlet-httpserver-spring-boot-starter-webmvc</artifactId>
	<version>{{rontolisp-release}}</version>
</dependency>
```

| Left out of `spring-boot-starter-webmvc` | Why | What the application has instead |
| --- | --- | --- |
| `spring-boot-starter-tomcat` | Tomcat is not compiled | [`servlet-httpserver-spring-boot`](https://github.com/making/rontolisp/tree/develop/servlet-httpserver-spring-boot): its auto-configuration makes `servlet-httpserver` the web server, on a JDK too |
| `org.yaml:snakeyaml` | 0.15 MB of the Worker's module (57 KB with gzip) for a file Spring Initializr does not write | `application.properties`; an application with an `application.yaml` names `org.yaml:snakeyaml` itself |

Logging is the starter's: logback, through `spring-boot-starter-logging`, in Spring Boot's
format on every target and on the JDK. With SnakeYAML a dependency, `application.yaml` is
read by the interpreter, the JVM backend, the component and the Worker.

Jackson 3.1, the version Spring Boot's dependency management picks, is compiled from its
sources jars as Spring is. It writes the record or the map a handler answers and reads the
record of a `@RequestBody`, and Spring Boot's error page is its JSON
(`{"timestamp":"..","status":404,"error":"Not Found","path":"/nope"}`). The classes it binds
by reflection are the ones `process-aot` registers for a native image, the handler methods'
parameter and return types. A number with a fraction is read as on a JDK: the parsers
jackson-core shades from FastDoubleParser are the subset's
([Using a third-party library](index.md#using-a-third-party-library)).

What differs from a JDK is in the log, not in an answer. Spring Boot leaves out of its
`Starting` and `Started` lines what the program has no value for -- no process id (`???` in
every line), no user, no uptime of the process -- and says `Starting AOT-processed
Application`, as in a native image; the Java version is `25`, the release the subset follows.

**A start-up failure** -- a port in use, or an invalid property -- ends as on a JDK on the
interpreter, the JVM backend and Preview 1 wasm: the failure analysis, its `Action` line last,
status 1. A Preview 1 module cannot listen (`HttpServer` fails with `an HttpServer needs a
transport: ...`), so only an invalid configuration is exercised there. A component under
`wasmtime serve` logs the same last line and traps with the i32 exit status 1, which wasmtime
reports as `Exited with i32 exit status 1` while it keeps serving and answers 500. A Worker
logs the same last line on its first request and traps: the glue answers 500, and a Worker
has no exit status. A Worker whose compile-time start-up throws keeps its start-up in the
module.

**A proxied `@Configuration`** -- the application class with a `@Bean` method, or another
configuration -- runs as [above](#component-scanning-through-springs-aot-engine): Spring Boot's
`process-aot` writes its CGLIB subclass as class files and copies them beside the program's
classes, where the `wasm` goal reads them.

[`examples/java/spring-boot-webmvc/`](https://github.com/making/rontolisp/tree/develop/examples/java/spring-boot-webmvc)
is such an application, and
[`examples/cloudflare-workers/spring-boot-webmvc/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/spring-boot-webmvc)
its Worker's `wrangler.jsonc`: `mvn package`, then `npx wrangler dev`. Measured on it:

| | Size | gzip -9 | Start |
| --- | --- | --- | --- |
| the component, under `wasmtime serve` | 3,356,388 B | 1,902,513 | an instance's first request in 0.09-0.14 s |
| the component with its start-up left to it | 3,714,073 B | 1,931,227 | 1.1-1.3 s, as the instance starts |
| the component at `<optimize>size</optimize>` | 12,859,015 B | 3,953,383 | 2.5-2.6 s |
| the component at the default level | 23,631,549 B | 4,866,768 | 1.7-1.8 s |
| the Worker, `startupImage` `all` | 3,247,312 B | 1,865,615 | its first request under node 24 in 220-346 ms with its memory packed as LZ4; in Huffman codes as it is, the instance is made in some 6 ms more |
| the Worker with its start-up left to the module | 3,583,842 B | 1,889,164 | 1.2-1.3 s |

Jackson makes the Worker's module 1.0 MB larger, 0.45 MB with gzip; it is within the 3 MiB
of gzip a Worker of Cloudflare's free plan may be, 1,280 KB short of it. `mvn package` takes
some 5 minutes for the two modules, compiled at the same time, and some 10 GB of memory
(7 GB under `-Xmx8g`; more than 10 where the machine is busy and the JVM's heap may grow);
one after the other, as where the JVM running Maven may take less than 6 GiB of heap
([`concurrent`](../compiling/maven-plugin.md#wasm)), some 10 minutes and 5.5 GB. On Linux
the builds after the first are compiled by the rontolisp native binary
([`engine`](../compiling/maven-plugin.md#wasm)): the same modules in the same 5 minutes,
for half the processor time and a process of some 4 GB for each module. A build that
changes nothing compiles nothing again.
The Worker of the controller with a bootstrap written by hand, [the example](#the-example)
below, is 1.50 MB.

## The example

[`examples/java/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller)
is the controller and the bootstrap above in a Maven project; on the interpreter, the JVM, a
component under `wasmtime serve` and a Cloudflare Worker
([`examples/cloudflare-workers/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/rest-controller))
it answers as a JDK does. The Worker's module is some 1.50 MB, 0.83 MB with gzip
([`--optimize=closed`](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed));
WebMvc.fn's hello world on Spring Framework is 0.48 MB, 0.32 MB with gzip
([MVC.fn or annotated controllers](webmvc-fn.md#mvcfn-or-annotated-controllers)). Its
`mvn package` writes the Worker in `target/worker/`, from a second execution of the `wasm`
goal, as [A Spring Boot application](#a-spring-boot-application)'s does. Its `webmvc`
profile (`mvn -Pwebmvc package`) serves the same controller through the component scan and
Spring's AOT engine: a Worker of some 1.7 MB, 0.9 MB with gzip, whose first request under
node takes 0.3 s. Each module is smaller for its start-up run where the program is compiled,
and an instance's first request shorter: the component's execution asks for `config`
(`startupImage`), the start-up's `PORT` unset, and the Worker's runs it at the default level;
the start time Spring's context keeps (`StaticWebApplicationContext.startupDate`) is written
again where an instance starts
([The Start-Up Run Where the Program Is Compiled](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)).
The component is compiled at `closed` too: 1.57 MB, 0.86 MB with gzip, against 10.4 MB and 2.3 MB
at the default level.

[`examples/java/spring-proxies/`](https://github.com/making/rontolisp/tree/develop/examples/java/spring-proxies)
shows Spring's proxies in such an application -- a proxied `@Configuration` and class-based AOP
proxies -- built by `process-aot` and the `wasm` goal with no profile, answering what a JDK
answers ([Proxied configurations and AOP proxies](#proxied-configurations-and-aop-proxies)).
