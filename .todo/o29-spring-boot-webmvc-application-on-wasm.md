# A Spring Boot WebMvc application on wasm and Workers

Difficulty: High

Spring's native-image route is the reference for this item: `.kb/spring-native-lessons.md`.

Model: Fable (user's grant for this item only, 2026-12-12).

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
3. An example (examples/java/spring-boot-webmvc, its Worker under
   `examples/cloudflare-workers/`) built by `mvn package`, the same source on a JDK, answering
   the same; sizes, compile time and first request recorded.

What Spring Boot learned supporting GraalVM native image is the plan's starting point, used
actively, not rediscovered: a native image is a closed world compiled ahead of time, as a
wasm module is. From Spring Boot's and Spring Framework's public reference documentation
("GraalVM Native Image Support", "Ahead of Time Optimizations") and their sources
(Apache-2.0):

- AOT processing freezes the bean factory at build time: conditions, profiles and
  `@ConditionalOnProperty` are evaluated then, the class path is fixed, and the generated
  `__BeanDefinitions` and `ApplicationContextInitializer` replace scanning and reflective
  bean creation (`spring.aot.enabled`).
- The `RuntimeHints` API (`RuntimeHintsRegistrar`, `@ImportRuntimeHints`, `@Reflective`,
  `@RegisterReflectionForBinding`) and the hints Spring Boot ships (configuration properties
  binding, logging, the banner, `SpringFactoriesLoader`) become the compiler's metadata, with
  the shared `graalvm-reachability-metadata` repository for third-party libraries (the Maven
  plugin's `metadataRepository`).
- CGLIB proxies are generated at build time (o28's question).
- Spring Boot's documented native limitations (no class-path change, beans fixed at build
  time, properties that change a bean's conditions fixed) are the restrictions to inherit and
  document, not to work around.
- Its test flow -- running the application and its tests in AOT mode on the JVM before the
  slow native compile -- gives the fast check here: AOT mode on a JDK and the interpreter
  before the wasm compile.

Where wasm differs from a native image (no threads unless asked, the Worker's single
request at a time, no file system on Workers, module size and gzip limits), record the
difference in `.kb` and the docs.

Same-source rule: the application's source runs unchanged on a JDK (`mvn spring-boot:run`) and
on wasm.
