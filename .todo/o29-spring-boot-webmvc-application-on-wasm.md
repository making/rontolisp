# A Spring Boot WebMvc application on wasm and Workers

Difficulty: High

Spring's native-image route is the reference for this item: `.kb/spring-native-lessons.md`.

Filed 2026-12-12. Goal: a Spring Boot application as Spring Initializr writes it
(`@SpringBootApplication`, `SpringApplication.run`, the webmvc starter,
`application.properties`) runs unchanged on a JDK and on the compile paths, answering alike,
with a build time, a size and a start-up a user accepts. The route is Spring Boot's own AOT
processing (`process-aot`, the one a GraalVM native image uses): auto-configuration and its
conditions are evaluated on the JDK where the application is built, and the program runs in
AOT mode.

## State (2026-12-14)

- **The example**: `examples/java/spring-boot-webmvc` (`Application`, a controller, a record
  Jackson binds, `application.properties`; nothing written for wasm) and its Worker
  `examples/cloudflare-workers/spring-boot-webmvc` (a `wrangler.jsonc` whose `main` is
  `target/worker/index.js`, no Java, no build script). One `mvn package`: Spring Boot's
  `process-aot`, then two `wasm` executions, the component and the Worker. Deployed as
  `rontolisp-spring-boot` (`wrangler deploy` 8,153.00 KiB / gzip 2,832.08 KiB).
- **The pom's additions to Initializr's**: `servlet-httpserver-spring-boot-starter-webmvc` in
  the place of `spring-boot-starter-webmvc` (Tomcat and SnakeYAML left out; logback and
  Jackson kept), the `process-aot` execution, `rontolisp-maven-plugin` with the two
  executions (the Worker's: `outputFile`, `noWasi`, `hostOutput`, `optimize` `closed`,
  `emitWorkerEntry`, `startupImage`), Central's snapshot repositories until a release.
- **The web server**: `servlet-httpserver-spring-boot` (`.kb/servlet-httpserver.md`, "As
  Spring Boot's web server").
- **Answers**: the JDK (`java -jar`, `spring-boot:run`, AOT mode), the interpreter, the
  component under `wasmtime serve` and the Worker under node 24 and `wrangler dev` give the
  same statuses and bodies to the README's requests; the JVM backend's jar too (13,395,720 B,
  8:34 min, 13.1 GB). Logback with SnakeYAML is refused by the JVM backend (o47).
- **Sizes and start** (2026-12-22, raw / gzip -9, `doc/en/java/spring-mvc.md`; `closed`,
  `startupImage` `all`): the component 5,106,571 / 2,484,388, an instance's first request
  under `wasmtime serve` in 0.09-0.14 s (104 ms of CPU); the Worker 4,965,841 / 2,446,996
  (698 KB under the free plan's 3 MiB of gzip), its first request under node 24 in 220-346
  ms, 233 ms of the thread's CPU: the instance 25, `_initialize` 78, the request 134. What
  each is made of: `.kb/startup-image.md`, "The first request".
- **Pinned**: `MavenBuildE2eTest#aSpringBootApplicationOfTheCheckoutBuildsToAComponentAndAWorkerWithOnePackage`
  (the plugin's CI job): the JDK's jar and the component, three requests; the Worker's files
  exist. `FetchSpecE2eTest#javaHttpServer`'s `spring-boot-webmvc` (`profile: spring`, the
  periodic run's `-Drontolisp.fetch-spec.profiles=spring`): Spring Boot's AOT processor, then
  the README's twelve requests on the JDK, the JDK in AOT mode, the interpreter, the JVM
  backend, the component, the reactor and the Worker, each answering as the JDK (85 tests,
  559 s, 2026-12-15); with `-Drontolisp.binary` the native executable too (96, 584 s).
- **What stopped the way**: each stop met is fixed or answered by the module's metadata (the
  probes and their record: `.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm/`),
  but `Thread.getThreadGroup()`, the last line of every start that fails (o36).
- **The build** (2026-12-14): `mvn package` 11:33 min, 6.8 GB; the work each execution
  repeats (ten lowering passes, a second attempt of the backend) is o49.
- **The size report**: the Worker's row, built by Maven as the README builds it
  (`size-report/measure.sh`, daily).

## Left (measured first)

**The server's stop in two steps** -- stop accepting and wait, then destroy -- for Spring
Boot's graceful shutdown (today `WebServer`'s default: an immediate one) and a start after
a stop (refused today). Worth it on a JDK only: a Worker or `wasmtime serve` never stops
the application, so measure first what a graceful stop adds to the Worker's bytes (no bean
definition of `process-aot`'s output names a shutdown, 2026-12-15).

Beside this item: o28 (a proxied `@Configuration`), o31 (what reflection answered of a class
nothing registers), o32 (a method invoked reflectively that waits where threads take turns),
o33 (the member tables at their first call), o36 (thread groups), o37 (the build's warnings),
o46 (`application.yaml`'s Worker without its image), o47
(the JVM backend with logback and SnakeYAML), o48 (`@ImportRuntimeHints` keeps its registrar),
o49 (the build's repeated work), o87 (the first request: what the image's decoder left --
the intern table's fill, the universal methods' searches, the data's unpack).
