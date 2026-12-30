# Spring Boot tests under `rontolisp test`, on wasm too

Difficulty: High

An ordinary Spring Boot project -- `spring-boot-starter-webmvc-test`, `spring-boot-starter-restclient-test`, a
`@SpringBootTest(webEnvironment = RANDOM_PORT) @AutoConfigureRestTestClient` class with an `@Autowired RestTestClient`
field -- builds to a component with the plugin's `wasm` goal, and its test passes in surefire. The plugin's `test` goal
refuses it (Boot 4.2.1, 2026-12-30, interpreter):

```
spring-boot-test-4.2.1-sources.jar!/org/springframework/boot/test/context/SpringBootTest.java:64:1: the annotation
org.junit.jupiter.api.extension.ExtendWith on an annotation type is not supported by the experimental Java subset yet
```

The refusal is `JavaTests.check`; the one extension a run runs is AssertJ's `SoftAssertionsExtension`
(`.kb/java-frontend.md`, "Tests of a program"). Behind it: `SpringExtension` and the TestContext framework, the
application context of a test, a server and its client in one program.

## Goal

The sources of a common Spring Boot test, unchanged, run on the interpreter, the JVM, wasm (Preview 1) and the
component, with the JDK's results. Where a target cannot (no transport for a server, say), it is refused with a
message that says what to do.

## Plan

1. JUnit extensions by the program: `@ExtendWith` on an annotation type (composed annotations), then the callbacks
   `SpringExtension` implements. A general mechanism, not a case for Spring by name.
2. The TestContext framework from `spring-test`'s and `spring-boot-test`'s sources jars, the context built as the
   application's is (the AOT output; Spring's own test AOT, `process-test-aot`, is the first candidate).
3. A server and its client in one program: `RANDOM_PORT` and `RestTestClient` / `TestRestTemplate`. Measure what each
   backend can do before choosing (real sockets, or a request to the program's own port handed to its own server).
4. The common shapes: `webEnvironment = MOCK` with `MockMvc` / `MockMvcTester` / `RestTestClient`, `NONE`,
   `@WebMvcTest`, `@MockitoBean` (Mockito generates classes at run time: likely refused with its own message).
5. The plugin's `test` goal prepares what the run needs with no step the user has to know, or a step the message
   names. `<backends>` keeps `interpreter` as its default (user decision, 2026-12-30); the docs show how to choose
   `component`.
6. An example of its own with such a test, `doc/{en,ja}/java/testing.md` and `compiling/maven-plugin.md`.
