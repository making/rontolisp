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
- **No flag of a JVM halves it; the native binary does** (2026-12-22; the component by the
  CLI, the runs of a round started together; wall s / CPU s (user + sys) / RSS GB):

  | round, load | the JVM as it is | what was tried |
  | --- | --- | --- |
  | 25 to 40 | 301 / 1,070 / 4.8 | `-XX:-UseJVMCICompiler` (C2) 296 / 885; `-XX:CompileThresholdScaling=4` 320 / 851; `-Djdk.graal.CompilerConfiguration=economy` 396 / 696; C2 `-XX:-TieredCompilation` 321 / 863; `-XX:+UseSerialGC` 389 / 1,005 / 3.8 |
  | 24 to 45 | 317 / 1,072 / 5.3 | an AOT cache of a training compile (`-XX:AOTMode=record`, `create`: 73 MB) 291 / 936 / 6.5, and 314 / 883 with C2, which is C2's alone; the one-command cache (38 MB) 319 / 1,081, nothing ([jvm-aot-cache.md](jvm-aot-cache.md)); C2 with the thresholds times 4: 336 / 782, and with `-XX:+UseParallelGC` 330 / 721 / 6.0 |
  | 46 to 141 | 450 / 1,256 / 5.3; the Worker 461 / 1,295 / 6.0 | **the native binary 413 / 497 / 10.3, the Worker 421 / 516 / 5.3**; C2, thresholds times 4, ParallelGC 448 / 833 |

  The best of a JVM's flags is a third less CPU at the same wall, in a JVM the plugin
  would have to start; the binary is 40% of the CPU at 92% of the wall, the same bytes
  (component `61fcb1650fb0d148`, Worker `a9b3c3074be1650a`), and it is what the plugin
  compiles with ([jvm-export.md](jvm-export.md), "The plugin's `wasm` goal").
  - **The binary's heap wants a bound, not a size**: with none (80% of 251 GB) it grows to
    11.5 GB for no shorter a compile (512 / 511; six binaries together, load 125 to 150);
    `-Xmx8g` 408 / 565 / 3.4, 6g 413 / 563 / 3.1, 4g 413 / 592 / 3.0, 3g 478 / 577 / 3.1.
    `-Xms4g` and `-Xms2g` under `-Xmx8g` gain nothing (547 to 610 and 559 to 566 CPU s
    against 565 to 610, each twice). Its collections are 222 pauses of 8.6 s in all and 39
    concurrent cycles, started by humongous allocations (`-XX:+PrintGC`, on standard
    output). Since 2026-12-30 a compile's heap grows for what it holds, bounded or not
    ([native-binary-heap.md](native-binary-heap.md)): the Spring Boot Worker 4.1 GB with no
    bound, and under the plugin's options (`-Xmx8g`, 8 collector threads) 271 s / 470 CPU s /
    3.8 GB against 267 / 454 / 4.5 before, side by side.
  - **8 collector threads in the place of the 43 and 11 it takes of 64 processors**: 529
    and 539 CPU s against 565 and 610 at the same wall (664 and 670 s against 660 and 681,
    load 117 to 170), 470 against 497 and 458 to 461 against 497 to 578 in two other
    rounds. `-XX:ParallelGCThreads=8 -XX:ConcGCThreads=2` is what the plugin gives a binary
    that takes them, on a machine of more than 8 processors.
  - **Trap: one configuration twice in one round is 335 and 489 s, 497 and 578 CPU s**
    (load 19 rising to 130). A difference of a tenth between two single runs is none.
  - **Trap: under a load of twice the processors the binary's build is the longer one**
    (755 s against 672 for the two executions at once in the JVM, load 150 to 178; 377
    against 397 at load 55 to 78): a process of few threads is given less of an
    overbooked machine than a JVM with its JIT's and collector's.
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
- **By the native binary the build is at 43% of the base's CPU and 51% of its wall**
  (2026-12-22, the tree `5be071e6f` with the plugin's engine; `mvn -o package` of
  `spring-boot-webmvc`, wall s / CPU s / RSS GB, a process's for the binary; the modules
  the same bytes in every build, component 5,099,332 / 2,481,853 `61fcb1650fb0d148`,
  Worker 4,959,485 / 2,444,852 `a9b3c3074be1650a`):

  | | one execution after the other in the JVM | the two at once in the JVM | the two at once by the binary |
  | --- | --- | --- | --- |
  | one load: the at-once builds run again beside the first until it ends, load 61 falling to 47 | 627 / 2,172 / 5.3 | 353 / 1,975 / 9.8, then 298 / 1,757 / 8.7 | 330 / 977 / 3.8, then 308 / 899 / 3.7 |
  | started together, load 55 falling to 18, the binary's collector threads not yet bounded | 695 / 2,171 / 5.3 | 397 / 1,943 / 8.2 | 377 / 1,116 / 3.2 |
  | started together and six other builds beside, load 151 to 178 | 1,308 / 2,584 / 5.4 | 672 / 2,195 / 14.4 | 755 / 1,180 / 5.8 |

  In CPU the binary's build is at 41% to 51% of the base, in wall at 49% to 58%; the two at
  once in the JVM are at 81% to 91% and 48% to 57%. **The wall is one compile's**, which
  by the binary is as long as in the JVM under one load (2% shorter over the four builds
  of the first row; 7% to 8% for one compile alone) and longer on a machine booked twice
  over: what is left of the wall is inside a compile.
- **One compile by the binary, by phase: the JVM's wall, phase for phase** (2026-12-22,
  the merged tree `e66f52c03` with a mark at each phase's end, the times the kernel's of
  `/proc`; the four compiles together, load 27 to 35; s of wall / process CPU / the
  compile thread's CPU; the modules the same bytes by both, component 5,099,332 /
  2,481,852 `33ce0240e62d12cb`, Worker 4,524,226 / 2,210,805 `53590199e2559fcd`):

  | phase | component, binary | component, JVM | Worker, binary | Worker, JVM |
  | --- | --- | --- | --- | --- |
  | `Java.read` | 50 / 66 / 48 | 55 / 261 / 53 | 53 / 75 / 51 | 49 / 244 / 48 |
  | splices, user macros, prelude | 20 / 21 / 20 | 21 / 47 / 20 | 16 / 19 / 16 | 19 / 45 / 19 |
  | `LibraryDefunPruner` | 8 / 9 / 8 | 7 / 20 / 7 | 8 / 9 / 8 | 8 / 20 / 8 |
  | start-up run | 27 / 59 / 26 | 25 / 96 / 25 | 40 / 96 / 38 | 33 / 118 / 32 |
  | clock check (the second run is beside the first) | 5 / 6 / 0 | 3 / 6 / 0 | 4 / 6 / 0 | 5 / 8 / 0 |
  | `Image.<init>` | 3 / 6 / 3 | 3 / 4 / 3 | 3 / 3 / 3 | 3 / 4 / 3 |
  | fold | 62 / 84 / 5 | 61 / 152 / 5 | 56 / 82 / 6 | 55 / 129 / 5 |
  | image written | 4 / 4 / 4 | 5 / 17 / 5 | 3 / 5 / 3 | 5 / 22 / 5 |
  | backend up to the module | 43 / 61 / 40 | 52 / 190 / 49 | 41 / 58 / 38 | 50 / 176 / 45 |
  | shake | 23 / 43 / 20 | 32 / 172 / 28 | 23 / 42 / 21 | 37 / 184 / 33 |
  | the compile | 245 / 360 / 173 | 264 / 965 / 195 | 247 / 395 / 183 | 262 / 951 / 198 |

  The front end and the fold are the same seconds in both; the binary is ahead in the
  backend and the shake, whose code a JVM meets cold late in a compile, and behind in the
  start-up run, an interpreter's dispatch a JIT has profiles for. The fold is a quarter of
  the wall, one thread's walk while the compile's thread waits (5 s of its own).
- **The seconds a thread waited, and the walks asked a second time** (2026-12-22, by the
  native binary; the tree `20a8c4ed5` with the phase marks against the tree with them, the
  four compiles together, load 72 to 88; s of wall / process CPU / the compile thread's
  CPU; the modules the same bytes, component 4,973,034 / 2,407,212, Worker 4,381,187 /
  2,111,787):

  | phase | component, before | after | Worker, before | after |
  | --- | --- | --- | --- | --- |
  | `Java.read` | 60 / 87 / 58 | 62 / 82 / 60 | 63 / 90 / 61 | 62 / 78 / 60 |
  | splices, user macros, prelude | 19 / 21 / 19 | 16 / 22 / 15 | 19 / 23 / 18 | 17 / 27 / 16 |
  | `LibraryDefunPruner` | 11 / 12 / 11 | 6 / 10 / 6 | 12 / 14 / 12 | 7 / 11 / 7 |
  | start-up run | 37 / 79 / 35 | 38 / 87 / 36 | 61 / 142 / 58 | 62 / 153 / 60 |
  | clock check, the fold's program resolved | 15 / 19 / 5 | 2 / 6 / 1 | 15 / 20 / 6 | 1 / 4 / 1 |
  | `Image.<init>` | 4 / 4 / 3 | 3 / 5 / 3 | 4 / 4 / 4 | 4 / 9 / 4 |
  | fold | 91 / 119 / 3 | 97 / 128 / 2 | 94 / 112 / 3 | 88 / 113 / 3 |
  | image written | 5 / 8 / 5 | 6 / 11 / 6 | 6 / 13 / 6 | 5 / 6 / 5 |
  | backend up to the module | 56 / 72 / 51 | 58 / 74 / 53 | 56 / 73 / 52 | 55 / 76 / 50 |
  | shake | 29 / 47 / 25 | 33 / 55 / 28 | 50 / 71 / 44 | 32 / 55 / 25 |
  | the compile | 326 / 468 / 215 | 320 / 482 / 210 | 380 / 561 / 264 | 334 / 532 / 230 |

  What moved, each in its topic's file: the clock check's second run starts with the first
  and the fold's program is resolved on a thread ([startup-image.md](startup-image.md),
  "The run": the binary's second run ended 8 to 10 s behind the first); the pruner's and
  the prelude's surface facts and the user-macro pass's 19 gates are asked together
  ([startup-image.md](startup-image.md), "The backend's read-only scans on threads"), the
  pruner searches a string literal for the bundled names only where it holds a colon, a
  parenthesis or a quote (1.2 s of its `collectReferences`); the Worker's memory is packed
  with its matches found once on threads (17.4 -> 3.3 s:
  [optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "The initial
  memory, packed: Huffman codes by block"); a source-path root is asked once whether it is
  a directory (2 s of 38 roots' `stat`). The Worker's same compile at load 26 to 56, the
  binary recording samples: 232 s, its fold 45 s.
  - **Trap: the fold's seconds are the load's**: one thread's walk, 45 s at load 26 to 56
    and 87 to 97 at load 72 to 88 in the same binary, which moved a compile's wall by more
    than everything above saved (the component's two columns).
  - **The binary is profiled by its own samples**: `perf` is closed on this machine
    (`perf_event_paranoid` 4) and the image has no symbols; `NATIVE_IMAGE_OPTIONS=--enable-monitoring=jfr`
    builds one that takes `-XX:StartFlightRecording=filename=..,settings=..` with
    `jdk.ExecutionSample` (10 ms), read as a JVM's recording. Its fold is as flat as a
    JVM's (`widened` 7%, the identity tables of the walk's notes 8%, `recorded` 5%).
- **By the native binary the build is at most half of the base in four pairs of five**
  (2026-12-22; `mvn -o package` of `spring-boot-webmvc`, the base the integration branch
  `9ddbba9b1` one execution after the other in the JVM, beside it builds of the tree with
  the two executions at once by its binary, one after another until the base ends: the
  first is the one started with the base; wall s / CPU s / RSS GB; the modules the same
  bytes in every build, component 4,509,867 / 2,148,365 `69f12c2bee010321`, Worker
  4,370,159 / 2,109,841 `64f64c25836f6529`):

  | pair, load | the base | the binary's builds beside it |
  | --- | --- | --- |
  | `7c191641e`, 13 to 35 | 524 / 1,901 / 5.3 | 252 / 846 / 3.9 (48%), then 227 / 717 / 4.1 (43%) |
  | the same, 24 to 52 | 630 / 2,167 / 5.4 | 307 / 969 / 3.6 (49%), then 241 / 782 / 3.7 (38%) |
  | the same, 30 to 69, this tree's corpus tests beside the first build | 605 / 2,098 / 5.7 | 315 / 952 / 3.5 (52%), then 233 / 757 / 3.6 (38%) |
  | `9abb2a949` (the lowering's two lists kept), 21 to 28 | 490 / 1,859 / 6.0 | 220 / 754 / 3.5 (45%), then 247 / 804 / 3.8 (50%) |
  | the same, 24 to 54 | 599 / 2,056 / 6.3 | 295 / 927 / 3.5 (49%), then 229 / 755 / 3.5 (38%) |

  The builds beside one base are 44% to 48% of it on average, 38% to 52% each: a build of
  two processes of few threads moves with the load more than the base's JVM does (the
  trap above), so one build is no measurement.
- **Not taken**: a cache of parsed files (3 s a compile); any JVM flag, and a JVM the
  plugin would start for them (a third less CPU at best, above); the two compiles sharing
  a front end (the boundary is read by the lowering).
  - **A cache across builds**: after one string of the controller changed, 149 of the
    86,703 forms the backend is given differ, half of them by a name spelt from an offset
    in the source (`--dump-ir` of the component, 2026-12-22). But every phase before the
    backend is of the whole program and answers only by running, and the module's tables
    (indices, the shake, the outliner) are the whole program's: what keeps work soundly is
    an incremental compiler, a dependency record a lowered body and a folded fact, not a
    cache beside this one.
  - **The binary at `-O3`**: 3% of a compile's wall for a binary half as large again
    ([startup-image.md](startup-image.md), "The image").
  - **The size rule's second backend run known beforehand**: on `rest-controller`'s Worker
    it is 165 CPU s of 1,373 and 11 s of 346 (`auto` against `all`, the component at
    `config` in both, load 138 to 160; the same bytes), and the image's module wins by
    11.0% raw and 7.0% gzip (2,116,215 / 1,053,643 against 2,378,104 / 1,132,971 as it
    came). What would skip the run is a guess of the rule's answer, and the answer is the
    output: a wrong guess is another module of the same source. `all` is the level that
    compiles once.
  What is left is one thread's seconds inside a compile: "What a phase is made of" below.
- **A binary built with a profile compiles the Worker 15% sooner, in every phase**
  (2026-12-23; built by CI's `native-image` job on non-PR runs, Linux only: on the macOS runner, 7 GB, the
  instrumented build ran out of memory in "Compiling methods" on every run from 2026-12-23 to 12-29, so macOS builds
  without a profile as before). `native-image --pgo=` of the profile an
  instrumented binary (`--pgo-instrument`) wrote while it compiled another program,
  `rest-controller`'s closed Worker (1:56 of training, 41.8 MB of profile). The Boot
  Worker by three binaries of the tree `70390f766` started together -- as CI builds it,
  with the lowering's kept lists of 2026-12-23 ([java-frontend.md](java-frontend.md), "The
  lowering's passes"), with the profile -- wall s (CPU s):

  | load | as built | the lowering's lists kept | with the profile |
  | --- | --- | --- | --- |
  | 24 falling to 17 | 214.0 (353) | 214.6 (366) | 181.8 (305) |
  | 95 falling to 56 | 342.3 (538) | 345.5 (528) | 307.0 (441) |
  | 55 falling to 32 | 235.2 (406) | 231.8 (394) | 198.5 (344) |

  32 to 37 s sooner with the profile; the nine modules the same bytes (4,263,456 /
  2,103,493 `26f4c09093b58469`). By phase in the first row, s of wall:

  | phase | as built | lists kept | with the profile |
  | --- | --- | --- | --- |
  | `Java.read` (its first pass's thread CPU) | 43.8 (29.5) | 40.8 (26.6) | 38.0 (26.3) |
  | splices, user macros, prelude | 12.9 | 12.6 | 11.1 |
  | `LibraryDefunPruner` | 4.5 | 4.5 | 4.0 |
  | start-up run | 37.4 | 39.1 | 30.9 |
  | `Image.<init>` | 3.0 | 2.9 | 2.5 |
  | fold | 45.4 | 48.5 | 39.9 |
  | image written | 3.4 | 3.2 | 3.1 |
  | backend up to the module | 38.2 | 36.7 | 31.2 |
  | shake | 22.8 | 22.9 | 19.6 |

  The binary with the profile is 195,889,560 B against 241,568,152.
  - **Trap: `--pgo-instrument` does not build with the FFM upcalls registered** (GraalVM
    25.0.5.1): `GraalError: mismatched definition: r10|QWORD != r10|QWORD[.]` in each of
    the 38 `UpcallStubsHolder.upcallLow_*` stubs. The instrumented image is built with the
    `upcalls` of the two `reachability-metadata.json` that list them (`rontolisp`,
    `rontolisp-objc`) withheld, which no compile calls: `--exclude-config` of the two
    files in the jar and `-H:ConfigurationFileDirectories` of copies with `foreign.upcalls`
    emptied (built and run so: the same module as the binary without). The image built
    with the profile keeps the files as they are.
  - **A profile of an older tree still serves**: the tree `3706912e1` (three items on:
    the reflection tables' lines of members, the fetch timeouts, a speed-0 defun's cold
    code, the two levers of 2026-12-23) built with the profile `70390f766`'s instrumented
    binary wrote, against the same tree built without, the two started together: 246.5 ->
    218.5 s (load 40 falling to 14), 361.5 -> 327.7 s (100 falling to 27), 496 -> 380 s
    on a machine booked over (14 rising to 100); the same bytes (4,035,870 / 2,048,890
    `035faf3d9658ac0a`). 9% to 11% where the tree's own profile gave 15%.
    **Not one a week older**: the ci-spec corpus to wasm, 4 processors, three binaries of
    2026-12-29: with a profile of 2026-12-22 218 s (311 CPU s), without one 173 s (251), CI's
    with its own tree's 148 s (229); the passes written since the profile are not in it.
  - **Trap: one phase of one compile moves by a tenth between two binaries of one tree**
    (the fold 44.7 and 47.8 s, the start-up run 37.4 and 39.1 s in the first row's two
    columns without a profile): a lever of 3 s is read off its phase's thread CPU over
    several rounds, not off a compile's wall.
  - **Nothing measured loses by a profile of that one Spring compile**: the 73 compile
    legs of the 23 Java examples and of nine closed outputs of theirs (JVM classes,
    modules, components), the three binaries at once at six jobs each: 1,432 CPU s as
    built, 1,430 with the lists kept, 1,234 with the profile (5:21, 5:13 and 4:38 of
    wall), every output the same bytes by the three. The interpreter, each pair started
    together: the bench report's ten programs and its four held-out ones are 9% to 33%
    sooner with the same results (`fib` 9.29 -> 6.90 s, `clos` 30.7 -> 23.9, `mandelbrot`
    16.3 -> 12.3, `collatz` 27.0 -> 18.2, `words` 4.86 -> 4.44). Other front ends to wasm
    at `--optimize`, the same bytes: `examples/cloudflare-workers/httpbin-ningle/check.lisp`
    21.1 -> 17.1 s, `examples/clojure/bundled-namespaces.clj` 13.6 -> 12.8 s,
    `examples/llm/llm.lisp` 3.1 -> 2.5 s.
  - **Trap: a profile takes the message of an implicit exception** in a cold method: a caught
    `ArrayIndexOutOfBoundsException` of `Calendar.set` read `Stack trace is imprecise, ...`
    (GraalVM 25.0.4 and 25.0.5.1, 2027-01-02; CI's Linux binaries only, a build without a
    profile answers right). `-H:-ReduceImplicitExceptionStackTraceInformation` beside `--pgo=`
    keeps it, a one-class image 10,488,072 -> 11,012,360 B; the binary's own growth is not measured.
  - **CI builds it in the `native-image` job, on non-PR runs only**: an instrumented
    binary (`--pgo-instrument`, the FFM upcalls withheld above), the training compile
    (`rest-controller`'s closed Worker with `-XX:ProfilesDumpFile=`, under
    `RONTOLISP_COMPILE_HEAP=1`: one process, not the second start of a compile, which no
    instrumented binary was tried with), then the build
    with `--pgo=` of that profile; a pull request builds without a profile. The profile
    is not kept in the tree: 41.8 to 53.3 MB of JSON (4.8 MB gzip -9) of method names
    and signatures with call, conditional, virtual, monitor and sample counts, tied to
    a build's method ids (GraalVM documents the profile as a summarized log of events).
    Local cost of the steps (the tree `e4ac09c14`, load 35 to 70, a cached Rust build):
    instrumented build 21:12 min including a cold 13 min Rust build (native-image
    3m31s), training 1:56 to 3:00, the build with the profile 11:49 (native-image
    8m51s) against 7:10 without one (native-image 4m52s), both `clean package
    -DskipTests` with the git-info plugin skipped (JGit's scan took 2m30 here; CI runs
    it on both). Binaries of that tree: 252,905,880 B without a profile, 208,013,720 B
    with one (-44.9 MB).
  - **What trains it: the Spring compile alone** (2026-12-23). Against the profile of
    the Spring compile alone (`rest-ours.iprof`): adding the interpreter benchmark (the
    bench report's 14 programs in one run: 162.9 -> 156.9 s user, -3.7%, 10 faster and
    4 slower, load ~180; the binary 208.0 -> 209.6 MB); adding a Common Lisp compile
    (`httpbin-ningle/check.lisp` 22.8 -> 20.5 s) and a Clojure compile
    (`bundled-namespaces.clj` 16.7 -> 16.9 s, `llm.lisp` 4.15 -> 3.92 s; the binary
    208.0 -> 230.7 MB, +22.7 MB). Neither is taken.
  - **Three pairs, the two binaries of `e4ac09c14` started together, the Boot Worker**
    (2026-12-23; wall s / user s, load, as built then with the profile): 384.6 / 594.4
    against 333.4 / 515.4 (175 falling to 100); 249.8 / 404.6 against 218.3 / 355.0
    (78 falling to 25); 233.6 / 367.9 against 206.0 / 314.0 (35 falling to 21): 51.1,
    31.4 and 27.7 s sooner (11.8% to 13.3%), the module the same bytes in all
    (4,035,870 / 2,048,890 `035faf3d9658ac0a`).
  - **Other platforms**: built by the same steps; measured only on linux-x86_64.
- **What a phase is made of, by the binary's samples** (2026-12-23; the tree
  `aba22a2b9`, the Worker, load 12 rising to 30, 236 s; s of the phase's main thread
  unless said):
  - The lowering's first pass 27.6: the functions over the class objects 9.5 (15 rounds
    over 6,300 class objects on average, 2 in the kept pass: `classMemberFunctions` 2.6,
    2.0 of it the JDK's named lines, `classMembersFunction` 1.8, `placed` 0.9), the classes
    registered 4.6 (the parse 2.3), reflection's calls over the class objects 2.4, the
    library's resource asked for 14,553 names 0.9 (64 microseconds each), the order of the
    initializations 0.7.
  - The start-up run 30.4: `CompiledForms.arguments` 4.9 of its own, and the clock's
    derivation 5.0 around the built-ins its wrappers call
    ([startup-image.md](startup-image.md), "The run", its cost).
  - The fold's thread 47.9, flat: `widened` 6.3%, `recorded` 5.4%, `enter` 4.6%, the
    identity tables 6%, `union` 3.5%, `ItemSet.add` 3.4%.
  - The backend behind the expansion 17.6 on one thread, no walk above 2:
    `injectMvSpillGlobal` 2.0, `QuotedSharing.of` 1.7 (an identity set of every code cons,
    1.0 of it the set growing), the `usesSymbol` walks 1.0, the census of symbols 0.95,
    `DefvarGuards.collect` 0.85, `anyNameResolvable` 0.8, `ReadBeforeStore.collect` and
    `usedLayoutTags` 0.74 each. The code 9.4, 1.7 of it the size level's two emissions of
    an integer site (`WasmSizeChoice.measure`).
  - `WasmRefTypeFolder` 5.6: the walks 3.7, the decode of each walked body 1.3.
  - `PackageRegistry.splitQualified` 9.9 CPU s over all threads and phases (3.5% of the
    compile's samples): `indexOf(':')` over names that hold none, the lowering's long
    ones most of it. By the tree `ae2f3ec29` 11.4 (load 27 rising to 78): the vectorized
    stub 45% of it, `String.indexOf` around it (the string's fields loaded) 38%, the
    table of qualified names 5%; none in the lowering's two passes, 7 s on the main thread.
- **Kept, the walks' splits and identity sets (2026-12-23)**: a symbol keeps its package
  split ([packages.md](packages.md), "A symbol keeps its split"), the walk for the literals
  two sites share and the image's walk for the texts it spells meet a form's own conses
  ([quoted-data.md](quoted-data.md), "A node two literals reach is one object";
  `StartupImage.Image.spelledTexts`). The first two against the tree `ae2f3ec29`, two
  binaries of it built alike (phase marks, JFR, no profile), started together, the Worker;
  wall s (the main thread's CPU s):

  | load | before | after |
  | --- | --- | --- |
  | 21 rising to 283 | 623.8 (266.1) | 612.7 (256.3) |
  | 244 falling to 146 | 486.5 (236.5) | 472.8 (228.0) |
  | 146 falling to 121 | 479.8 (272.5) | 464.1 (253.1) |

  11 to 16 s of wall, 8.5 to 19.4 of the main thread; the six modules the same bytes
  (3,986,925 / 2,039,462 `ba11ea18d3e5d845`), and so the Java examples' 73 compile legs and
  400 of the 401 examples' compiles that succeed, the other a JVM class that carries the
  compiler (`clojure/macros.clj`): the program's classes the same, the compiler's not. The medians by phase, main thread: the library splices
  -2.5, the backend behind the expansion -2.6, the pruner -1.4, the start-up run -1.2,
  the package resolution -0.6, the scans in front of the expansion -0.6. In one profiled
  compile of all three: `splitQualified` and `qualifiedName` 151 samples of 10 ms where
  `splitQualified` was 1,138, `QuotedSharing.of` 51 where it was 188, `spelledTexts` 40
  where it was 112. **Measured, not taken**: `LispTrees.rebuildSpine`'s two lists and
  their arrays as one array (209 samples against 232, within a run's spread).
- **Kept beside them (2026-12-23)**: the walks still asking a name for its split ask the
  symbol (`splitQualified` 78 -> 67 samples), and the Java parser's failed guesses are one
  exception made once ([java-frontend.md](java-frontend.md), "The lowering's passes":
  `JavaParser.error` 102 samples -> none). Three binaries started together, three rounds
  each, the Worker; wall s (the main thread's CPU s), the modules the same bytes:

  | load | `70390f766` | `ae2f3ec29` | with all of the above |
  | --- | --- | --- | --- |
  | 10 rising to 50 | 289.9 (197.7) | 256.3 (171.3) | 270.4 (176.2) |
  | 47 rising to 52 | 340.6 (246.6) | 319.2 (221.9) | 338.9 (233.0) |
  | 52 rising to 74 | 326.2 (225.5) | 326.2 (215.8) | 317.1 (206.2) |

  | load | `ae2f3ec29` | with all of the above | the same, the split asked anew each time |
  | --- | --- | --- | --- |
  | 30 rising to 48 | 265.2 (187.4) | 257.3 (182.3) | 264.9 (186.6) |
  | 48 rising to 74 | 310.8 (208.1) | 309.1 (202.3) | 328.5 (213.8) |
  | 64 falling to 46 | 277.0 (183.2) | 261.0 (174.9) | 264.7 (178.5) |

  Against `70390f766` 2 to 20 s of wall, 14 to 22 of the main thread; against `ae2f3ec29`
  the main thread 5 to 8 s shorter in the second rounds, the phases the walks run in by
  the same medians as above (the splices -2.0, the backend behind the expansion -2.0, the
  pruner -1.0, the image's order -0.7), while in the first rounds the untouched phases
  moved by more (the fold 71.0 -> 79.1 and 75.5 -> 83.0 s, the lowering's first pass +2):
  **trap: three binaries at once at load 50 move a compile's wall by up to 20 s either way**. The
  split kept in the symbol is the gain: asked anew it gives back 4.3 s of the main thread
  (median; the splices +2.2, the pruner +1.0).
- **Kept too, measured by samples (2026-12-23)**: the objc, appkit and usocket splices'
  detection walks upcase a bare name only under their own packages (`String.toUpperCase`
  from them 82 samples of 10 ms -> none; 185 -> 78 in all, the rest
  `PackageResolver.resolveUnqualified`'s case retries).
- **Kept, what the passes ask of the whole program (2026-12-23)**: the arms over the class
  objects a pass thrown away leaves standing and the jar asked only under the library's roots
  ([java-frontend.md](java-frontend.md), "The lowering's passes", "The library"), what a name
  reads as noted while the package registry stands ([packages.md](packages.md)), the pairs of
  the start-up run's resolution, one census of the program's names and the backend's settled
  questions asked once ([startup-image.md](startup-image.md), "The backend's read-only scans
  on threads"). Binaries built alike (phase marks, no profile) and started together, the
  Worker; wall s (the main thread's CPU s, the process's user s):

  | load | `70390f766` | `38aa7cce0`, the tree before these | with these |
  | --- | --- | --- | --- |
  | 47 rising to 189, falling to 101 | 539.5 (229.9, 514) | 538.8 (203.6, 462) | 508.4 (170.7, 425) |
  | 80 falling to 41 | 273.3 (205.0, 439) | | 225.3 (141.5, 393) |
  | 39 rising to 100, falling to 51 | 344.0 (227.0, 446) | | 279.0 (151.7, 428) |
  | 64 rising to 84, falling to 51 | | 404.3 (239.2, 485) | 367.2 (196.6, 450) |

  31, 48 and 65 s sooner than by `70390f766`, 30 and 37 than by the tree before. The module
  is that tree's byte for byte (3,897,466 / 2,020,170 `5f5e3c99c3a17b13`; `70390f766`'s
  4,263,456 / 2,103,493 differs by the items between), and so are its component, the
  examples' other closed Workers and served components (`WebMvcApplication`,
  `spring-boot-rest-client`, the Spring ones), the 73 legs of the Java examples, the 488 of
  all examples but the one that carries the compiler, and each ci-spec case but where it
  prints the compiler's build time. The main thread by phase, medians of the three rounds with
  `70390f766`:

  | phase | `70390f766` | with these |
  | --- | --- | --- |
  | the lowering's first pass, its kept pass | 34.6, 14.3 | 19.0, 11.0 |
  | the front end behind it (splices, user macros, prelude, pruner) | 25.6 | 8.4 |
  | `Image.<init>` | 3.7 | 0.7 |
  | the backend: package resolution, the scans, the expansion, the scans behind it | 2.1, 5.5, 5.5, 15.6 | 1.0, 2.2, 3.4, 5.5 |

  - **The fold's wall went the other way**, 181.9 -> 244.5, 52.2 -> 68.5 and 70.0 -> 97.2 s
    between the two binaries for the same work (165.4 and 162.7 M joins): the walk over larger
    sets, and of the 1,252 samples more on its thread (4,636 -> 5,888) 294 the start-up's
    interpreter answering what a class's members are. The rounds are ahead of the order that
    halves the joins ([startup-image.md](startup-image.md), "The order of the walks").
  - **A new pass or question about the whole program asks the census or `SettledProgram`,
    never a walk of its own**: the some fifty walks they stand for were, in the first round
    with `38aa7cce0`, 15 of the main thread's 27 s around the backend's expansion and 9.5 of
    the 17 of the front end behind the lowering.
  - **Left, each measured** (profile of the compile, load 100), 1.5 s and less but the last:
    the three resolutions of the whole program (the prelude splice's 1.45, the pruner's 1.4,
    the backend's 1.3: the registry differs between them, so one's answers are not another's);
    `GrayStreamsLibrary`'s two walks, which expand each form's built-in macros, 1.4; the JDK's
    lines of members read for the class objects in the first pass 1.2; `JavaLibrary`'s forms
    read to learn what they define 0.6; the parse of the files registered 3.4, one after
    another as the classes are met: read ahead on threads it would read files no pass meets.
