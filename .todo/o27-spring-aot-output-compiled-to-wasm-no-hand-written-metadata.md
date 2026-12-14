# Spring's own AOT output compiled to wasm: a Spring application with no hand-written metadata and with component scanning

Difficulty: High

Spring's native-image route is the reference for this item: `.kb/spring-native-lessons.md`.

Filed 2026-12-12; rewritten 2026-12-12 after the first half landed.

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

Left: the 1 entry `WebMvcApplication` reads, the Spring examples' JSON, then the size.

1. **Commons Logging's `Jdk14Logger`** (1 entry): the shared repository's commons-logging
   entry, without its `latest` answer for an untested Spring version (+349 KB raw).
2. **The census's cost** (+2.6 KB raw on a Spring program that never infers a destroy
   method): `VfsUtils`' nine names come from `loader.loadClass(constant)` locals, a class named
   by a constant, not computed; leaving such a lookup out of the census removes most of the
   declaring classes' arms.
3. **The Spring examples' JSON gone, or Java where one must stay** (user, 2026-12-14: a hint
   written in Java is easier to maintain than JSON; none at all is better still). The files:
   `rest-controller` (64 lines), `hello-mvcfn` and `mvcfn` (25 each), `spring-di` (17); all
   four are the same few things: `Jdk14Logger` (step 1), `DispatcherServlet`'s default
   strategies (`DispatcherServlet.getDefaultStrategies`: a properties resource of a constant
   name in the jar, whose values are the class names instantiated) and resources Spring reads
   by a constant name (`META-INF/spring.factories`, `spring.properties` and the like).
   Constants where the program is compiled, the case of the constant-name lookups above one
   level further (the names come out of a resource, not a literal). Measure first what the
   lowering sees of each; the goal is each example with no `reachability-metadata.json`, as
   the Spring Boot example.
   What must stay is written as Spring's Java API (`RuntimeHintsRegistrar` with
   `@ImportRuntimeHints`), not JSON. The AOT engine reads it, so a main with no AOT run
   (`rest-controller`'s `Application`, the MVC.fn examples) needs the compile path to read the
   registrar where the program is compiled (the plugin runs on a JDK, as `process-aot` does);
   measure that against making those mains AOT ones. `examples/java/reflection` keeps its JSON:
   the format is what that example shows.

Size, against the register route's 4,226,512: the `else` branch of the bootstrap and Spring's
binding hints (+111 KB raw: `HttpHeaders`' 91 methods and the like). Measured 2026-12-12: the
branch removed by hand, 4,345,409 -> 4,142,817 (-202,592 raw); the start-up image's fold finds
it dead but the tables over the class objects keep its code. Next: `AotDetector`'s answer
decided where the program is compiled (`NativeDetector`'s `static final` fields of the answered
property, a pure method of constant arguments: o06's evaluation of pure functions), so the
branch is never lowered.

Provenance: Spring Framework is Apache-2.0 and used as a library at build time; no GraalVM
or JDK internals are read (`.kb` provenance rules).
