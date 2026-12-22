# A Spring Boot WebMvc application: what the probes asked

Nothing here was read off a JDK's or GraalVM's sources. Each behaviour is the Java Language
Specification's (Java SE 25: 8.5, 12.4.1, 12.4.2, 15.12.2.1, 15.13.1, 15.27.4), the API
specification's (`StackWalker`, `System`, `Console`, `Class`, `LogManager`, `ThreadGroup`) or
what the probes under `probes/` printed on JDK 25.0.5.1 and Oracle GraalVM `native-image`
25.0.5.1 (2026-12-13). `probes/outputs/jdk/<name>.out` is `javac` then
`java -XX:-ShowCodeDetailsInExceptionMessages <name>`, its `.err` without the frames of the
JDK's own classes; `probes/outputs/native-image/<name>.out` the image built with no metadata
but what the probe's directory holds.

| Probe | Asks | Decided |
| --- | --- | --- |
| `Refs`, `Refs2` | which of two overloads a method reference through an expression, a type or `super` picks, by the count of parameters the named method takes | JLS 15.13.1 |
| `members` (`app/Main.java`, `lib/Shapes.java`) | a simple name where the class above declares a member type the class cannot reach (private, package access from another package, protected); a call where a private overload of the class above would fit better | JLS 8.5, 15.12.2.1 |
| `unlinked` (`app`, `lib`, `provided`) | a class nested in one a JVM refuses to link (a `catch` of a class missing where the program runs): its own code, its annotation naming the class around, a static import through it, and what touches the class around | the nested class runs; the class around throws `NoClassDefFoundError` |
| `InitDefault`, `InitDefault2` | which interfaces a class's initialization initializes, in which order; what a lambda, a method reference, an anonymous class, an enum, a record, a proxy, a static method and a static field of a class with no initializer initialize | JLS 12.4.1, 12.4.2 |
| `Alias` | the error of a later use of a class with no initializer once the initialization above it failed; a static field of such a class | a JDK names the class used; the subset the class above (`deviations.md`) |
| `Props` | `System.setProperty`, `clearProperty` and the reads after them (`getProperty`, `Boolean.getBoolean`, `Integer.getInteger`, `Long.getLong`, the properties object), the refusals of a null or empty key and a null value | the API specification's exceptions with JDK 25's words |
| `Walk3`, `Walk4` | a `StackWalker`'s frames in `main`, in a static initializer, on another thread; the options; a frame's answers with and without `RETAIN_CLASS_REFERENCE` and with `DROP_METHOD_INFO`; a stream kept past its walk | one frame, the launched `main` (`deviations.md`) |
| `NoConsole` | `System.console()` with no terminal on the input | `null` |
| `Asks` (with `META-INF`) | lookups by name on `Class` and `Method` where reachability metadata names the types | a registered type answers; a name nobody declares is `NoSuchMethodException` |
| `Groups` | `Thread.getThreadGroup()`, a group's name, parent, maximum priority and text, a thread made in a group, the uncaught exception of a thread | not made yet: Spring Boot's failure path asks `getThreadGroup()` |
| `ReadConfig` | `LogManager.readConfiguration(InputStream)`: levels, the root's handlers, a handler's level, formatter, filter and encoding, a bad level, a handler class that is missing, a second read, `reset` | made as asked here and below (Spring Boot's `JavaLoggingSystem` calls it): the rules are in `.kb/java-frontend.md`, "java.util.logging" |
| `ReadConfig2` | a logger there when the configuration is read (its `handlers`, `useParentHandlers`); a class under `ConsoleHandler` and under `StreamHandler` (whose name its properties are under); when the root's handlers are made; a value that is no level, a class of another kind, an empty value | an existing logger takes its level alone; a handler reads under its own class's name; the root's handlers are made where first asked for |
| `ReadConfig3` | when a logger's own handlers are made; the words `useParentHandlers` takes; `new StreamHandler(out, formatter)`; a class listed twice; a stream that is no properties file | where the logger is added; `false` in any case and `0`; level and encoding and not the formatter; made twice; an `IOException` of the `IllegalArgumentException`'s message |
| `ReadConfig4` | which properties the manager gives a handler of a list whose class reads none | `<class>.level` alone |
| `ReadConfig5` | spaces around a handler's own properties; which classes are instantiated where they are of another kind; a class that is not public; a constructor that throws; whether the stream is closed | level and encoding are trimmed, a class's name is not; instantiated, then refused; `IllegalAccessException`; the constructor's own exception; not closed |
| `ReadConfig6` | what a read that fails leaves; a logger of a class of the program added with a level of its own; a listed handler's level with a space after it; the separators of a list; the order the bad levels are told in | the properties read so far and no handler; its own level stays; `Can't set level for`; commas and whitespace, not `;`; the order of `Properties.propertyNames()` |
| `ReadConfig7` | what a read failing at a later line leaves of the lines before it; a class with no constructor of no parameter; an abstract class | those lines; `InstantiationException` of the name, caused by `NoSuchMethodException`; `InstantiationException` |
| `ReadConfigNi` (`native-image/readconfig`) | the classes a configuration names, in an image: unregistered, registered with its constructor, registered without it; as a handler of a list and as a handler's formatter | below |
| `LamMembers` | of a lambda's class: its names read under the interface and as an `Object`, the lambda's text, the members the class lists, its package, loader, `isSynthetic()` and array type | one class for the lambdas of an interface, named `<interface>$$Lambda`, of the program's loader, its array type what an array of the interface is; its members refused where a JDK lists the lambda's method, a constructor and `Object`'s public methods (`deviations.md`) |
| `Listing` (`native-image/listing`) | the six member lists of `Class`, the interfaces above it, `Object`, `String` and a class and an interface of the program; a method searched as a framework searches one, through the declared methods and the interfaces' public ones | a class whose members the program does not keep declares none, as an image lists none of a type no metadata registers |
| `Unkept` (`native-image/unkept`) | of the class of a map's `values()` and `keySet()`, of `List.of(..)`, of an unmodifiable list, of `ArrayList`, of a generic class and a record of the program: generic superclass, interfaces and type parameters, annotations, member classes, record components | member classes: none of an unregistered type; record components stay refused; generic types: see below |
| `AnnoProxy`, `AnnoProxy2` (`native-image/annoproxy`) | `Proxy.newProxyInstance` of a list the program computes of one annotation interface, by where an annotation of it is written; of an interface that is no annotation; of two interfaces | the list of an annotation interface a file writes has a proxy class with no entry; any other computed list needs one (below) |
| `Inherited` (`native-image/inherited`, a library `held/`) | the public members of a class no metadata names under a class or an interface that is named: the lists, and lookups by a computed name | the public methods of the classes above that answer theirs, the public fields of the classes and interfaces above (`deviations.md`) |

## `native-image` (probes under `probes/native-image`)

- `ForNameProbe`: `Class.forName` of a computed name answers only a class the image holds or
  metadata names: `java.util.logging.LogManager`, `java.sql.Driver` and the probe's own
  unused nested class are `ClassNotFoundException` with no metadata, where a JDK loads them.
  So a library asking for `java.util.logging.LogManager` by name (Spring Boot's
  `JavaLoggingSystem.Factory`) needs an entry, as on a native image.
- `MemberQuery`: `getMethod` / `getDeclaredMethod` by a computed name on a class of the JDK
  no metadata names is `NoSuchMethodException` (`Duration.isPositive`,
  `SortedSet.getFirst`, `String.isBlank`) or the method (`Console.charset`,
  `Reader.readAllLines`, `Reader.of`), which of the two being the image's own registrations:
  never a failure of another kind. The subset answers such a lookup as a JDK does where
  metadata names the type (an entry of the type alone), and refuses it with no entry
  (`deviations.md`).
- `LambdaClass`: a lambda's class is `<class>$$Lambda..`, synthetic and `final`, under
  `Object`, its interfaces the lambda's interface (and `Serializable` where asked), the
  generic interfaces the same raw classes; no enclosing or declaring class; it declares no
  method, field or constructor with no metadata (a JDK lists one method and one
  constructor), and `getMethods()` answers `Object`'s nine. A type argument is found through
  the interface above (`Aot<C> extends Initializer<C>`), not through the lambda's class.
- `Domain`: `Class.getProtectionDomain()` of a class of the program, a nested one, `String`,
  an array type, `int` and a lambda's class is never null and the same object each time;
  on a JDK the program's classes share a domain whose code source is their directory, and a
  class of the JDK has a domain of no code source; in an image every class's code source
  is the executable. The subset: one domain for every class, of no code source, no class
  loader and no principal (`deviations.md`); `CodeSource` is the type alone.
- `ReadConfigNi`: a handler class nothing registers is `Can't load log handler` with a
  `ClassNotFoundException`; a formatter class nothing registers leaves the handler its
  default, silently; a class registered with its constructor is made; one registered
  without it is the image's `MissingReflectionRegistrationError`, uncaught.
  `java.util.logging.ConsoleHandler` and `SimpleFormatter` are made by their names with no
  entry. The subset does the same but for the last error: a class registered without its
  constructor is a handler told as one that cannot be made, a formatter left the default.
- `LambdaClass2` (`lam/`): the same of a lambda in a package, a method reference, a capturing
  lambda and casts to an intersection, on both. The name holds `$$Lambda` and a `/`, the
  simple name is the name after the package, there is no canonical name, the modifiers are
  4112 and `isSynthetic()` holds; no member class, no component, no enum constant, no proxy
  class; the lambda's text is the class's name, `@` and its hash in hexadecimal. Two lambdas
  of one expression have one class, two expressions two; the class is not found by its name.
  A JDK's class carries no annotation and declares the lambda's method, a constructor and a
  field for what it captures; the image's carries one annotation of its own (its name left
  out of the kept output) and declares nothing. The subset's class: one for the lambdas of
  an interface, with what both agree on and no annotation.

- `AnnoProxy`, `AnnoProxy2`: with no metadata, a JDK makes every proxy asked. The image
  makes the proxy of a computed list of ONE annotation interface of runtime retention where
  an annotation of it is on a class the image holds (one whose annotations nothing reads,
  an interface it implements and the class above it too), on an annotation interface, in
  an element of such an annotation, or is the JDK's own (`Retention`, `Deprecated`,
  `FunctionalInterface`), and where a member looked up by constants carries it (the method,
  its parameter, a field). It throws `MissingReflectionRegistrationError` for an annotation
  interface nothing carries, one only a class nothing names carries, one of class-file
  retention, one only members nothing reflects over carry (a method called or not, its
  parameter, a field, a constructor, a nested class nothing names, an interface's abstract
  method, a record component, an enum constant, a use of a type), for an interface that is
  no annotation, and for a list of two interfaces, annotation interfaces or not.
  `Proxy.isProxyClass` of an annotation's class holds on both. The subset: the list of an
  annotation interface of runtime retention whose class object the program has and that
  some file of the program writes has a proxy class, where the program gives
  `newProxyInstance` or `getProxyClass` a list it computes; it does not ask which element
  carries it, so it makes some an image refuses, and refuses of those an image makes only
  the JDK's own where no file of the program writes one.
- `Listing`: with no metadata `getDeclaredMethods`, `getDeclaredFields`,
  `getDeclaredConstructors`, `getFields` and `getConstructors` of every type asked are
  empty (`outputs/native-image/Listing.none.out`; `Object` alone answers, registered by the
  image itself), `getMethods` of a class is `Object`'s public methods but those it overrides,
  of an interface empty; nothing throws. An entry of the type alone
  (`{"type": "java.lang.Class"}`, `Listing.out`) makes that type's lists answer. So a
  framework's search by a computed name ends in "not found", not in an error.
- `Unkept`: the generic superclass, the generic interfaces, the type parameters and the
  annotations are answered for every type with no metadata, a JDK's own nested classes among
  them (their names left out of the kept outputs); `getDeclaredClasses` is empty of an
  unregistered type (`ArrayList`: 4 on a JDK, 0 in the image; 4 once registered) and
  `getRecordComponents` of an unregistered record fails with an error of the image's own.
  The subset: a class of its own under a JDK's package that is no public class of the JDK's
  has no signature to read, so it answers the classes `getSuperclass` and `getInterfaces`
  do and no type parameter; `getDeclaredClasses` is empty; `getRecordComponents` stays
  refused.
- `Inherited`: of `Under extends Kept implements Face` and `Alone implements Face` with
  `held.Kept` registered (`Inherited.out`) and with `held.Face` too
  (`Inherited.interface.out`). An unregistered class declares none and has the public
  methods of the registered classes above it and `Object`'s, without those it overrides
  (`Under.toString`, `Alone.hashCode`: not listed, `NoSuchMethodException` by name), the
  default method of a registered interface (`Face.face`; of an unregistered interface
  not), and the public fields of the registered classes above. The subset answers the same
  but two things, both measured against a walk that does as the image (`java-frontend.md`
  has the sizes): a method the class overrides is the class above's (its call runs the
  override), and `getMethods` and a lookup of a method with parameters leave out the
  interfaces' methods.

## The Spring Boot probe

`boot-probe/`: `spring-boot-starter-webmvc` 4.2.0 without Tomcat, logback, Jackson and
SnakeYAML, the repository's `servlet-httpserver-spring-boot` for the web server, and a
`@SpringBootApplication` class with one `@RestController`. It has no metadata of its own
since 2026-12-13 (five `proxy` entries of annotation interfaces until then; the Worker's
size with and without them is in `.kb/java-frontend.md`, "Proxies"). Until the module was made the probe carried a
factory of its own, which only started the server where it was made: the numbers below
that say so were measured with it.

How it was run (2026-12-13; nothing is installed into the shared local repository:
`-Dmaven.repo.local=<scratch>` with `-Dmaven.repo.local.tail=$HOME/.m2/repository`):

1. `servlet-httpserver` and `servlet-httpserver-spring-boot` installed into the scratch
   repository; `mvn compile` and `dependency:build-classpath` twice, the second with
   `-Dclassifier=sources`: the class path of the JDK's run and the sources jars.
2. Spring Boot's AOT processor on the JDK:
   `java -cp target/classes:<class path> org.springframework.boot.SpringApplicationAotProcessor
   com.example.HelloApplication <out>/sources <out>/resources <out>/classes com.example hello-boot`
   (1.9 s, 505 MB; what `spring-boot-maven-plugin`'s `process-aot` runs: 50 sources, 373
   reflection entries, 28 resource entries), then `javac` of `<out>/sources` for the JDK's
   run in AOT mode (`-Dspring.aot.enabled=true`).
3. The interpreter: `HelloApplication.java` with `--java-parameters` and a source path of
   the probe's resources, `<out>/sources`, `<out>/resources`, the trees of `servlet-httpserver`
   and of the module (its sources and its resources, for the metadata) and the sources jars.
   No class of Spring Boot is shadowed since 2026-12-13 (until then a directory ahead of
   them replaced one line each of `JavaLoggingSystem.loadConfiguration`, which gives the
   log manager Spring Boot's `logging.properties` to read, and of
   `ApplicationHome.findSource`, which asks the main class's protection domain).
4. `SERVER_PORT` a free port; ready at the log's `Started `; then `GET /`,
   `/hello/Spring`, `/hello/Spring?greeting=Hi`, `/nope`.

The interpreter's four answers are the JDK's in AOT mode: status, headers but `Date`, body.
The 404 is Spring Boot's own on both, through the error page the factory registers: an
empty body, since without Jackson nothing writes the error controller's map (with the
factory the probe had before, `servlet-httpserver`'s page). Where it stopped before, in
order, is in the item's file.

The compile paths (2026-12-13), with the source path of step 3 and `--java-parameters`,
each timed with `/usr/bin/time` and the module deflated with `gzip -9 -n`:

- the Worker: `--no-wasi --host-output --optimize=closed --emit-worker-entry -o worker.wasm`,
  with `-Drontolisp.startup-image.debug=true` for what came of the start-up. Asked under
  node 24 by `boot-probe/first-request.mjs`, which compiles `worker.wasm`, hands the module
  to the `worker` function the generated `worker.js` exports and calls its `fetch` with one
  `Request` a path, timing each: `GET /` 200 `Hello World!` in 1,758 ms, `/hello/Spring`
  15 ms, `/hello/Spring?greeting=Hi` 3 ms, `/nope` 404 7 ms, `/` again 2 ms. Status and
  body are the JDK's. With `-Drontolisp.startup-image=true` the module is the one whose
  start-up ran where it was compiled (the larger one, which the size rule does not keep):
  `GET /` in 547-584 ms over five runs, of which the script tells the instance's creation
  (21 ms) and its `_initialize` (150-172 ms) by wrapping `WebAssembly.Instance`; with
  `spring.mvc.servlet.load-on-startup=1` added to the probe's `application.properties`,
  454-490 ms and the first `/hello/Spring` 81-98 ms against 22;
- the same Worker with the module (and `-Drontolisp.startup-image=true`): 6,020,206 B,
  2,170,523 with `gzip -9`, every servlet loaded in the image. Beside the module built
  when the factory left the `DispatcherServlet` to the first request (6,019,139 B), at
  load 5: `GET /` first in 430-442 ms against 507-526, `/hello/Spring` after it in 80-82
  ms against 19-21, `/hello/Spring` first in 497-507 ms against 531-541; with
  `node --no-wasm-lazy-compilation`, `GET /` first in 282 ms against 321. `/nope` takes
  26-31 ms (the error page's dispatch) against 7. Those times hold the 35-45 ms node takes
  to load its fetch classes at the first `Request`: `first-request.mjs` now makes one
  before it times anything (`GET /` first in 379-395 ms; `rest-controller`'s Worker 184-192).
  What the first fetch is made of: `node --trace-wasm-compilation-times` prints each
  function the engine compiles at its first call (3,761 of them, 141 ms and more, the two
  functions of `%class-members` 93 ms), and `profile.mjs DIR OUT [PATH...]` writes V8's
  sampling profile of the fetches, which `profile-report.py OUT LISTING` sums by function,
  apart for `_initialize`, naming each wasm function by the listing a compile with
  `-Drontolisp.wasm.debug-func-sizes=true` prints;
  since 2026-12-22 `first-request.mjs` also says each phase's CPU, this thread's and the
  process's, and `compare.sh N OUT LABEL=DIR...` runs several Workers in turn and prints
  each one's min-median-max (`summary.py`); `trace-report.py TRACE LISTING` sums the
  functions the engine compiled by phase, `profile-tree.py PROFILE LISTING ROOT` prints a
  profile's call tree below one function and `profile-callers.py` who calls one; a build
  log holds the listings of several compiles interleaved, so `listing.py LOG WASM OUT`
  takes each function's line by its index and its body's size (`wasm-info.py`);
  `Recompile.java` repeats one execution of the plugin's `wasm` goal from the status file
  it left, with the compiler of another class path (the bytes the plugin writes);
  `lz4-stats.py WASM` counts the packed data's sequences; `serve-first-request.sh` times a
  component's requests under `wasmtime serve` with the server's CPU;
- the component: `--component -o boot.component.wasm`; served with
  `wasmtime serve --addr 127.0.0.1:<free port> -S cli=y -W
  gc=y,exceptions=y,function-references=y`. With the module, 19,231,998 B (239 s, 4.1 GB),
  it answers the five requests as the JDK does: `GET /` in 5.1 s (the start-up), then 27,
  4, 28 (`/nope`) and 3 ms from the same instance. With the factory the probe had before,
  every request was a 500: a bean made by a reflective call of its factory method took a
  turn once the server's thread could go on, and was refused (`a thread waiting inside a
  method the run time calls`; the frames named from a compile with
  `-Drontolisp.wasm.debug-func-sizes=true`, which prints each function's final index and
  name and changes no byte). The module's server starts once the context is refreshed;
- the JVM: `-o boot.jar`.

What each exclusion of the probe's pom is for (2026-12-13, the interpreter, steps 1 to 4
with one exclusion taken out of the pom at a time, the tree's compiler):

| Kept | What came |
|---|---|
| SnakeYAML (`org.yaml:snakeyaml`) | the four answers, nothing refused; with an `application.yaml` of `spring.main.banner-mode: "off"` beside it, `Application run failed`: `java.lang.NoSuchMethodError: new InputStreamReader(PushbackInputStream,CharsetDecoder) is not supported by the experimental Java subset yet` |
| Jackson (`spring-boot-starter-jackson`: `jackson-databind` 3.1.8) | no start: `tools/jackson/databind/ext/CoreXMLDeserializers.java:29:32: cannot find symbol: variable DatatypeFactory` (`javax.xml.datatype`) |
| logback (`spring-boot-starter-logging`: `logback-classic` 1.6.6) | no start: `ch/qos/logback/core/rolling/helper/RollingCalendar.java:61:32: cannot reference this before supertype constructor has been called` -- the line after `super(tz, locale)`, a constructor `GregorianCalendar` does not have here |
| Tomcat (`spring-boot-starter-tomcat`) | the AOT processing keeps the module's factory (its auto-configuration is sorted first) and Tomcat's customizers beside it; the start fails making `tomcatServletWebServerFactoryCustomizer`: `TomcatServletWebServerFactory cannot be read: org/apache/catalina/JmxEnabled.java:27:37: the class javax.management.MBeanRegistration is not supported` |

## The example's build (2026-12-13)

`examples/java/spring-boot-webmvc` copied out of the checkout, with rontolisp, the plugin,
`servlet-httpserver` and `servlet-httpserver-spring-boot` installed into a local repository
of the scratch directory (`-Dmaven.repo.local=<scratch>` with the shared one as its tail),
and `/usr/bin/time -v mvn package`. Load 4-6; sizes raw / `gzip -9`.

| Measured | What came |
|---|---|
| `mvn package`, both executions | 7:02 min, max RSS 6.0 GB: `process-aot` and the jar in 4 s, the component by 3:36, the Worker by 7:02 (the outputs' times) |
| the component, `wasmtime serve` (51.0.0) | 19,725,878 B / 4,280,116; nine requests answered with the JDK's statuses and bodies (the transport's headers apart: `transfer-encoding: chunked` for `Content-length`); the first in 3.33, 3.76 and 3.37 s over three runs (`Started Application in 3.184 seconds`), the later ones 2-40 ms |
| the component at `-Drontolisp.optimize=size` | 12,971,956 B / 3,403,470 (3:58 min for the execution alone); the first request in 9.36 and 8.51 s, the later ones 5-70 ms |
| the Worker (`startupImage` `true`) | 6,128,790 B / 2,208,099; under node 24.22.3 the nine answers are the JDK's; `GET /` first in 418-479 ms over five runs (the instance 18-23 ms, `_initialize` 162-185 ms), `/hello/Spring` after it 74-82 ms, `/nope` 29-33 ms, `/` again 2 ms |
| the Worker with no `startupImage` (`-Drontolisp.startup-image.debug=true`) | `the module is 6128802 B (2201377 deflated) with the start-up run here, 5869710 (2011888) with it left to the module: left to the module`; 3:46 min for the execution, max RSS 6.1 GB; 5,869,710 B / 2,012,158; `GET /` first in 1,692-1,774 ms (`_initialize` 1,636-1,710 ms), then 8, 4, 16 and 1 ms |
| `npx wrangler dev` (4.173.1, local, nothing deployed) on `examples/cloudflare-workers/spring-boot-webmvc` | `GET /` 200 in 0.42 s, then 8-59 ms; the banner and the log in the terminal, the log's lines under wrangler's mark for `console.error` |
| the JDK: `java -jar`, `mvn spring-boot:run`, the classes with `-Dspring.aot.enabled=true` | the same nine answers; `java -jar` logs in `java.util.logging`'s own two-line format, the other two in Spring Boot's |
| a second `mvn package`, nothing changed | by file times (before the change of `WasmProgram`): `process-aot` wrote its 50 sources and 69 of the 72 files of `target/classes` again, each as it was (`diff -r` against a copy of the first build), and the component was compiled again. By content: `is up to date` for both outputs |
| a `@Configuration` with a `@Bean` method and no `proxyBeanMethods = false` added (the interpreter) | `process-aot` writes `GreetingConfig$$SpringCGLIB$$0.class` and two fast classes as class files; the start fails: `Could not enhance configuration class [com.example.GreetingConfig]. Consider declaring @Configuration(proxyBeanMethods=false) ...`, caused by `CGLIB runtime enhancement not supported on native image. Make sure to enable Spring AOT processing to pre-generate 'com.example.GreetingConfig$$SpringCGLIB$$0' at build time.`; then `Exception in thread "main" java.lang.NoSuchMethodError: Thread.getThreadGroup() is not supported` (Spring Boot's `handleRunFailure`) |
| the warnings of one `wasm` execution | 100 statements of the libraries that throw where they run, each with the methods it is reached through, and `449 more statements of the libraries the program uses throw where they run`: 745 lines |
