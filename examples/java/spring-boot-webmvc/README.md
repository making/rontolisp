# A Spring Boot application: `spring-boot-webmvc/`

A Spring Boot 4.2.0 application as Spring Initializr writes one:
[`Application`](src/main/java/com/example/Application.java) is `@SpringBootApplication` and
`SpringApplication.run`, [`HelloController`](src/main/java/com/example/HelloController.java) a
controller of Spring MVC's annotations that the component scan finds, its greeting a property
of [`application.properties`](src/main/resources/application.properties), its record written
and read as JSON by Jackson, the starter's default. Nothing in `src/` is written for
WebAssembly -- no bootstrap, no configuration class, no reachability metadata, no converter.
`mvn package` compiles it, with Spring Boot, Spring Framework and Jackson from their sources
jars, to a component for `wasmtime serve` and to a Cloudflare Worker, which answer as the jar
does on a JDK.

| Request | Answer |
| --- | --- |
| `GET /` | `Hello World!` |
| `GET /hello/Spring` | `Hello, Spring!`; `?greeting=Hi` for `Hi, Spring!` |
| `GET /add?a=2&b=3` | `5`; `b` is 1 when absent, no `a` is a 400, `a=x` the exception handler's 400 |
| `GET /greeting/Spring` | `{"name":"Spring","message":"Hello, Spring!"}` |
| `POST /greeting` of `{"name":"json","message":"Hi"}` | `{"name":"JSON","message":"Hi"}`; a body that is no such JSON is a 400 |
| `GET /fail` | the exception handler's 400 |
| any other path | a 404 |

A 400 or a 404 has Spring Boot's error page as its body:
`{"timestamp":"...","status":404,"error":"Not Found","path":"/nope"}`.

```bash
cd examples/java/spring-boot-webmvc
mvn package               # target/spring-boot-webmvc.jar, target/spring-boot-webmvc.wasm, target/worker/
mvn spring-boot:run       # JDK; or java -jar target/spring-boot-webmvc.jar
wasmtime serve --addr 127.0.0.1:8080 target/spring-boot-webmvc.wasm
```

```bash
curl http://localhost:8080/hello/Spring
curl -H 'Content-Type: application/json' -d '{"name":"json","message":"Hi"}' http://localhost:8080/greeting
```

```
Hello, Spring!
{"name":"JSON","message":"Hi"}
```

[`cloudflare-workers/spring-boot-webmvc/`](../../cloudflare-workers/spring-boot-webmvc) runs
`target/worker/` as a Cloudflare Worker.

## What the pom adds to Spring Initializr's

- **The web server.** The dependency is
  [`servlet-httpserver-spring-boot-starter-webmvc`](https://github.com/making/rontolisp/tree/develop/servlet-httpserver-spring-boot-starter-webmvc)
  in the place of `spring-boot-starter-webmvc`: the same starter without Tomcat, with
  `servlet-httpserver-spring-boot`, whose auto-configuration makes `servlet-httpserver` the
  application's `ServletWebServerFactory`, on a JDK too. Logging is logback's, as the
  starter's; SnakeYAML is left out for the module's size, the configuration being
  `application.properties`.
- **`process-aot` of `spring-boot-maven-plugin`**, the goal that prepares a GraalVM native
  image: the auto-configuration and its conditions are evaluated where the application is
  built, on the JDK, and written as Java source under `target/spring-aot/main`, with the
  reachability metadata of the classes Jackson binds (the record).
- **`rontolisp-maven-plugin`'s `wasm` goal**, twice: the component, and the Worker's module
  with its glue and its entry in `target/worker/`. It compiles the application's sources,
  what `process-aot` generated and, from their sources jars, what they reach of Spring.

The plugin's repository and the two `-SNAPSHOT` versions are the other examples'
([`examples/java/`](../README.md)).

## What differs from the JDK

The answers are the same. The log's first and last lines say less: Spring Boot leaves out what
the program has no value for -- no process id (`???` in every line), no user -- and says
`Starting AOT-processed Application`, as in a native image, `using Java 25`, the release the
subset follows.

```
2026-12-14T13:05:40.242Z  INFO ??? --- [spring-boot-webmvc] [           main] com.example.Application                  : Starting AOT-processed Application using Java 25
2026-12-14T13:05:43.946Z  INFO ??? --- [spring-boot-webmvc] [           main] a.i.s.h.s.ServletHttpServerWebServer     : servlet-httpserver started on port 8080 (http) with context path '/'
2026-12-14T13:05:44.043Z  INFO ??? --- [spring-boot-webmvc] [           main] com.example.Application                  : Started Application in 4.898 seconds
```

The component's start-up and the Worker's run where the module is compiled
([The Start-Up Run Where the Program Is Compiled](../../../doc/en/compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)),
which `<startupImage>all</startupImage>` asks for: the component answers its first request in
0.3 s, not in 5.8. The times of those lines are the build's, and so is the configuration: an
environment variable set for `wasmtime serve` (`SPRING_APPLICATION_JSON`, `SERVER_PORT`) or a
file beside the module is not read as the application starts. Without `startupImage` the
component reads them, and starts in its first request. `all` rather than `config` because
the heap keeps the clock in a form no reading written again where an instance starts makes (the
date logback formatted last, the seed Jackson's symbol table makes of the time, the calendar
Jackson's date format copies), which `config`'s second run at another reading of the clock
finds.
