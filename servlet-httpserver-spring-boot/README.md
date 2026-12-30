# servlet-httpserver-spring-boot

[`servlet-httpserver`](../servlet-httpserver) as the servlet web server of a Spring Boot
application (Spring Boot 4.2): a `ServletWebServerFactory` and its auto-configuration. An
application that leaves Tomcat out and has this module on its class path is served by it,
with no code of its own:

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-webmvc</artifactId>
    <exclusions>
        <exclusion>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-tomcat</artifactId>
        </exclusion>
    </exclusions>
</dependency>
<dependency>
    <groupId>am.ik.servlet</groupId>
    <artifactId>servlet-httpserver-spring-boot</artifactId>
    <version>VERSION</version>
</dependency>
```

`VERSION` is the newest on
[Maven Central](https://central.sonatype.com/artifact/am.ik.servlet/servlet-httpserver-spring-boot).

- The servlet context and the filters are initialized where Spring Boot makes the web
  server; the servlets are loaded and the application served once the beans are made, as
  with Tomcat (`ServletHttpServer.Definition`'s `prepare()`, then `start()` of what it
  returns): a port in use is Spring Boot's `PortInUseException`. The log line is
  `servlet-httpserver started on port 8080 (http) with context path '/'`.
- Every servlet is loaded where the server starts, the `DispatcherServlet` too:
  `spring.mvc.servlet.load-on-startup` orders the loading and no first request waits for
  an initialization (Tomcat loads a servlet with no number at its first request; the
  Servlet specification leaves that time to the container). A servlet that refuses to
  initialize fails the start.
- Taken of the server's properties: `server.port` (0: a free port; negative: no address
  is bound), `server.address`, `server.servlet.context-path`,
  `server.servlet.context-parameters`, `server.servlet.session.timeout` (whole minutes,
  at least one, as on Tomcat), `server.servlet.session.cookie.*`,
  `server.servlet.session.tracking-modes`, and the error pages of every
  `ErrorPageRegistrar`, Spring Boot's `/error` among them.
- Refused where it is set, by a `WebServerException` at the start, never ignored: TLS
  (`server.ssl`), HTTP/2, compression, `server.server-header`, sessions kept over a
  restart, a `CookieSameSiteSupplier`, a document root,
  `server.servlet.register-default-servlet`, the listeners of `@ServletComponentScan`,
  `server.servlet.encoding.mapping`.
- A graceful shutdown (`server.shutdown=graceful`, Spring Boot's default) is an immediate
  one: the requests in hand are cut. A server that was stopped is not started again.
- The container's log and `ServletContext.log` go to the Commons Logging logger of
  `ServletHttpServerWebServer`: an error with what was thrown, the rest as information.
- `ServletHttpServerWebServerFactoryTest` asks one application the same requests on this
  server and on Tomcat: status, type and body are the same for a controller's answers, a
  path nothing maps (the error page as JSON and as HTML), a handler that throws, a method
  not allowed, a session, and what a servlet loaded on startup saw of the application's
  start.
- The module's reachability metadata names the three classes Commons Logging, Spring
  Boot's logging over `java.util.logging` and the `logging.properties` it reads look up by
  a name (`Jdk14Logger`, `LogManager`, Spring Boot's `SimpleFormatter`): what an
  application compiled ahead of time with that logging needs.
- The package is `@NullMarked` (JSpecify), as the server's; the annotations are a
  `provided` dependency, which nothing needs where the classes run.

```bash
../mvnw -f servlet-httpserver/pom.xml install -DskipTests
../mvnw -f servlet-httpserver-spring-boot/pom.xml spring-javaformat:apply test
```
