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
| `RuntimeHints` (`RuntimeHintsRegistrar`, `aot.factories`, `@ImportRuntimeHints`, `@Reflective`, `@RegisterReflectionForBinding`) written as reachability metadata; the shared `graalvm-reachability-metadata` repository for third-party libraries | no hand-written metadata where `process-aot` runs: a registrar is read by it and written into `target/classes` (below); a main no engine processes keeps JSON (below); and the closed world's reach: what no hint names is not reflectively reachable, so the size passes may drop it |
| CGLIB proxies (a proxied `@Configuration`, `@Lazy`) generated at build time | a proxied configuration (deferred) |
| build-time initialization: work done once where the image is built, its heap in the image | the start-up run where the program is compiled ([startup-image.md](startup-image.md)) |
| the documented limits: class path fixed at build time, beans and their conditions fixed, no class defined at run time | the restrictions to inherit and document, not to work around |
| the application and its tests run in AOT mode on the JVM before the slow native compile | the fast check before a wasm compile: AOT mode on a JDK and the interpreter |
| the build tool runs AOT (`spring-boot:process-aot`) as one step of `package` | `mvn package`: `process-aot` at `prepare-package`, then `wasm`; for a Spring Boot application Spring Boot's own goal, whose sources `wasm` reads (`ProcessAotMojo.generated`, 2026-12-13), and a Worker from a second `wasm` execution writing `target/worker/`, which the Worker directory's `wrangler.jsonc` names as `main` (`spring-boot-webmvc`, `rest-controller`, `hello-mvcfn`'s `spring` profile; no `build.sh`, "The Workers from `mvn package`" below) |
| `NativeDetector` (`org.graalvm.nativeimage.imagecode`): in an image AOT is on, no type proxy, no class generated where it runs | answered `runtime` by a constant key (2026-12-12, [java-frontend.md](java-frontend.md), "The native image's property") |

Where wasm differs from a native image -- no thread unless asked, a Worker serving one
request at a time, no file system on a Worker, the module's size and its gzip limit, the
compile's time on the served corpus -- the difference is recorded in the topic's own file.

## A program's hints: JSON, or a registrar where an AOT engine runs (2026-12-14)

- **Decided (user)**: a Spring program whose main no AOT engine processes (spring-di,
  rest-controller's `Application`, hello-mvcfn and mvcfn on Spring) keeps its entries in a
  `reachability-metadata.json` of `src/main/resources`. Measured against `RuntimeHintsRegistrar`s
  run by a plugin goal of their own on a JDK at `prepare-package`: 131 lines of JSON became 178 of
  Java and 4 of `aot.factories`, the poms +121 lines, the Worker scripts a Maven step, the plugin
  ~300 lines and the test harness ~170; the one gain, class names javac checks, takes no entry
  away. No entry at all is o27's Left 2 (the names evaluated where the program is compiled).
- **A registrar where `process-aot` runs**: `examples/java/spring-boot-runtime-hints`
  (`@ImportRuntimeHints` on its controller; Spring Boot's `process-aot` writes the hints into
  `target/classes/META-INF/native-image/<groupId>/<artifactId>/`, which `wasm` reads first). The
  JDK, the interpreter, the JVM backend's jar, the component and a closed Worker (node 24) give
  the same three answers; with no entry the module finds no greeter (404 each) where the JDK
  greets. Component (`mvn package`, raw / gzip -9): `@ImportRuntimeHints` 28,780,257 / 6,238,199;
  the same 2 entries as JSON 28,764,809 / 6,232,145 (the annotation keeps the registrar and the
  hint API it calls: +15,448 / +6,054); the registrar listed in the application's
  `META-INF/spring/aot.factories` instead 28,764,817 / 6,232,024 (+8 B on the JSON: nothing names
  it where the program runs). The Worker (`-Drontolisp.startup-image=true`)
  8,356,412 / 3,007,324. Compile, this machine at load 4-8: `mvn package` 5:56 min, 6.4 GB; the
  Worker 5:44, 5.8 GB; the JVM jar 9:06, 13.8 GB; the interpreter's start and three answers 2:25.
- **Sizes, the registrars against the JSON that replaced them** (one compiler, raw / gzip -9):

  | output | registrar | JSON |
  | --- | --- | --- |
  | rest-controller, closed Worker | 3,210,099 / 1,221,000 | 3,208,814 / 1,220,773 |
  | rest-controller `WebMvcApplication`, closed Worker | 3,993,295 / 1,498,607 | 3,993,263 / 1,498,813 |
  | hello-mvcfn-spring, closed Worker | 2,686,474 / 1,033,695 | 2,685,983 / 1,033,622 |
  | mvcfn on Spring, closed Worker | 2,761,451 / 1,065,536 | 2,760,884 / 1,065,873 |
  | spring-di, Preview 1 | 3,715,077 / 1,303,472 | 3,714,998 / 1,303,381 |
  | components: rest-controller, hello-mvcfn, mvcfn, spring-di | 11,937,831; 10,019,655; 10,354,990; 3,727,473 | 11,937,253; 10,019,115; 10,354,438; 3,727,406 |

  Every raw size is smaller with the JSON: Spring's hint API registers each resource pattern's
  directories ("/", `META-INF` ..), whose listings the module carries. Redeployed, both below the
  deployed raw size: rest-controller (`wrangler deploy` 3,139.35 KiB / gzip 1,210.06 KiB) and
  hello-mvcfn-spring (2,628.78 / 1,023.31), each answering `/` and `/nope` as the JDK.
- **The Workers from `mvn package`** (2026-12-15, one compiler; raw / gzip -9): the module is
  the CLI's with the same flags but for two kinds of root, so a source path change, not a
  compile difference: servlet-httpserver comes from its sources jar, which carries
  `META-INF/maven/am.ik.servlet/servlet-httpserver/pom.properties` (the removed `build.sh`
  read `servlet-httpserver/src/main/java`), and under `-Pwebmvc` the resource table lists the
  directories of `target/classes` where javac wrote the AOT sources' classes
  (`org/springframework/{context,web/servlet}`, +54 B). With the sources jar on the CLI's
  source path the modules differ in 9 bytes, the image's compile time.

  | Worker | the CLI, as `build.sh` | `mvn package` |
  | --- | --- | --- |
  | hello-mvcfn-spring (`-Pspring`) | 2,671,438 / 972,128 | 2,671,625 / 972,211 |
  | rest-controller `Application` | 3,192,717 / 1,149,238 | 3,192,852 / 1,149,243 |
  | rest-controller `WebMvcApplication` (`-Pwebmvc`) | 3,974,999 / 1,416,970 | 3,975,255 / 1,417,024 |

  `mvn package` takes 3:00 (hello-mvcfn, 5.8 GB), 3:21 and 4:32 (rest-controller, 4.9 / 4.6 GB)
  for the component and the Worker. Redeployed (`wrangler deploy`): hello-mvcfn-spring
  2,614.85 / gzip 961.79 KiB, rest-controller 3,123.88 / 1,139.06 KiB, each answering as the JDK.
- **Measured, not taken** (raw, spring-di unless named): the shared repository's Commons Logging
  entries in place of the one `Jdk14Logger` entry +33 KB, its `latest` answer for Spring
  Framework 7.1.0 +349 KB; a main made AOT (`AotDetector` if/else) +93 KB (rest-controller's
  `Application`).
- **Pinned by** `MavenBuildE2eTest#aSpringBootApplicationOfTheCheckoutBuildsToAComponentAndAWorkerWithOnePackage`
  (spring-boot-runtime-hints: the metadata `process-aot` wrote, the JDK's answers and the
  component's), `FetchSpecE2eTest#javaHttpServer` (`spring`: hello-mvcfn, mvcfn,
  rest-controller, and spring-boot-webmvc through Spring Boot's own
  `SpringApplicationAotProcessor`), `ExamplesE2eTest` (spring-di).
