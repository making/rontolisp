# Spring's own AOT output compiled to wasm: a Spring application with no hand-written metadata and with component scanning

Difficulty: High

Spring's native-image route is the reference for this item: `.kb/spring-native-lessons.md`.

Filed 2026-12-12; rewritten 2026-12-12 after the first half landed, and 2026-12-14 after the
Spring examples' metadata.

Done (2026-12-12, `.kb/webmvc-fn-lite.md` "Component scanning through Spring's AOT
engine", `.kb/java-frontend.md` "The native image's property"):

- A program answers `org.graalvm.nativeimage.imagecode` named by a constant as `runtime`, so
  Spring takes its native-image way (`AotDetector`, no type-wrapper proxy).
- The plugin's `process-aot` goal runs Spring's AOT engine at `prepare-package`; `wasm`
  compiles the generated sources and metadata with the program. `WebMvcApplication` is
  `@ComponentScan` with an `AotDetector` bootstrap; `mvn -Pwebmvc package` alone builds it.
- Pinned by `FetchSpecE2eTest#javaHttpServer`'s `rest-controller-webmvc` (`aotMains`: the
  `jdk-aot` leg beside the others) and `MavenBuildE2eTest#aSpringProgramBuildsFromWhatTheAotEngineGenerated`.
- Closed Worker 4,345,510 / 1,581,752 (raw / gzip -9) against the register route's
  4,226,512 / 1,504,738; first request under node 303 ms against 536.

Done (2026-12-12, `.kb/java-frontend.md` "Reflection from reachability metadata": lookups
through a helper, a constant name looked up in a class the program computes): destroy-method inference (25 entries) and
`ClassUtils.getMethod` (3) need no entry. The example's metadata 104 -> 68 lines;
`Application`'s own entries (the 11 classes of `DispatcherServlet.properties`, the 2 resources,
which native-image needs too) under `typeReached` `com.example.Application`; `WebMvcApplication`
reads 5 entries and no resource. Closed Worker `WebMvcApplication` 4,309,856 / 1,572,815
(raw / gzip -9).

Done (2026-12-13, `.kb/java-frontend.md` "Proxies"): the list of one annotation interface a
file writes has a proxy class with no entry where the program computes a list; the example's
four `proxy` entries are gone.

Done (2026-12-14, `.kb/java-frontend.md` "A class a local holds that a constant names"): a
local initialized with `Class.forName` / `loadClass` of a constant and never assigned is that
class, so `VfsUtils`' lookups leave the census: spring-di -552 B (Preview 1), every other Java
example byte-identical.

Done (2026-12-14, `.kb/spring-native-lessons.md` "The program's own hints without the
engine"): no Spring example has a `reachability-metadata.json`. Each declares what stays in a
`RuntimeHintsRegistrar` its `META-INF/spring/aot.factories` lists (`Jdk14Logger` among it: the
shared repository's Commons Logging entries +33 KB, its Spring answer +349 KB); the plugin's
`runtime-hints` writes the hints for a main the AOT engine does not process and skips where a
`process-aot` runs. `@ImportRuntimeHints` (+15 KB) and AOT mains (+93 KB) measured and not
taken. rest-controller's Worker 3,224,823 / 1,225,501 -> 3,209,856 / 1,220,925 (raw / gzip -9:
the 4 handler adapters, which its context has a bean in the place of, no longer declared); the
growth elsewhere (+53 .. +764 B) is the directory listings Spring's hint API registers with
each resource.

Left:

1. **`servlet-httpserver-spring-boot`'s JSON** (3 entries: `Jdk14Logger`,
   `java.util.logging.LogManager`, Spring Boot's `SimpleFormatter`): a library's, read by
   `examples/java/spring-boot-webmvc`. Spring's way is a registrar in the library's
   `META-INF/spring/aot.factories`, which Spring Boot's `process-aot` reads; measure first what
   Spring Boot's own logging hints already declare, then the Worker (`rontolisp-spring-boot`).
2. **What stays declared** is computed where a JDK runs: Commons Logging's names in a
   `private static final String[]`, the values of `DispatcherServlet.properties`,
   `META-INF/spring.factories` through a parameter chain (`SpringFactoriesLoader`). No entry at
   all needs them evaluated where the program is compiled (o06's evaluation of pure functions).
3. **The size**, below.

Size, against the register route's 4,226,512: the `else` branch of the bootstrap and Spring's
binding hints (+111 KB raw: `HttpHeaders`' 91 methods and the like). Measured 2026-12-12: the
branch removed by hand, 4,345,409 -> 4,142,817 (-202,592 raw); the start-up image's fold finds
it dead but the tables over the class objects keep its code. Next: `AotDetector`'s answer
decided where the program is compiled (`NativeDetector`'s `static final` fields of the answered
property, a pure method of constant arguments: o06's evaluation of pure functions), so the
branch is never lowered.

Provenance: Spring Framework is Apache-2.0 and used as a library at build time; no GraalVM
or JDK internals are read (`.kb` provenance rules).
