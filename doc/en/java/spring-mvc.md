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
  metadata](index.md#reflection-from-reachability-metadata)), what `native-image` needs too,
  written in Java as Spring's runtime hints: a `RuntimeHintsRegistrar` that
  `META-INF/spring/aot.factories` lists, whose hints the Maven plugin's
  [`runtime-hints`](../compiling/maven-plugin.md#runtime-hints) goal writes as the metadata
  (and the AOT engine, under a [component
  scan](#component-scanning-through-springs-aot-engine)):
  - Commons Logging's `java.util.logging` logger;
  - with this bootstrap, which leaves `DispatcherServlet` its default strategies, the classes
    `DispatcherServlet.properties` lists of the strategies the context has no bean of and
    the two resources Spring reads by computed names, as [WebMvc.fn on Spring
    Framework](webmvc-fn.md#on-spring-framework-itself) declares them. A component scan
    needs none of them.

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

  [`examples/java/rest-controller`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller/src/main/java/com/example/ApplicationRuntimeHints.java)
  declares them in `ApplicationRuntimeHints`, what only `Application` needs on the condition
  `onReachableType(Application.class)`: its context has a handler mapping and a handler
  adapter, so the defaults are those of the other strategies.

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

The engine reads the program's `RuntimeHintsRegistrar`s too: the logger of [What to
declare](#what-to-declare) comes with its metadata. Spring MVC's configuration makes the
strategies, and the destroy method Spring infers of each `@Bean` (a `close` or `shutdown`
method it looks up by name) needs no entry.

Not covered: **a proxied `@Configuration`**. Spring makes a subclass of a configuration with
`@Bean` methods by CGLIB, which defines a class where the program runs; it fails with
Spring's own message (`Could not enhance configuration class`). Write
`proxyBeanMethods = false`, and pass a bean another `@Bean` method needs as its parameter.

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
			</configuration>
		</execution>
	</executions>
</plugin>
```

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
		<startupImage>true</startupImage>
	</configuration>
</execution>
```

The dependencies are Spring Initializr's with the web server replaced and two libraries
left out:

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

| Left out | Why | What the application has instead |
| --- | --- | --- |
| `spring-boot-starter-tomcat` | Tomcat is not compiled | [`servlet-httpserver-spring-boot`](https://github.com/making/rontolisp/tree/develop/servlet-httpserver-spring-boot): its auto-configuration makes `servlet-httpserver` the web server, on a JDK too |
| `spring-boot-starter-logging` | logback is not compiled | Spring Boot's logging over `java.util.logging`, in Spring Boot's format |
| `org.yaml:snakeyaml` | 0.15 MB of the Worker's module | `application.properties`; an `application.yaml` is not read |

`servlet-httpserver-spring-boot`'s reachability metadata declares what that logging finds by
a name, and `process-aot` writes the entries of the beans: the application writes none.

Jackson 3.1, the version Spring Boot's dependency management picks, is compiled from its
sources jars as Spring is. It writes the record or the map a handler answers and reads the
record of a `@RequestBody`, and Spring Boot's error page is its JSON
(`{"timestamp":"..","status":404,"error":"Not Found","path":"/nope"}`). The classes it binds
by reflection are the ones `process-aot` registers for a native image, the handler methods'
parameter and return types.

What differs from a JDK is in the log, not in an answer. Spring Boot leaves out of its
`Starting` and `Started` lines what the program has no value for -- no process id (`???` in
every line), no Java version, no user, no uptime of the process -- and says `Starting
AOT-processed Application`, as in a native image. On a JDK, the repackaged jar under
`java -jar` logs in `java.util.logging`'s own two-line format, since that finds Spring
Boot's formatter only on the system class path; `mvn spring-boot:run` logs in Spring Boot's.

Not covered, beside logback and YAML: **a proxied `@Configuration`**, as
[above](#component-scanning-through-springs-aot-engine). `process-aot` writes its CGLIB
subclass as a class file, which is not compiled, and the start fails with Spring's own
message (`Could not enhance configuration class`): write `proxyBeanMethods = false`.

[`examples/java/spring-boot-webmvc/`](https://github.com/making/rontolisp/tree/develop/examples/java/spring-boot-webmvc)
is such an application, and
[`examples/cloudflare-workers/spring-boot-webmvc/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/spring-boot-webmvc)
its Worker's `wrangler.jsonc`: `mvn package`, then `npx wrangler dev`. Measured on it:

| | Size | gzip -9 | Start |
| --- | --- | --- | --- |
| the component, under `wasmtime serve` | 26,767,806 B | 5,788,559 | its first request in 4.7-4.8 s, as the instance starts |
| the same at `<optimize>size</optimize>` | 17,156,080 B | 4,527,281 | 8.2-8.4 s |
| the Worker, `startupImage` | 7,838,265 B | 2,813,242 | its first request under node 24 in 505-521 ms |
| the Worker with its start-up left to the module | 7,525,351 B | 2,606,223 | 2,149-2,197 ms |

Jackson makes the Worker's module 1.8 MB larger, 0.6 MB with gzip; it is within the 3 MiB of
gzip a Worker of Cloudflare's free plan may be. `mvn package` takes some 11 minutes for
the two modules and 6.4 GB of memory; a build that changes nothing compiles nothing again.
The Worker of the controller with a bootstrap written by hand, [the example](#the-example)
below, is 3.2 MB.

## The example

[`examples/java/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/java/rest-controller)
is the controller and the bootstrap above in a Maven project; on the interpreter, the JVM, a
component under `wasmtime serve` and a Cloudflare Worker
([`examples/cloudflare-workers/rest-controller/`](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/rest-controller))
it answers as a JDK does. The Worker's module is some 3.2 MB, 1.2 MB with gzip
([`--optimize=closed`](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed));
WebMvc.fn's hello world on Spring Framework is 2.7 MB, 1.0 MB with gzip
([MVC.fn or annotated controllers](webmvc-fn.md#mvcfn-or-annotated-controllers)). Its `webmvc`
profile (`mvn -Pwebmvc`, `./build.sh WebMvcApplication` for the Worker) serves the same
controller through the component scan and Spring's AOT engine: a Worker of some 4.0 MB,
1.5 MB with gzip, whose first request under node takes 0.3 s. Each module is smaller for its
start-up run where the program is compiled, and an instance's first request shorter;
`build.sh` asks for that outright (`-Drontolisp.startup-image=true`), which compiles the
program once
([The Start-Up Run Where the Program Is Compiled](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)).
