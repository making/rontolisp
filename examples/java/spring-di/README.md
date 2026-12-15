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
program runs, which a compiled program cannot do: the statements doing it throw there. A program
that starts from what Spring's AOT engine generated has that subclass as class files written
where it was built, which are compiled with it
([Component scanning through Spring's AOT engine](../../../doc/en/java/spring-mvc.md#component-scanning-through-springs-aot-engine)).

Commons Logging, which Spring logs through, finds its `java.util.logging` logger by a class name
it holds, which a compiled program finds where reachability metadata declares it:
[`reachability-metadata.json`](src/main/resources/META-INF/native-image/com.example/spring-di/reachability-metadata.json)
([Commons Logging](../../../doc/en/java/logging.md#commons-logging)). Without it, the context
fails with `LogConfigurationException: No suitable Log implementation`. Spring and Commons
Logging also read files by names they compute where the program runs; the metadata's
`resources` section names the ones the `native-image` agent traced a JDK run of this program
reading (`META-INF/spring.factories`, `spring.properties` ..), so the module carries those and
not every file of Spring's jars (its XSDs, a DTD, a `pom.xml`), as `native-image` does
([Resources](../../../doc/en/java/index.md#resources)).

It is a Maven project ([`examples/java/`](../README.md)):

```bash
cd examples/java/spring-di
mvn package               # target/spring-di.wasm and target/spring-di-component.wasm
wasmtime run target/spring-di.wasm
wasmtime run target/spring-di-component.wasm
mvn exec:exec             # JDK
```

From the repository's root, the resources and Spring's sources jars are the source path:

```bash
JAR=target/rontolisp-0.1.0-SNAPSHOT-exec.jar
LIBS="--java-source-path examples/java/spring-di/src/main/resources --java-source-dep org.springframework:spring-context:7.1.0"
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
