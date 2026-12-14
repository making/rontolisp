# Dependency injection with Spring: `spring-di/`

[`Application.java`](src/main/java/com/example/spring/Application.java) makes an
`AnnotationConfigApplicationContext` of [`AppConfig`](src/main/java/com/example/spring/AppConfig.java),
whose two `@Bean` methods make a `Greeter` and a `GreetingService`, the second taking the
first as its method's parameter, and asks the context for the service:

```
Hello, Spring!
```

rontolisp does not bundle Spring Framework: `spring-context` 7.1.0 and what it depends on (`spring-core`,
`spring-beans`, `spring-aop`, `spring-expression`, Commons Logging, Micrometer's observation
API) are compiled from their sources jars with the program, on every backend, as far as the
program reaches them. Spring reads `AppConfig` by reflection -- its annotations, the
attributes and defaults of Spring's annotation types, its methods and their parameters -- and
calls the `@Bean` methods by reflection, which the subset answers for the program's classes
and for a library's annotation types.

`@Configuration(proxyBeanMethods = false)`: Spring calls the `@Bean` methods as they are. With
the default, it would make a subclass of `AppConfig` with CGLIB, defining a class where the
program runs, which a compiled program cannot do: the statements doing it throw there.

Commons Logging, which Spring logs through, finds its `java.util.logging` logger by a class name
it holds, which a compiled program finds where reachability metadata declares it
([Commons Logging](../../../doc/en/java/logging.md#commons-logging)). Without it, the context
fails with `LogConfigurationException: No suitable Log implementation`. Spring and Commons
Logging also read files by names they compute where the program runs: those the
`native-image` agent traced a JDK run of this program reading (`META-INF/spring.factories`,
`spring.properties` ..), declared, so the module carries those and not every file of Spring's
jars (its XSDs, a DTD, a `pom.xml`), as `native-image` does
([Resources](../../../doc/en/java/index.md#resources)). Both are declared in Java, as Spring
declares its own: [`ApplicationRuntimeHints`](src/main/java/com/example/spring/ApplicationRuntimeHints.java),
a `RuntimeHintsRegistrar` that `src/main/resources/META-INF/spring/aot.factories` lists, whose
hints the plugin's `runtime-hints` goal writes as the reachability metadata the `wasm` goal
reads ([`runtime-hints`](../../../doc/en/compiling/maven-plugin.md#runtime-hints)).

It is a Maven project ([`examples/java/`](../README.md)):

```bash
cd examples/java/spring-di
mvn package               # target/spring-di.wasm and target/spring-di-component.wasm
wasmtime run target/spring-di.wasm
wasmtime run target/spring-di-component.wasm
mvn exec:exec             # JDK
```

From the repository's root, the metadata `mvn prepare-package` wrote and Spring's sources jars
are the source path:

```bash
(cd examples/java/spring-di && mvn prepare-package)   # target/spring-aot/main/resources
JAR=target/rontolisp-0.1.0-SNAPSHOT-exec.jar
LIBS="--java-source-path examples/java/spring-di/target/spring-aot/main/resources --java-source-dep org.springframework:spring-context:7.1.0"
APP=examples/java/spring-di/src/main/java/com/example/spring/Application.java
java -jar $JAR $LIBS $APP                                         # interpreter
java -jar $JAR $LIBS $APP -o /tmp/spring-di.jar && java -jar /tmp/spring-di.jar   # JVM
```

Every one of them prints the JDK's line on the standard output. The compilation warns, on the
standard error, of each statement of Spring the program reaches that names what the subset
lacks (`java.beans`, Kotlin, Reactor, CGLIB's class definition ..): such a statement throws
where it runs, and none of them runs here
([Using a third-party library](../../../doc/en/java/index.md#using-a-third-party-library)).
`spring-di.wasm` is about 4.4 MB, what the program reaches of Spring, and takes a minute or so
to compile.
