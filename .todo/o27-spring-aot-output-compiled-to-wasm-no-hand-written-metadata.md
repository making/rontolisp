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

Left: the 1 entry `WebMvcApplication` reads, `Application`'s 13, then the size.

1. **Commons Logging's `Jdk14Logger`** (1 entry): the shared repository's commons-logging
   entry, without its `latest` answer for an untested Spring version (+349 KB raw).
2. **The census's cost** (+2.6 KB raw on a Spring program that never infers a destroy
   method): `VfsUtils`' nine names come from `loader.loadClass(constant)` locals, a class named
   by a constant, not computed; leaving such a lookup out of the census removes most of the
   declaring classes' arms.
3. **The example's file gone** (user's question, 2026-12-14: can the metadata be Java API?):
   `RuntimeHintsRegistrar` / `@ImportRuntimeHints` are read by the AOT engine only, and the
   13 entries under `typeReached` `com.example.Application` belong to the main no AOT run
   reaches, so the answer is no file, not a Java form of it. They are
   `DispatcherServlet.getDefaultStrategies`: a properties resource of a constant name in the
   jar, whose values are the class names instantiated. Both are constants where the program
   is compiled, the case of the constant-name lookups above one level further (the names come
   out of a resource, not a literal). Measure first what the lowering sees of that path; the
   goal is the example with no `reachability-metadata.json`, as the Spring Boot example.

Size, against the register route's 4,226,512: the `else` branch of the bootstrap and Spring's
binding hints (+111 KB raw: `HttpHeaders`' 91 methods and the like). Measured 2026-12-12: the
branch removed by hand, 4,345,409 -> 4,142,817 (-202,592 raw); the start-up image's fold finds
it dead but the tables over the class objects keep its code. Next: `AotDetector`'s answer
decided where the program is compiled (`NativeDetector`'s `static final` fields of the answered
property, a pure method of constant arguments: o06's evaluation of pure functions), so the
branch is never lowered.

Provenance: Spring Framework is Apache-2.0 and used as a library at build time; no GraalVM
or JDK internals are read (`.kb` provenance rules).
