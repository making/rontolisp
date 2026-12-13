# A Spring Boot WebMvc application on wasm and Workers

Difficulty: High

Spring's native-image route is the reference for this item: `.kb/spring-native-lessons.md`.

Model: Fable (user's grant for this item only, 2026-12-12).

Filed 2026-12-12. Most Spring applications are Spring Boot applications:
`@SpringBootApplication`, `SpringApplication.run`, `spring-boot-starter-webmvc`,
`application.properties`. None runs on the compile paths today; the Spring examples bootstrap
a `DispatcherServlet` by hand.

Route: Spring Boot's own AOT processing (`spring-boot-maven-plugin`'s `process-aot`, the one a
GraalVM native image uses) evaluates auto-configuration and its conditions on the JDK at build
time, so no condition reads a class file at run time; the program runs in AOT mode. Builds on
o27 (AOT output compiled) and o28 (proxied configuration, if any auto-configuration needs it).

Steps, each measured before the next:

1. On the interpreter, `SpringApplication.run` of a hello `@RestController` application in
   AOT mode: where it stops (logging system, banner, environment, `SpringFactoriesLoader`).
2. The web server: Spring Boot's `ServletWebServerFactory` over `servlet-httpserver`'s
   `ServletHttpServer` instead of Tomcat, so the starter minus Tomcat serves on a component and
   a Worker.
3. An example (examples/java/spring-boot-webmvc, its Worker under
   `examples/cloudflare-workers/`) built by `mvn package`, the same source on a JDK, answering
   the same; sizes, compile time and first request recorded.

What Spring Boot learned supporting GraalVM native image is the plan's starting point, used
actively, not rediscovered: a native image is a closed world compiled ahead of time, as a
wasm module is. From Spring Boot's and Spring Framework's public reference documentation
("GraalVM Native Image Support", "Ahead of Time Optimizations") and their sources
(Apache-2.0):

- AOT processing freezes the bean factory at build time: conditions, profiles and
  `@ConditionalOnProperty` are evaluated then, the class path is fixed, and the generated
  `__BeanDefinitions` and `ApplicationContextInitializer` replace scanning and reflective
  bean creation (`spring.aot.enabled`).
- The `RuntimeHints` API (`RuntimeHintsRegistrar`, `@ImportRuntimeHints`, `@Reflective`,
  `@RegisterReflectionForBinding`) and the hints Spring Boot ships (configuration properties
  binding, logging, the banner, `SpringFactoriesLoader`) become the compiler's metadata, with
  the shared `graalvm-reachability-metadata` repository for third-party libraries (the Maven
  plugin's `metadataRepository`).
- CGLIB proxies are generated at build time (o28's question).
- Spring Boot's documented native limitations (no class-path change, beans fixed at build
  time, properties that change a bean's conditions fixed) are the restrictions to inherit and
  document, not to work around.
- Its test flow -- running the application and its tests in AOT mode on the JVM before the
  slow native compile -- gives the fast check here: AOT mode on a JDK and the interpreter
  before the wasm compile.

Where wasm differs from a native image (no threads unless asked, the Worker's single
request at a time, no file system on Workers, module size and gzip limits), record the
difference in `.kb` and the docs.

Same-source rule: the application's source runs unchanged on a JDK (`mvn spring-boot:run`) and
on wasm.

## State (2026-12-13)

Step 1 is done on the interpreter: the probe (the artefacts' `boot-probe/`, its `README.md`
"The Spring Boot probe") starts in AOT mode and answers its four requests as the JDK in AOT
mode answers them.

Step 2 is done as a module: `servlet-httpserver-spring-boot/` (`.kb/servlet-httpserver.md`,
"As Spring Boot's web server") is the factory and its auto-configuration, over
`servlet-httpserver`'s start in two steps; the probe's pom names it and the probe has no
class but the application's two. Its test asks one application on it and on Tomcat. It
loads every servlet where the server starts, so the `DispatcherServlet` is initialized in
a Worker's start-up image with no property set. Left of step 2: a graceful stop and a
start after a stop (the server's stop in two steps), what the factory refuses (TLS,
HTTP/2, compression and the rest its `README.md` lists), a starter that leaves Tomcat out
by itself. The module's SNAPSHOT is deployed by its workflow once the branch reaches
`develop`: until then nothing resolves it but a local repository.

Step 3 is done for a component and a Worker (2026-12-13): `examples/java/spring-boot-webmvc`
and `examples/cloudflare-workers/spring-boot-webmvc` (a `wrangler.jsonc` and a README: no
Java, no `build.sh`, no `src/`). One `mvn package` runs Spring Boot's own `process-aot`,
whose sources the plugin's `wasm` goal reads, and two `wasm` executions; then
`npx wrangler dev`. The JDK (`java -jar`, `spring-boot:run`, AOT mode), the interpreter,
the component under `wasmtime serve` and the Worker under node 24 and `wrangler dev` give
the same statuses and bodies to nine requests. Pinned by the plugin's `MavenBuildE2eTest`
(`aSpringBootApplicationOfTheCheckoutBuildsToAComponentAndAWorkerWithOnePackage`, 534 s,
run by CI's plugin job). The JVM backend's output answers them too (27 fixed; by hand, no
test runs it). A plain Preview 1 module initializes the context and ends where the server
starts, as every served program does there (`a Preview 1 .wasm cannot listen`). Not there:
the example as an entry of `java-http-server-spec.yaml`, the Worker's deploy (the user's
decision).

What the application's author writes, beside Spring Initializr's project (against
`examples/java/rest-controller`, the same kind of controller with no Spring Boot: a
bootstrap of 48 lines or `WebMvcApplication` and `WebConfig` of 62, 64 lines of
reachability metadata, a `build.sh` of 60 lines restating the pom for the Worker):

- nothing in `src/`: `Application` is the 15 lines of `@SpringBootApplication`;
- in the pom: four exclusions under `spring-boot-starter-webmvc` and the dependency
  `servlet-httpserver-spring-boot`; the `process-aot` execution of
  `spring-boot-maven-plugin`; `rontolisp-maven-plugin` with a `wasm` execution an output
  (the Worker's: six parameters); Central's snapshot repository until a release;
- a `wrangler.jsonc` whose `main` is `target/worker/index.js`.

The probe writes no metadata and shadows no class (2026-12-13: the proxies of 21, the
configuration read of 16 and the protection domain of 19; the module's metadata holds the
three entries of 6, 11 and Spring Boot's log formatter). What it still stands on is the
pom's four exclusions, each measured 2026-12-13 by taking it out (the interpreter; the
artefacts' `README.md` has the lines):

| Kept | What came |
|---|---|
| SnakeYAML | it answers; the Worker is 6,192,802 B / 2,239,970, 152,755 B / 59,591 more. With an `application.yaml` the start fails: `new InputStreamReader(PushbackInputStream,CharsetDecoder) is not supported` (SnakeYAML's `UnicodeReader`). So the exclusion is for the size, and YAML is not read yet |
| Jackson | the compile stops at `CoreXMLDeserializers` (`javax.xml.datatype.DatatypeFactory`), the first stop of an unknown count. Without it no handler answers an object as JSON and the error page's body is empty |
| logback | the compile stops at `RollingCalendar` (3) |
| Tomcat | the AOT processing freezes the module's factory (its auto-configuration is sorted first by name) and Tomcat's customizer beans, which need `TomcatServletWebServerFactory`: `javax.management.MBeanRegistration` |

On the compile paths (measured 2026-12-13 on the same probe, load 5-13; raw / gzip -9; the
commands in the artefacts' `README.md`). The rows of the module are the probe as it is now;
the others were measured with the factory the probe had before, which only started the
server (the Worker with its image 13,524 B smaller with it):

| Compiled as | Module | Compile (wall, max RSS) | What it does |
|---|---|---|---|
| a Worker: `--no-wasi --host-output --optimize=closed --emit-worker-entry` | 5,772,396 B / 1,984,281 | 159 s, 3.4 GB | under node 24 the four answers are the JDK's; the instance's first request takes 1,758 ms (the whole start-up runs in the module, the one the size rule keeps), the next ones 2-15 ms |
| the same with `-Drontolisp.startup-image=true` (the start-up run where it is compiled, 26) | 6,005,615 B / 2,163,885 | 203 s, 4.0 GB; the native compiler 248 s, 2.5 GB (the same code section; the data differs in the times the start-up's log lines hold) | the same answers; the first request 547-584 ms (load 3): the instance 21 ms, `_initialize` 150-172 ms, the request itself some 380 ms; the first `/hello/Spring` 22 ms |
| the same with `spring.mvc.servlet.load-on-startup=1` in `application.properties` | 6,016,583 B / 2,169,225 | 202 s, 3.9 GB | the `DispatcherServlet` is initialized in the image: the first request 454-490 ms (`_initialize` 150-169 ms, the request some 290 ms), the first `/hello/Spring` 81-98 ms |
| the Worker with its image, the module | 6,020,206 B / 2,170,523 | 237 s, 3.9 GB (beside the corpus and another compile) | the four answers are the JDK's, the 404 Spring Boot's own through the error page (an empty body with no Jackson). At load 4-5, the same module with the `DispatcherServlet` left to the first request (6,019,139 B) beside it: `GET /` first 430-442 ms against 507-526 (379-395 against 483-495 with a `Request` made before the timing), then `/hello/Spring` 80-82 ms against 19-21; `/hello/Spring` first 497-507 ms against 531-541; under `node --no-wasm-lazy-compilation` (the module compiled in 0.17 s ahead) `GET /` first 282 ms against 321. `/nope` 26-31 ms, a later `/` 2 ms |
| the same, no class of Spring Boot shadowed and no entry written by the probe (later the same day) | 6,040,047 B / 2,180,379 | 215 s, 3.9 GB (the corpus beside it) | the four answers are the JDK's; `GET /` first 404-447 ms at load 5.6 (`_initialize` 162-179 ms), `/hello/Spring` after it 82-84 ms, `/nope` 29-30 ms |
| `--component`, the module | 19,231,998 B / 4,228,787 | 239 s, 4.1 GB (beside the corpus and another compile) | under `wasmtime serve` the five answers are the JDK's (the transport's headers apart): `GET /` in 5.1 s, the start-up, then 27, 4, 28 (`/nope`) and 3 ms from the same instance |
| `--component`, the factory before, which started the server where it was made | 19,194,510 B / 4,220,266 | 222 s, 4.1 GB | the context is initialized (4.6 s), then every request is a 500 (stop 25) |
| `--component --optimize=closed` (what `size` emits there) | 12,578,428 B / 3,349,361 | 211 s, 4.9 GB | not run again since stop 25's first cause was fixed |
| the example's `mvn package`: the component | 19,725,878 B / 4,280,116 | 7:02 min, 6.0 GB for the whole build (the component by 3:36, load 4-6) | under `wasmtime serve` the nine answers are the JDK's (the transport's headers apart); the first in 3.3-3.8 s, the later ones 2-40 ms |
| the example's component at `optimize` `size` | 12,971,956 B / 3,403,470 | 3:58 min for the execution | the same answers; the first in 8.5-9.4 s, the later ones about twice as long: the example keeps the default |
| the example's Worker (`startupImage` `true`) | 6,128,790 B / 2,208,099 | 3:26 min of the 7:02 | the nine answers are the JDK's; `GET /` first 418-479 ms (`_initialize` 162-185 ms) at load 5, 0.42 s under `wrangler dev` 4.173; `/hello/Spring` after it 74-82 ms |
| the example's Worker under the size rule (no `startupImage`) | 5,869,710 B / 2,012,158, the one kept of the two (the other 6,128,802 B) | 3:46 min for the execution, 6.1 GB | the same answers; `GET /` first 1,692-1,774 ms (`_initialize` 1,636-1,710 ms) |
| a Preview 1 module | 17,786,158 B / 4,293,217; the example's 18,301,599 B / 4,354,660 | 192 s, 4.0 GB; 3:35 min, 4.1 GB | the example's under `wasmtime run`: the context is initialized (247 ms), the `DispatcherServlet` too, then the server's start fails with `an HttpServer needs a transport: compile with --component, for wasmtime serve, or with --native; a Preview 1 .wasm cannot listen` under Spring Boot's `Failed to start bean 'webServerStartStop'`; the last line is 13's `Thread.getThreadGroup() is not supported`, status 1 |
| the JVM, the example (27 fixed) | 42,156,170 B of classes in 38 files | 6:02-6:06 min, 7.1-9.0 GB | ready in 4.1-4.3 s; the nine answers are the JDK's (`java -jar`), `Date` apart |

For the measure of the Worker: `examples/java/rest-controller`'s, with no Spring Boot, is
3,235,690 B / 1,227,657 and answers its first request in 0.25 s (0.35 s with its start-up
left to the module); 184-192 ms with a `Request` made before the timing, against this
Worker's 379-395. Under `wrangler dev` 4.173 (local, load 3): 211-217 ms against 326-330.

Where the interpreter stopped, in the order met:

| # | What stopped it | State |
|---|---|---|
| 1, 2 | a private overload taken as a candidate; an inaccessible member type inherited | fixed (JLS 15.12.2.1, 8.5) |
| 3 | logback's `RollingCalendar`: `GregorianCalendar(TimeZone, Locale)` | open; the probe excludes logback (`spring-boot-starter-logging`) |
| 4, 9, 10, 14 | a class nested in one a JVM refuses to link: its code, its names, its annotations | fixed |
| 5 | a method reference through an expression, by the count of parameters | fixed (JLS 15.13.1) |
| 6 | Commons Logging's `Jdk14Logger` by its name | needs the entry (o27's item 2 for a program with no Spring Boot); the module's metadata holds it |
| 7, 8, 15 | `StackWalker`, `System.setProperty` / `clearProperty`, `System.console()` | made |
| 11 | `Class.forName("java.util.logging.LogManager")` | needs an entry, as on a native image (probe `ForNameProbe`); the module's metadata holds it |
| 12 | the interfaces a class's initialization initializes | fixed (JLS 12.4.1) |
| 13 | `Thread.getThreadGroup()` | open; on Boot's failure path alone (probe `Groups`) |
| 16 | `LogManager.readConfiguration(InputStream)` | made (`.kb/java-frontend.md`, "A configuration read"; probes `ReadConfig` to `ReadConfig7`, `ReadConfigNi`): Spring Boot's `logging.properties` is read, its formatter by the module's metadata entry |
| 17 | a class of `java.lang.reflect` metadata names | fixed |
| 18, 20 | `getClass()` of a lambda (`SpringApplication.applyInitializers`; a lambda bean read as an `Object`) | fixed: `.kb/java-frontend.md`, "A class as a value" |
| 19 | `Class.getProtectionDomain()` (`ApplicationHome.findSource`, which catches `Exception`, not the refusal's `NoSuchMethodError`) | made: one domain of no code source for every class (`.kb/java-frontend.md`, "Resources"; probe `Domain`) |
| 21 | the proxy of an annotation interface (`ConfigurationProperties`, `RequestMapping`, `PathVariable`, `RequestParam`, `ExceptionHandler`) | fixed: no entry (`.kb/java-frontend.md`, "Proxies") |
| 22, 23, 24 | the members and the generic types of a class the program does not keep: `getMethods()` of an interface above `Class` (`ReflectionUtils.findMethod`), the generic interfaces of a `LinkedHashMap.values()`'s class, a computed name looked up in `NullBean` | fixed: such a class answers as a type no metadata registers does in an image (`.kb/java-frontend.md`, "Reflection from reachability metadata") |
| 25 | a component (threads taking turns): `a thread waiting inside a method the run time calls` once the context is initialized | two causes. Fixed: a lambda naming a class had lost what the lowering knew of it, so the generator of a bean's instance supplier was a lambda the run time calls (`.kb/java-frontend.md`, "Threads", the trap). Avoided: the next refusal was under `BeanInstanceSupplier.instantiate` -> `Method.invoke` of a `@Bean` method, which takes a turn once the server's thread can go on -- a reflective call awaits nothing (o32); the module's server starts last, after the beans are made, and the component answers |
| 26 | the Worker's start-up was not run where it is compiled: Spring Boot registers a shutdown hook (the entry form is `%java-thread-ending`), asks 74 times whether a file is there (`application.yaml`, `.yml`, `.xml`, `.properties` under each configuration location) and 17 times for the working directory, and resolving a `java.net.URI` kept `*default-pathname-defaults*` through a variable of `uri.lisp` named as a prelude function | fixed: `.kb/startup-image.md`, "The run" (the ending entry, the two answers of a `--no-wasi` module, the trap of the name) |
| 27 | the JVM: `method _top$21: method code exceeds the JVM's 65535-byte limit: 78214`, the form `(SETQ %class-objects (VECTOR ..))` of the program's class objects (5,596 of the probe, 5,686 of the example; some 14 B an element) | fixed: a `vector` call that fits no method is its elements' stores (`.kb/jvm-method-size-limits.md`). The probe's vector of `%classes-by-tag`, 4,088 elements and 57,064 B, fits a method alone and has a chunk of its own (the example's largest chunk is 58,352 B); past the limit it is stored the same way |

Next, in this order (each measured first):

1. The four backends in a test. The interpreter, the JVM, the component and the Worker
   answer alike by hand (2026-12-13); the plugin's test runs the JDK, the component and
   the Worker's build. The example as an entry of `java-http-server-spec.yaml`
   (`FetchSpecE2eTest#javaHttpServer`, the four at once): `ExampleProject` reads a pom with
   no parent, and the example's is `spring-boot-starter-parent`, whose dependency
   management gives the versions; the harness's AOT step is the plugin's goal, and this
   application needs Spring Boot's (`SpringApplicationAotProcessor`, the artefacts' "How it
   was run", step 2). The JVM's compile is 6 min and 7-9 GB, its classes 42 MB.
2. The Worker's first fetch: 418-479 ms (2026-12-13, node 24, load 5, a `Request` made
   before the timing) against the 184-192 ms of a Spring Worker with no Spring Boot. Its
   parts: the instance 18-23 ms; `_initialize` 162-185 ms, the image's own work (65,840
   objects, 667 KB, counted before the servlets were loaded in it); the request 230-270
   ms, of which 141 ms and more is the engine compiling 3,761 functions at their first
   call -- 93 ms of it the two functions of `%class-members`, which o33 takes. With the
   module compiled ahead (`node --no-wasm-lazy-compilation`, 0.17 s on the engine's
   threads) the first fetch was 282 ms. After o33: `_initialize` by function
   (`profile.mjs` of the artefacts shows `%startup-next`, `%startup-make-all`,
   `FUNC_IDX_REF` and the rational arithmetic of the image's numbers first), the garbage
   collector's 50 ms. The component's start under `wasmtime serve` is 3.2 s, and 8.3 s at
   `optimize` `size`: which of that level's trades costs it has not been measured.
3. The build. `mvn package` takes 7:02 min for the two modules, each `wasm` execution
   lowering the whole program again (3:32 and 3:26); an application's edit costs both.
   Each execution prints 100 of the 549 statements of Spring's that throw where they run,
   745 lines (o37). `Thread.getThreadGroup()` (13) is the last line of every start that
   fails (o36).
4. What is left of step 2 (above): the server's stop in two steps -- stop accepting and
   wait, then destroy -- for Spring Boot's graceful shutdown and for a start after a stop;
   the module's size (the tables over the members of `Ssl`, `Http2` and `Compression` the
   refusals reach: measure each refusal's cost before keeping it; the Worker's 100 KB of
   ASM and 37 KB of CGLIB function bodies, which generate no class in it: o28 has the
   numbers).
5. The exclusions: Jackson (o34) and a starter that carries them (o35, with the decisions
   that are the user's); until then no handler answers an object as JSON and the error
   page's body is empty.
6. The Worker's deploy, which waits for the user, and a row of the size report
   (`size-report/measure.sh` compiles a Worker from its sources and flags; this one needs
   the AOT processing first).

Filed beside this item: o31, a report of what reflection answered of a class nothing
registers (the refusal naming the class is gone with 22-24). o32, a method
invoked reflectively that waits where threads take turns (25's second cause, which every
handler method of a Spring MVC server on a Preview 1 module or a component can meet).
o33, the member tables of every class compiled by the first reflective call of a request
(93 ms of this Worker's first fetch). o34, Jackson on the compile paths. o35, a starter that
carries the pom's exclusions, and the logging decision. o36, thread groups, for Spring
Boot's report of a start that fails. o37, the hundreds of lines a Spring build prints of
library statements that throw where they run. o38, the build machine's directories in a
module: the sizes above are those with the libraries' jars in the home directory's
repository (the same sources with 37 of them elsewhere: the Worker +342 B).
