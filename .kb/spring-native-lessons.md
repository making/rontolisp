# Spring's native-image route, read for the wasm build

A GraalVM native image of a Spring application is a closed world compiled ahead of time, as
a `--optimize=closed` wasm module is. Spring Framework 6 and Spring Boot 3 solved, for it, the
problems a Spring application on wasm has; their solution is the reference for every Spring
item here, not only Spring Boot's. Sources: the public reference documentation (Spring
Framework "Ahead of Time Optimizations", Spring Boot "GraalVM Native Image Support") and the
Spring sources (Apache-2.0). No GraalVM or JDK source is read
([java-frontend-provenance.md](java-frontend-provenance.md)).

| Spring's answer for a native image | Where it applies here |
|---|---|
| AOT processing refreshes the context at build time on a JDK; scanning, conditions and profiles are decided then and generated `__BeanDefinitions` / an `ApplicationContextInitializer` replace them (`spring.aot.enabled`) | the plugin's `process-aot`, compiled with the program by `wasm` (2026-12-12, [webmvc-fn-lite.md](webmvc-fn-lite.md), "Component scanning through Spring's AOT engine"): component scanning without class files, no reflective bean creation, a shorter first request |
| `RuntimeHints` (`RuntimeHintsRegistrar`, `aot.factories`, `@ImportRuntimeHints`, `@Reflective`, `@RegisterReflectionForBinding`) written as reachability metadata; the shared `graalvm-reachability-metadata` repository for third-party libraries | no hand-written metadata: a Spring example's is a registrar, written by `process-aot` or, for a main the engine does not process, by `runtime-hints` (2026-12-14, below); and the closed world's reach: what no hint names is not reflectively reachable, so the size passes may drop it |
| CGLIB proxies (a proxied `@Configuration`, `@Lazy`) generated at build time | a proxied configuration (deferred) |
| build-time initialization: work done once where the image is built, its heap in the image | the start-up run where the program is compiled ([startup-image.md](startup-image.md)) |
| the documented limits: class path fixed at build time, beans and their conditions fixed, no class defined at run time | the restrictions to inherit and document, not to work around |
| the application and its tests run in AOT mode on the JVM before the slow native compile | the fast check before a wasm compile: AOT mode on a JDK and the interpreter |
| the build tool runs AOT (`spring-boot:process-aot`) as one step of `package` | `mvn package`: `process-aot` at `prepare-package`, then `wasm`; for a Spring Boot application Spring Boot's own goal, whose sources `wasm` reads (`ProcessAotMojo.generated`, 2026-12-13), and a Worker from a second `wasm` execution with `startupImage` (`examples/java/spring-boot-webmvc`; the two older Spring Workers still by `build.sh`) |
| `NativeDetector` (`org.graalvm.nativeimage.imagecode`): in an image AOT is on, no type proxy, no class generated where it runs | answered `runtime` by a constant key (2026-12-12, [java-frontend.md](java-frontend.md), "The native image's property") |

Where wasm differs from a native image -- no thread unless asked, a Worker serving one
request at a time, no file system on a Worker, the module's size and its gzip limit, the
compile's time on the served corpus -- the difference is recorded in the topic's own file.

## The program's own hints without the engine (2026-12-14)

- **Decided**: a Spring example declares what Spring finds by a computed name in a
  `RuntimeHintsRegistrar` its `META-INF/spring/aot.factories` lists; no `reachability-metadata.json`
  but `examples/java/reflection`'s (not Spring). For a main the AOT engine does not process, the
  plugin's `runtime-hints` (`RuntimeHintsMojo`, `SpringHints.java` by the source launcher on the
  project's class path) runs the registrars `aot.factories` of `classesDirectory` lists and those
  an `@ImportRuntimeHints` names on a class or method there; Spring's `FileNativeConfigurationWriter`
  writes `target/spring-aot/main/resources`, which `wasm` reads (`ProcessAotMojo.GENERATED`).
  A jar's registrars are not run (the hints of all the jar holds). A build running a
  `process-aot`, the plugin's or Spring Boot's, skips the goal (`ProcessAotMojo.runs`): the engine
  reads the same registrars (rest-controller `-Pwebmvc`: 104 reflection / 21 resource entries
  with it, 96 / 13 without; the sources identical). The goal 1.1-1.4 s, `process-aot` 1.6-1.7 s.
- **Measured, not taken** (raw): `@ImportRuntimeHints` on the main class in place of
  `aot.factories` +15 KB (spring-di: the annotation is read where the program runs, so the module
  carries it, the registrar and the hint API; a registrar `aot.factories` lists is never named,
  ~0); the shared repository's Commons Logging entries in place of the one `Jdk14Logger` hint
  +33 KB (spring-di), its `latest` answer for Spring Framework 7.1.0 +349 KB; a main made AOT
  (`AotDetector` if/else) +93 KB (rest-controller's `Application`) and a harder example.
- **Sizes** against the JSON replaced (raw / gzip -9): rest-controller's Worker 3,224,823 /
  1,225,501 -> 3,209,856 / 1,220,925 (its context has a handler mapping and adapter: 7 of
  `DispatcherServlet.properties`' 14 classes, the JSON had 11), `WebMvcApplication`'s -8 / +53,
  hello-mvcfn-spring +764 / +118, mvcfn on Spring (component) +602, spring-di (Preview 1) +53;
  the lite builds byte-identical. The growth: `ResourcePatternHints.Builder.includes` registers
  each pattern's directories ("/", `META-INF`, `org/springframework/web/servlet` ..), whose
  listings the module carries as `native-image` does. Redeployed: rest-controller's
  (`wrangler deploy` 3,140.37 KiB / gzip 1,210.12 KiB), the 15 requests as the spec writes them.
- **Pinned by** `MavenBuildE2eTest#aSpringProgramBuildsFromWhatTheAotEngineGenerated` (the goal
  for a plain main, skipped under `-Paot`), `ExamplesE2eTest` (`ExampleProject.runtimeHints`:
  the project compiled and the driver run), `FetchSpecE2eTest` (`spring`: hello-mvcfn,
  mvcfn, rest-controller).
