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

Left: the example still declares 37 reflection entries and 2 resources of its own (104
lines). Each goes by a compiler rule that answers as native-image answers, measured first,
in this order:

1. **Destroy-method inference** (18 entries conditioned on `WebMvcConfigurationSupport`, and
   the 7 bean classes among the shared ones): the AOT output keeps `(inferred)`, so Spring
   calls `getMethod("close")` / `getMethod("shutdown")` on each `@Bean`'s runtime class, which
   is refused where its members are not kept. native-image answers `NoSuchMethodException`
   for an unregistered type. A JDK-exact answer: a census of the names the program asks by
   constant (`close`, `shutdown`) over the classes it keeps, as the JDK classes' name-only
   lines of `Method.jdkNamed` do; refused only where the class declares the name.
2. **Annotation proxies** (4 entries, both mains): native-image makes the proxy of an
   annotation a kept element carries with no entry (probe niprobe3). Rule: a proxy list of one
   annotation interface the program's kept elements carry is prepared as a literal list is.
3. **`ClassUtils.getMethod(EmptyHandler.class, "handle")`** and the two handlers of
   `RequestMappingInfoHandlerMapping` (3 entries): a constant class and name through a
   forwarding helper, which native-image folds.
4. **Commons Logging's `Jdk14Logger`** (1 entry): the shared repository's commons-logging
   entry, without its `latest` answer for an untested Spring version (+349 KB raw).
5. The 2 resources (`DispatcherServlet.properties`, `META-INF/spring.factories`): whether a
   resource a library names by a constant can be kept by that name.

Size, measured against before each change: the `else` branch of the bootstrap (+198 KB raw,
a `static final` answer folds nothing) and Spring's binding hints (+111 KB raw: `HttpHeaders`'
91 methods and the like) are the AOT route's cost; whether the start-up image's fold drops
the branch is measured before anything is changed for it.

Provenance: Spring Framework is Apache-2.0 and used as a library at build time; no GraalVM
or JDK internals are read (`.kb` provenance rules).
