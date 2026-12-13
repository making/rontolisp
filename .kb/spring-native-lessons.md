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
| `RuntimeHints` (`RuntimeHintsRegistrar`, `aot.factories`, `@ImportRuntimeHints`, `@Reflective`, `@RegisterReflectionForBinding`) written as reachability metadata; the shared `graalvm-reachability-metadata` repository for third-party libraries | no hand-written metadata; and the closed world's reach: what no hint names is not reflectively reachable, so the size passes may drop it |
| CGLIB proxies (a proxied `@Configuration`, `@Lazy`) generated at build time | a proxied configuration (deferred) |
| build-time initialization: work done once where the image is built, its heap in the image | the start-up run where the program is compiled ([startup-image.md](startup-image.md)) |
| the documented limits: class path fixed at build time, beans and their conditions fixed, no class defined at run time | the restrictions to inherit and document, not to work around |
| the application and its tests run in AOT mode on the JVM before the slow native compile | the fast check before a wasm compile: AOT mode on a JDK and the interpreter |
| the build tool runs AOT (`spring-boot:process-aot`) as one step of `package` | `mvn package`: `process-aot` at `prepare-package`, then `wasm`; for a Spring Boot application Spring Boot's own goal, whose sources `wasm` reads (`ProcessAotMojo.generated`, 2026-12-13), and a Worker from a second `wasm` execution with `startupImage` (`examples/java/spring-boot-webmvc`; the two older Spring Workers still by `build.sh`) |
| `NativeDetector` (`org.graalvm.nativeimage.imagecode`): in an image AOT is on, no type proxy, no class generated where it runs | answered `runtime` by a constant key (2026-12-12, [java-frontend.md](java-frontend.md), "The native image's property") |

Where wasm differs from a native image -- no thread unless asked, a Worker serving one
request at a time, no file system on a Worker, the module's size and its gzip limit, the
compile's time on the served corpus -- the difference is recorded in the topic's own file.
