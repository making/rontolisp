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

## State (2026-12-13)

Step 1 is under way; steps 2 and 3 are not started. The probe (the artefacts' `README.md`,
"The Spring Boot probe") run on the interpreter in AOT mode stops, in the order met:

| # | What stopped it | State |
|---|---|---|
| 1, 2 | a private overload taken as a candidate; an inaccessible member type inherited | fixed (JLS 15.12.2.1, 8.5) |
| 3 | logback's `RollingCalendar`: `GregorianCalendar(TimeZone, Locale)` | open; the probe excludes logback (`spring-boot-starter-logging`) |
| 4, 9, 10, 14 | a class nested in one a JVM refuses to link: its code, its names, its annotations | fixed |
| 5 | a method reference through an expression, by the count of parameters | fixed (JLS 15.13.1) |
| 6 | Commons Logging's `Jdk14Logger` by its name | needs the entry (o27's item 2); the probe writes it |
| 7, 8, 15 | `StackWalker`, `System.setProperty` / `clearProperty`, `System.console()` | made |
| 11 | `Class.forName("java.util.logging.LogManager")` | needs an entry, as on a native image (probe `ForNameProbe`): the Boot module is to ship it; the probe writes it |
| 12 | the interfaces a class's initialization initializes | fixed (JLS 12.4.1) |
| 13 | `Thread.getThreadGroup()` | open; on Boot's failure path alone (probe `Groups`) |
| 16 | `LogManager.readConfiguration(InputStream)` | open (probe `ReadConfig`); the probe shadows `JavaLoggingSystem` |
| 17 | a class of `java.lang.reflect` metadata names | fixed |
| 18, 20 | `getClass()` of a lambda (`SpringApplication.applyInitializers`; a lambda bean read as an `Object`) | fixed: `.kb/java-frontend.md`, "A class as a value" |
| 19 | `Class.getProtectionDomain()` (`ApplicationHome.findSource`, which catches `Exception`, not the refusal's `NoSuchMethodError`) | open. Design: a `ProtectionDomain(CodeSource, PermissionCollection)` with `getCodeSource()`, a `CodeSource` with `getLocation()`, one domain of no code source for every class (a JDK's answer for a class of its own; a native image names its executable: probe `Domain`). Measure the Spring modules first: CGLIB's class definition asks the domain too. The probe shadows `ApplicationHome` |
| 21 | the proxy of an annotation interface (`ConfigurationProperties`, then `RequestMapping`, `PathVariable`, `RequestParam`) | open, o27's item 1; the probe writes the four entries |
| 22 | `getMethods()` of an interface above `Class` (`LambdaSafe`'s static initializer, through Spring's `ReflectionUtils.findMethod`) | open: next |
