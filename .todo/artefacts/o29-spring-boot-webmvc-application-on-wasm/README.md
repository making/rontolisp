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
| `ReadConfig` | `LogManager.readConfiguration(InputStream)`: levels, the root's handlers, a handler's level, formatter, filter and encoding, a bad level, a handler class that is missing, a second read, `reset` | not made yet: Spring Boot's `JavaLoggingSystem` calls it |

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

## Where the Spring Boot probe stops (interpreter, AOT mode, 2026-12-13)

The probe: `spring-boot-starter-webmvc` 4.2.0 without Tomcat and without logback, a
`@SpringBootApplication` class with one `@RestController`, its `process-aot` output on the
source path, `SpringApplication.run`. It prints the banner and stops in
`SpringApplication.applyInitializers`: `getClass()` of a lambda
(`AotApplicationContextInitializer`'s), which the subset refuses. What stopped it before, in
order, is in the item's file.
