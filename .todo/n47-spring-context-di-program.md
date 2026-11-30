# A Spring DI program over spring-context 7.1.0

Difficulty: High

**Read `.kb/java-frontend-provenance.md` before writing anything.** Goal: an example,
examples/java/spring-di/ (not yet there), a standalone Maven project as the other library examples are
(`.kb/jvm-export.md`, "The Java examples that use a library are Maven projects": no parent,
its versions as properties, the snapshot repository, `exec:exec` for the JDK, a `native`
profile; README in the shape of `examples/java/yavi/README.md`, listed in
`examples/java/README.md`). Its only dependency is `org.springframework:spring-context:7.1.0`;
the program is `.todo/artefacts/n47-spring-context-di-program/probes/Main.java` (an
`AnnotationConfigApplicationContext`, two `@Bean` methods, one injected by parameter) moved to
`src/main/java`, split into files if that reads better. `mvn package` writes the wasm and the
component through the plugin's `wasm` goal (the project's dependencies' sources jars), and
the program prints JDK 25's `Hello, Spring!` on the interpreter, the JVM, the component and
`--native`, checked as the other examples are (`ExamplesE2eTest#withItsProject`,
`e2e/ExampleProject`; `.kb/running-backends.md`). Spring's sources are Apache-2.0 and may be
read; JDK behavior only from probes. The measurements below were taken with
`--java-source-dep` on the CLI, which resolves the same class path.

Measured (2026-12-01, 87c698a97; kit and numbers in the artefacts' README):

- As is: `error: ..OverridingClassLoader.java:91:6: cannot find symbol: method
  resolveClass(..)` in 5 s. `LogFactory.createFactory` calls `ClassLoader.loadClass`, which
  reaches every override, Spring's class loaders included. A missing member of a JDK class in
  a DEPENDENCY's statement is a hard error here, where a member the subset lists as not
  supported is a warning that throws where it runs (l86, `.kb/java-frontend.md`, "A library from
  the source path"): decide whether the same rule takes it.
- Without the shells the next stop is `AnnotationTypeMapping.java:1:1: the class
  java.beans.PropertyDescriptor is not supported`: a declaration, not a statement.
- With shells for the 188 missing JDK classes, the census: 236 refusals. n46 owns the language
  ones (~70). The rest: absent optional libraries in bodies (Kotlin, Reactor, RxJava, Mutiny,
  Groovy, Jakarta, CRaC: about 90, fine where they throw at run time), and JDK members:
  `Method.getDefaultValue` 7, `Class.isAnnotation` 6, `TypeNotPresentException` 6,
  `Class.getEnclosingClass` 3 / `getDeclaredClasses` 2 / `isSynthetic` / `isSealed` /
  `isMemberClass` / `getDeclaringClass`, `ClassLoader.registerAsParallelCapable` 3,
  `java.beans.ConstructorProperties`, `Integer.TYPE`, `new HashSet(int,float)`,
  `new ConcurrentHashMap(int,float,int)`, `Locale.getAvailableLocales`,
  `System.getProperties`, `new URL(URL,String)`, `new URI(..)` x2, module and jar members.
  76 shell members are named: `java.beans` (`PropertyDescriptor` 7, `PropertyEditor*`,
  `BeanInfo`, `Introspector`'s family), `java.lang.reflect.Proxy` 4 / `InvocationHandler` /
  `UndeclaredThrowableException`, `JarURLConnection`, `URLClassLoader`, `HttpURLConnection`,
  `ZipFile`, `HexFormat`, `javax.naming`, `javax.lang.model` enums.
- `census.go` (what is left lowered, refused statements dropped) RUNS on the interpreter and
  stops at `LogConfigurationException: No suitable Log implementation`: commons-logging's
  discovery, which works for a program without Spring (`.kb/java-frontend.md`, Commons Logging),
  so something on Spring's side (a class loader override reached by `loadClass`, a dropped
  statement) changes it. First thing to read.
- The census itself stops at `library/java/nio/charset/Charset.java:1:1: cannot find symbol:
  class kotlin.reflect.KFunction` unless `describedAbsent` stops rethrowing under it; fix that
  first (outside the census the method's reflection throws where it runs, as designed).

After n46 (2026-12-01, 96603ce28): the census is 185 refusals; n46's lines are gone. New ones
are behind them: library members on the cglib path (`Integer.TYPE` ..), and `JarFile cannot be
converted to JarFile` / an `Enumeration<..>` from the shells (StubGen's `JarFile` lacks
`Runtime.Version`; a shell artefact, not a frontend error).

Plan: n46 is done. Then, in the order the program meets them, the census and a run after each
part: the census defect, the commons-logging stop, the hard errors of the plain run (the
declarations naming `java.beans`; then what the subset lacks in the statements the program's
path executes), `java.beans` property introspection as far as `BeanUtils` /
`BeanWrapperImpl` reach on this path (probes), then the JDK members above that the path runs.
`Proxy` and CGLIB are off this path (`proxyBeanMethods = false`, no AOP): note where they
throw, do not make them here. Record sizes and compile times in `.kb/java-frontend.md` beside
pgjdbc's. The example's E2E once it prints the line on the four; docs (`doc/en/java/index.md` and ja)
link it.
Partial progress is expected: rewrite this file with what is left.
