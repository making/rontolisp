# A Spring Boot WebMvc application on wasm and Workers

Difficulty: High

Filed 2026-12-12. Most Spring applications are Spring Boot applications:
`@SpringBootApplication`, `SpringApplication.run`, `spring-boot-starter-webmvc`,
`application.properties`. None runs on the compile paths today; the Spring examples bootstrap
a `DispatcherServlet` by hand.

Route: Spring Boot's own AOT processing (`spring-boot-maven-plugin`'s `process-aot`, the one a
GraalVM native image uses) evaluates auto-configuration and its conditions on the JDK at build
time, so no condition reads a class file at run time; the program runs in AOT mode. Builds on
o27 (AOT output compiled) and o28 (proxied configuration, if any auto-configuration needs it).

Steps, each measured before the next:

1. On the interpreter, `SpringApplication.run` of a hello `@RestController` application in
   AOT mode: where it stops (logging system, banner, environment, `SpringFactoriesLoader`).
2. The web server: Spring Boot's `ServletWebServerFactory` over `servlet-httpserver`'s
   `ServletHttpServer` instead of Tomcat, so the starter minus Tomcat serves on a component and
   a Worker.
3. An example (`examples/java/spring-boot-webmvc`, its Worker under
   `examples/cloudflare-workers/`) built by `mvn package`, the same source on a JDK, answering
   the same; sizes, compile time and first request recorded.

Same-source rule: the application's source runs unchanged on a JDK (`mvn spring-boot:run`) and
on wasm.
