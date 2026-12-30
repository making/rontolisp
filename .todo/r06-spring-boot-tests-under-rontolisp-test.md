# Spring Boot tests under `rontolisp test`: what is left

Difficulty: Medium

The sources of a common Spring Boot test run unchanged on the four backends (2026-12-31): extensions of the program,
the contexts by Spring's AOT engine, a server asked inside a module, the plugin's `test` goal running the engine
itself. How, the shapes that pass and the numbers are in `.kb/java-frontend.md` ("Extensions", "Spring's tests in a
run") and `doc/en/java/testing.md` ("Spring Boot tests"); the example is `examples/java/spring-boot-test`.

## Plan

1. **Runs still to be made.** The example passes `mvn test` on the interpreter (4 tests, 1 min 23 s). Not run yet:
   `-Drontolisp.backends=component` and `mvn package` on it, and a leg of
   `MavenBuildE2eTest#aSpringBootApplicationOfTheCheckoutBuildsToAComponentAndAWorkerWithOnePackage` for it
   (`-Drontolisp.plugin.e2e=true`), written but not run:
   `.todo/artefacts/r06-spring-boot-tests/maven-build-e2e.patch`. `examples/java/README.md` says which examples that
   test checks.
2. **Shapes not tried**: a JSON body posted by `RestTestClient` and read into a record nested in the test,
   `@TestConfiguration` and `@Import`, a `@Nested` class sharing the context, `OutputCaptureExtension`,
   `@ActiveProfiles`, a constructor of autowired parameters, `@LocalServerPort`, `@MockitoBean` in a file that imports
   nothing else of Mockito's. The JVM and Preview 1 were given the `RANDOM_PORT` shape only.
3. **`MockMvcTester` without `--assertj-from-source-path`**: Spring's assertion classes need `AbstractMapAssert`,
   `AbstractCollectionAssert`, `Failures`, `BasicErrorMessageFactory` and `usingElementComparator` of the library's
   part of AssertJ. Until then the refusal names the option.
4. **What a run costs** (one `RANDOM_PORT` class, Boot 4.2.1): the interpreter 1:24 of wall and 6.5 minutes of CPU, a
   component 5 min 30 s and 10 GB to compile, 20 MB. Measure where the time goes before choosing: the libraries read
   and lowered, or the program's start.
