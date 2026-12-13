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
mode answers them. It stands on what the next steps remove:

- the probe's own `ServletWebServerFactory` and auto-configuration (step 2);
- seven entries written by hand: `Jdk14Logger` (stop 6), `java.util.logging.LogManager` (11),
  the proxies of five annotation interfaces (21);
- two classes of Spring Boot shadowed by one line each: `JavaLoggingSystem` (16),
  `ApplicationHome` (19);
- logback, Jackson and SnakeYAML excluded in the pom (3).

On the compile paths (measured 2026-12-13 on the same probe, load 5-13; raw / gzip -9; the
commands in the artefacts' `README.md`):

| Compiled as | Module | Compile (wall, max RSS) | What it does |
|---|---|---|---|
| a Worker: `--no-wasi --host-output --optimize=closed --emit-worker-entry` | 5,772,396 B / 1,984,281 | 159 s, 3.4 GB | under node 24 the four answers are the JDK's; the instance's first request takes 1,758 ms (the whole start-up runs in the module, the one the size rule keeps), the next ones 2-15 ms |
| the same with `-Drontolisp.startup-image=true` (the start-up run where it is compiled, 26) | 6,005,615 B / 2,163,885 | 203 s, 4.0 GB; the native compiler 248 s, 2.5 GB (the same code section; the data differs in the times the start-up's log lines hold) | the same answers; the first request 547-584 ms (load 3): the instance 21 ms, `_initialize` 150-172 ms, the request itself some 380 ms; the first `/hello/Spring` 22 ms |
| the same with `spring.mvc.servlet.load-on-startup=1` in `application.properties` | 6,016,583 B / 2,169,225 | 202 s, 3.9 GB | the `DispatcherServlet` is initialized in the image: the first request 454-490 ms (`_initialize` 150-169 ms, the request some 290 ms), the first `/hello/Spring` 81-98 ms |
| `--component` | 19,194,510 B / 4,220,266 | 222 s, 4.1 GB | under `wasmtime serve` the context is initialized (4.6 s), then every request is a 500 (stop 25) |
| `--component`, the server begun where Spring Boot starts it (the artefacts' `two-phase-start.patch`) | 19,194,463 B | 229 s, 4.2 GB | the five answers are the JDK's (the transport's headers apart): `GET /` in 6.6 s, the start-up, then 44, 8, 4 and 3 ms from the same instance |
| `--component --optimize=closed` (what `size` emits there) | 12,578,428 B / 3,349,361 | 211 s, 4.9 GB | not run again since stop 25's first cause was fixed |
| a Preview 1 module | 17,786,158 B / 4,293,217 | 192 s, 4.0 GB | not run |
| the JVM | none | 249 s, 6.9 GB | the compile stops (27) |

For the measure of the Worker: `examples/java/rest-controller`'s, with no Spring Boot, is
3,235,690 B / 1,227,657 and answers its first request in 0.25 s (0.35 s with its start-up
left to the module).

Where the interpreter stopped, in the order met:

| # | What stopped it | State |
|---|---|---|
| 1, 2 | a private overload taken as a candidate; an inaccessible member type inherited | fixed (JLS 15.12.2.1, 8.5) |
| 3 | logback's `RollingCalendar`: `GregorianCalendar(TimeZone, Locale)` | open; the probe excludes logback (`spring-boot-starter-logging`) |
| 4, 9, 10, 14 | a class nested in one a JVM refuses to link: its code, its names, its annotations | fixed |
| 5 | a method reference through an expression, by the count of parameters | fixed (JLS 15.13.1) |
| 6 | Commons Logging's `Jdk14Logger` by its name | needs the entry (o27's item 2); the probe writes it |
| 7, 8, 15 | `StackWalker`, `System.setProperty` / `clearProperty`, `System.console()` | made |
| 11 | `Class.forName("java.util.logging.LogManager")` | needs an entry, as on a native image (probe `ForNameProbe`): the Boot module is to ship it; the probe writes it |
| 12 | the interfaces a class's initialization initializes | fixed (JLS 12.4.1) |
| 13 | `Thread.getThreadGroup()` | open; on Boot's failure path alone (probe `Groups`) |
| 16 | `LogManager.readConfiguration(InputStream)` | open (probe `ReadConfig`); the probe shadows `JavaLoggingSystem` |
| 17 | a class of `java.lang.reflect` metadata names | fixed |
| 18, 20 | `getClass()` of a lambda (`SpringApplication.applyInitializers`; a lambda bean read as an `Object`) | fixed: `.kb/java-frontend.md`, "A class as a value" |
| 19 | `Class.getProtectionDomain()` (`ApplicationHome.findSource`, which catches `Exception`, not the refusal's `NoSuchMethodError`) | open. Design: a `ProtectionDomain(CodeSource, PermissionCollection)` with `getCodeSource()`, a `CodeSource` with `getLocation()`, one domain of no code source for every class (a JDK's answer for a class of its own; a native image names its executable: probe `Domain`). Measure the Spring modules first: CGLIB's class definition asks the domain too. The probe shadows `ApplicationHome` |
| 21 | the proxy of an annotation interface (`ConfigurationProperties`, `RequestMapping`, `PathVariable`, `RequestParam`, `ExceptionHandler`) | open, o27's item 1; the probe writes the five entries |
| 22, 23, 24 | the members and the generic types of a class the program does not keep: `getMethods()` of an interface above `Class` (`ReflectionUtils.findMethod`), the generic interfaces of a `LinkedHashMap.values()`'s class, a computed name looked up in `NullBean` | fixed: such a class answers as a type no metadata registers does in an image (`.kb/java-frontend.md`, "Reflection from reachability metadata") |
| 25 | a component (threads taking turns): `a thread waiting inside a method the run time calls` once the context is initialized | two causes. Fixed: a lambda naming a class had lost what the lowering knew of it, so the generator of a bean's instance supplier was a lambda the run time calls (`.kb/java-frontend.md`, "Threads", the trap). Open: the next refusal is under `BeanInstanceSupplier.instantiate` -> `Method.invoke` of a `@Bean` method, which takes a turn once the server's thread can go on -- a reflective call awaits nothing (o32). The probe is past it where the server begins to serve in `WebServer.start()`, after the beans are made (step 2 below) |
| 26 | the Worker's start-up was not run where it is compiled: Spring Boot registers a shutdown hook (the entry form is `%java-thread-ending`), asks 74 times whether a file is there (`application.yaml`, `.yml`, `.xml`, `.properties` under each configuration location) and 17 times for the working directory, and resolving a `java.net.URI` kept `*default-pathname-defaults*` through a variable of `uri.lisp` named as a prelude function | fixed: `.kb/startup-image.md`, "The run" (the ending entry, the two answers of a `--no-wasi` module, the trap of the name) |
| 27 | the JVM: `method _top$21: method code exceeds the JVM's 65535-byte limit: 78214` | open. The form is `(SETQ %class-objects (VECTOR ..))` of the program's 5,596 class objects (some 14 B an element; found with `-Drontolisp.jvm.debug-method-sizes=true` and the forms of `--dump-ir`), and the vector of `%classes-by-tag`, 4,088 elements and 57,064 B, is near the limit. A target of one stack makes these objects where first asked and writes no such vector; a JVM's are the forms'. To cut: the two vectors written in slices where the lowering writes them (`JavaLowering.placed`), or the JVM backend filling a `vector` call of thousands of arguments slice by slice (`.kb/jvm-method-size-limits.md`: one call of thousands of small arguments is what no cut reaches) |

Next, in this order (each measured first):

1. The Worker's first request, 0.55 s with the start-up run where it is compiled against
   the 0.25 s of a Spring Worker with no Spring Boot. Its parts (2026-12-13, node 24, load
   10; `node --no-wasm-lazy-compilation` compiles the module before the instance is made,
   in 0.18-0.21 s on its own threads, and the first request then takes 0.33-0.39 s): the
   instance 0.02 s; `_initialize` 0.15 s either way, so the image's own work (65,840
   objects, 667 KB); the request 0.38 s, of which the engine's compilation of the
   functions first called is 0.19 s and the `DispatcherServlet`'s initialization 0.1 s.
   So, in this order: the servlets initialized where the server starts (step 2's factory
   may do so whatever `loadOnStartup` says -- the servlet specification leaves a negative
   value to the container -- so that the image holds it with no property of the user's);
   a profile by function of `_initialize`; the code a first request touches. Then the
   JVM's form (27).
2. The annotation proxies with no entry (21; o27's item 1 has the rule and the probe): the
   five entries go, and the four of `examples/java/rest-controller`.
3. Step 2: the factory and its auto-configuration as a module beside `servlet-httpserver`
   (`.kb/servlet-httpserver.md` for the placement), shipping the two entries of 6 and 11 in
   its own `META-INF/native-image`, with the error page (`ErrorPageRegistry`: a JDK with
   Tomcat answers `/nope` through `/error`, the probe with `servlet-httpserver`'s own page)
   and a graceful stop. A starter that excludes Tomcat itself would leave the user's pom
   one dependency. `ServletHttpServer` first gets a start in two steps -- the address
   bound and the application initialized, then serving -- which Spring Boot's `WebServer`
   asks for (`getWebServer` initializes the servlet context, `start()` serves) and the
   component needs (25): the artefacts' `two-phase-start.patch` is the measured sketch;
   the existing servers' modules must stay the bytes they are.
4. `LogManager.readConfiguration(InputStream)` (16) and `Class.getProtectionDomain()` (19),
   so that no class is shadowed; then logback (3) or the decision to leave
   `java.util.logging` as the documented logging system.
5. Step 3: the example and its Worker from `mvn package` (o30 is the same for the Spring
   examples; Spring Boot's own `process-aot` writes the layout the plugin's `wasm` goal
   reads), with the sizes, the time of `mvn package` and the first request under node 24.

Filed beside this item: o31, a report of what reflection answered of a class nothing
registers (the refusal naming the class is gone with 22-24). o32, a method
invoked reflectively that waits where threads take turns (25's second cause, which every
handler method of a Spring MVC server on a Preview 1 module or a component can meet).
