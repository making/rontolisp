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
| CGLIB proxies (a proxied `@Configuration`, `@Lazy`) generated at build time | the class files the engine writes, read where no source declares a class (2026-12-15, [java-frontend.md](java-frontend.md), "A class no source declares: its class file"): a proxied configuration on every backend |
| build-time initialization: work done once where the image is built, its heap in the image | the start-up run where the program is compiled ([startup-image.md](startup-image.md)) |
| the documented limits: class path fixed at build time, beans and their conditions fixed, no class defined at run time | the restrictions to inherit and document, not to work around |
| the application and its tests run in AOT mode on the JVM before the slow native compile | the fast check before a wasm compile: AOT mode on a JDK and the interpreter |
| the build tool runs AOT (`spring-boot:process-aot`) as one step of `package` | `mvn package`: `process-aot` at `prepare-package`, then `wasm`; for a Spring Boot application Spring Boot's own goal, whose sources `wasm` reads (`ProcessAotMojo.generated`, 2026-12-13), and a Worker from a second `wasm` execution writing `target/worker/`, which the Worker directory's `wrangler.jsonc` names as `main` (`spring-boot-webmvc`, `rest-controller`, `hello-mvcfn`'s `spring` profile; no `build.sh`, "The Workers from `mvn package`" below) |
| `NativeDetector` (`org.graalvm.nativeimage.imagecode`): in an image AOT is on, no type proxy, no class generated where it runs | answered `runtime` by a constant key (2026-12-12, [java-frontend.md](java-frontend.md), "The native image's property") |
| `PreComputeFieldFeature`: every `org.springframework..*Present` `static final boolean` computed where the image is built | measured, not kept (2026-12-18, [java-frontend.md](java-frontend.md), "A condition the classes the program has decide"): the start-up fold drops those branches of a closed Worker already; the rest needs the initializers proved to do nothing else |
| binding hints (`ControllerMappingReflectiveProcessor`, `BindingReflectionHintsRegistrar`) | read as written: 120 KB of `WebMvcApplication`'s Worker, 87 KB of it a `ResponseEntity` return type's own properties, which Spring registers in a `@RestController` ([java-frontend.md](java-frontend.md), "Binding hints of Spring's AOT output") |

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
  away. **No evaluation takes one away either** (measured 2026-12-18): an entry says what a
  run decided (which `Log` implementation made one, which strategies the context lacks), so
  a sound evaluation of the constants finds every candidate and the module grows
  ([java-frontend.md](java-frontend.md), "A computed name's classes evaluated where the
  program is compiled").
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
- **`@ImportRuntimeHints`' registrar kept only by the annotation's class value (2026-12-17, o48)**:
  Spring's `AttributeMethods.canLoad` invokes `ImportRuntimeHints.value()` through `Method.invoke`;
  the generated annotation instance's `value()` is lowered, its class literal loads
  `GreeterRuntimeHints` as a whole program class (all members, reflected too), and
  `registerHints` pulls Spring's aot hint API. A program class named only by an annotation
  element's class literal (no other code of the program names it: `JavaClass.annotationValueOnly`,
  `JavaClasses.annotationValueLiteral`/`used`) is lowered as partial: its class object is kept
  for the annotation's value, its members are not lowered or reflected unless other code names
  it. Component (raw / gzip -9): baseline 27,086,899 / 5,357,497; `registerHints` body empty
  27,082,696 / 5,356,850 (-4,203 / -647); annotation removed 27,076,083 / 5,355,856
  (-10,816 / -1,641); after 27,077,554 / 5,356,374 (-9,345 / -1,123: the registrar's members
  and hint API gone; 1,471 / 518 of the annotation removed difference is the annotation's
  instance and the registrar's class object). Pinned by `JavaLoweringTest`
  `aProgramOfSeveralFilesIsReadFromItsSourceTree`, `doc/*/java/deviations.md`.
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
  the CLI's from the source directories, byte for byte, under one clock (`SOURCE_DATE_EPOCH` =
  the pom's `project.build.outputTimestamp`, 2026-01-01T00:00:00Z): hello-mvcfn `-Pspring` and
  rest-controller `Application`, checked by `cmp`. What `mvn package` once added to the CLI's
  module was not the program: a jar's `META-INF/maven/**/pom.properties` (the sources jars of
  servlet-httpserver, jakarta.servlet, Commons Logging, tiny-json: 4 in the Java Workers, 15 in
  Boot's), the
  listing of `target/classes`' directories where javac wrote the AOT classes, and the start-up
  image's compile time. The table withholds the first two unless a string constant of the
  program names them (`.kb/java-frontend.md`, "Resources"), the plugin passes the third from
  `project.build.outputTimestamp`, and two `mvn clean package` of each are one module (hello-mvcfn,
  rest-controller: module and component byte-identical).

  | Worker | the CLI, as `build.sh` (machine clock) | `mvn package` before | after |
  | --- | --- | --- | --- |
  | hello-mvcfn-spring (`-Pspring`) | 2,671,487 / 972,128 | 2,671,674 / 972,245 | 2,671,203 / 972,117 |
  | rest-controller `Application` | 3,192,764 / 1,149,238 | 3,192,899 / 1,149,245 | 3,192,389 / 1,149,156 |
  | rest-controller `WebMvcApplication` (`-Pwebmvc`) | 3,974,999 / 1,416,970 | 3,975,309 / 1,416,724 | 3,974,738 / 1,416,604 |
  | spring-boot-webmvc | | 8,343,132 / 2,863,434 | 8,340,626 / 2,862,504 |

  The two kinds drop 389 to 571 B of raw, 12 to 130 of gzip, in the Java Workers, 2,506 in
  Boot's. **Measured, not taken**: `META-INF/native-image/**` as a third kind
  (`.kb/java-frontend.md`). A directory named by a word of a constant (`"org"`) or by a
  package spelled with dots kept every class directory of Boot's Worker: both are no name.
  `mvn package` takes 3:00 (hello-mvcfn, 5.8 GB), 3:21 and 4:32 (rest-controller, 4.9 / 4.6 GB),
  12 min (Boot) for the component and the Worker. Redeployed (`wrangler deploy`):
  hello-mvcfn-spring 2,614.44 / gzip 961.63 KiB, rest-controller 3,123.42 / 1,138.91, spring-boot
  8,151.01 / 2,831.70, each answering `/` 200 `Hello World!` and `/nope` 404.
- **Measured, not taken** (raw, spring-di unless named): the shared repository's Commons Logging
  entries in place of the one `Jdk14Logger` entry +33 KB, its `latest` answer for Spring
  Framework 7.1.0 +349 KB; a main made AOT (`AotDetector` if/else) +93 KB (rest-controller's
  `Application`).
- **Pinned by** `MavenBuildE2eTest#aSpringBootApplicationOfTheCheckoutBuildsToAComponentAndAWorkerWithOnePackage`
  (spring-boot-runtime-hints: the metadata `process-aot` wrote, the JDK's answers and the
  component's), `FetchSpecE2eTest#javaHttpServer` (`spring`: hello-mvcfn, mvcfn,
  rest-controller, and spring-boot-webmvc through Spring Boot's own
  `SpringApplicationAotProcessor`), `ExamplesE2eTest` (spring-di).

## The build's time (2026-12-22, `examples/java/spring-boot-webmvc`)

`mvn -o package` on Oracle GraalVM 25.0.5.1 (its JIT is Graal, 18 compiler threads; G1, 43
collector threads; 64 logical CPUs on 32 cores), other builds beside it at load 23 to 29:
645 s wall, 2,057 CPU s (user + sys), 5.7 GB RSS -- `process-aot` 5.4 s, the component's
execution 355 s, the Worker's 279 s. The modules: component 5,153,858 / 2,495,843 B (raw /
gzip -9, sha-256 `aa0accde797fda26`), Worker 5,011,998 / 2,458,065 (`4f26076736c0235c`).

- **One compile, by phase** (the CLI's, byte-identical to the plugin's, each in a JVM of its
  own, the two side by side at load 14 to 18; s of wall / process CPU / the compile
  thread's CPU, from a scratch build printing the three at each phase's end):

  | phase | component | Worker |
  | --- | --- | --- |
  | `Java.read` (the lowering's two passes; parsing is 3 s of it) | 49 / 247 / 48 | 52 / 251 / 51 |
  | splices, user macros, prelude (`CompileFrontend.expand` up to the pruner) | 24 / 51 / 24 | 22 / 49 / 21 |
  | `LibraryDefunPruner` | 8 / 22 / 8 | 8 / 21 / 8 |
  | start-up run | 26 / 65 / 25 | 33 / 81 / 32 |
  | second run (the clock check) | 22 / 38 / 22 | 31 / 47 / 31 |
  | `Image.<init>` | 3 / 9 / 3 | 3 / 10 / 3 |
  | fold (the full walk; the fine walk given up) | 57 / 137 / 6 | 55 / 135 / 5 |
  | image written (`reach` .. `Unmade`) | 9 / 19 / 9 | 10 / 23 / 10 |
  | backend up to the module (`expandTopLevelDefinitions`, scans, codegen) | 50 / 185 / 47 | 48 / 174 / 46 |
  | `shakeCore` | 33 / 173 / 28 | 31 / 162 / 27 |
  | the compile | 282 / 950 / 222 | 294 / 955 / 235 |

  No phase is the build, and no method a phase (JFR `jdk.CPUTimeSample`, 5 ms: the top
  self frame of a phase is at most 16% of it -- `CompiledForms.arguments` in the runs;
  `StartupFold.widened` is 10% of the fold). One backend run only: `all` is not sized.
- **Three quarters of the CPU is the JVM's, not the compile's thread**: of the component's
  950 CPU s the compile's thread takes 222, the JIT 473 (JFR `jdk.Compilation`: 8,011 top
  tier compilations 289 s, 664 OSR ones 164 s, C1 30 s; no method above 9 s; 2,885
  deoptimizations; code cache 92 of 240 MB at most), the collector 82 (`jdk.GCCPUTime`, 125
  collections, 2.6 s paused), the fold's two walks and the parallel scans the rest. A second
  compile in the same JVM still compiles for 417 s of JIT (the first 639 s, under Maven):
  each program takes branches the other left. Flags, one compile each, five at once (load 40
  to 66), wall / CPU s: default 433 / 1,306; `-XX:-UseJVMCICompiler` 432 / 1,084;
  `-XX:+UseParallelGC` 420 / 1,211; `-XX:ReservedCodeCacheSize=1g` 450 / 1,307;
  `-XX:TieredStopAtLevel=1` 670 / 844. None is the plugin's to set.
- **Trap: CPU time is not independent of the load here** (two logical CPUs a core): the
  same compile is 950 CPU s at load 15 and 1,306 at load 50, its compile thread 222 and
  332. A comparison is two builds started together.
- **What the two executions compute twice is everything, on two programs**: the lowering
  reads its boundary (`JavaHostBoundary`: a component, a reactor module), so the forms differ
  from `Java.read` on, and with them the splices, the start-up's heap, the fold and the
  module. A parse cache would share 3 s. What they share is the JVM.
- **Kept**: the two executions at once ([jvm-export.md](jvm-export.md), "The plugin's `wasm`
  goal"), the second run beside the first ([startup-image.md](startup-image.md), "The run"),
  and `Unmade.program` asking the names kept code spells for a candidate's few
  (`Collections.disjoint` walked the many: 5 s a compile). `mvn -o package`, a build of
  each started together, wall s / CPU s / RSS GB, the modules the same bytes in every build:

  | | one execution after the other | now |
  | --- | --- | --- |
  | `spring-boot-webmvc`, the executions at once alone, load 50 to 300 | 868 / 2,387 / 5.6 | 501 / 2,128 / 8.4 |
  | `spring-boot-webmvc`, with the second run beside, load 27 to 48 | 607 / 1,923 / 4.7 | 313 / 1,723 / 9.6 |
  | `spring-boot-webmvc`, all three, against the integration branch without them, load 23 to 308 | 806 / 2,189 / 8.4 | 464 / 2,066 / 8.2 |
  | `rest-controller` (both executions sized), load 73 to 114 | 407 / 1,508 / 4.8 | 263 / 1,391 / 8.1 |
  | `spring-di` (Preview 1 and component, default level), load 87 to 114 | 244 / 620 / 4.1 | 163 / 591 / 5.2 |
  | `yavi` (four executions), load 32 to 71 | 61 / 250 / 2.1 | 43 / 268 / 2.6 |

  The wall is at 52% to 58% of the base, the less the machine has to spare the more, and
  the CPU at 84% to 94%. **RSS is the heap G1 grew to under a
  32 GiB limit, not what the two compiles need**: 7.1 GB under `-Xmx8g`, 15.8 and 17.5 GB
  in builds started beside others (load 94 to 114).
- **Not taken**: a cache of parsed files (3 s a compile); any JVM flag (the build's JVM is
  its user's); the two compiles sharing a front end (the boundary is read by the lowering).
  What is left is in the item's todo.
