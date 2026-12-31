# Spring Boot tests: `spring-boot-test/`

A Spring Boot 4.2.0 application as Spring Initializr writes one, on the dependencies of
[`spring-boot-webmvc`](../spring-boot-webmvc/README.md), with the tests such an application
has. `mvn test` runs them twice: on a JDK, with surefire, and as the program rontolisp
compiles.

| Test | What it asks |
| --- | --- |
| [`ApplicationTests`](src/test/java/com/example/ApplicationTests.java) | The application on a random port (`@SpringBootTest(webEnvironment = RANDOM_PORT)`), over HTTP with `RestTestClient` |
| [`GreetingControllerTests`](src/test/java/com/example/GreetingControllerTests.java) | The controller alone (`@WebMvcTest`), with `MockMvc` and `jsonPath` |

```bash
cd examples/java/spring-boot-test
mvn test                                     # surefire, then rontolisp's interpreter
mvn test -Drontolisp.backends=component      # surefire, then a component under wasmtime
mvn package                                  # also target/spring-boot-test.wasm
```

Nothing in the tests or in the pom is written for the second run but the plugin's `test` goal.
It first has Spring's AOT engine generate the tests' application contexts, as a native image's
tests have them, under `target/rontolisp/test/spring-aot`.

By the rontolisp native binary, which the goal uses where it can
([Tests](../../../doc/en/compiling/maven-plugin.md#tests)), the interpreter takes about two
minutes. A component takes about three minutes and 3 GB of memory to compile, and half a minute
to run: what a build server checks before a release, rather than what a developer runs at each
change. A JVM takes 4 GB, and up to twice the time on a machine of few processors.

On WebAssembly the server of `ApplicationTests` is asked inside the module, which has no port
to listen on ([On the four backends](../../../doc/en/java/testing.md#on-the-four-backends)).
What other Spring tests run, and which do not, is in
[Spring Boot tests](../../../doc/en/java/testing.md#spring-boot-tests).
