# Spring's own AOT output compiled to wasm: a Spring application with no hand-written metadata and with component scanning

Difficulty: High

Spring's native-image route is the reference for this item: `.kb/spring-native-lessons.md`.

Filed 2026-12-12. Building a Spring application for wasm today asks the user for what a
JDK never asks:

- **Hand-written reachability metadata**: `examples/java/rest-controller` keeps 167 lines
  (`Application` 20 entries, `WebMvcApplication` 21 more, five JDK proxies), found by leaving
  each entry out or by `native-image`'s tracing agent (`.kb/webmvc-fn-lite.md`,
  `doc/en/java/spring-mvc.md` "What to declare").
- **No component scanning**: each bean is registered by hand; `@ComponentScan` reads class
  files (Spring's `MetadataReader`), which a compiled program has none of.

Spring Framework has its own build-time answer to both, the one GraalVM native images of
Spring use: the AOT engine (`org.springframework.context.aot.ApplicationContextAotGenerator`,
spring-context) refreshes the context on a JDK at build time, resolves scanning, conditions
and bean definitions into generated Java sources (an `ApplicationContextInitializer`, bean
definitions without reflection) and writes the runtime hints -- the jars' own
`META-INF/spring/aot.factories` registrars included -- as reachability metadata. The program
then runs with `-Dspring.aot.enabled=true` (`AotDetector`), on a JDK as well.

Goal:

- `examples/java/rest-controller`'s `WebMvcApplication` written as a JDK user writes it --
  `@ComponentScan` instead of `register` of each class -- builds for wasm with no
  `META-INF/native-image` of its own, from the AOT engine's output; the Maven plugin runs the
  AOT step (on the JDK running Maven, as `spring-boot:process-aot` does) and compiles the
  generated sources and metadata with the program, so `mvn package` alone does it.
- The same source answers the same on a JDK (with and without AOT mode), the interpreter, the
  JVM output, a component and a Worker (`FetchSpecE2eTest#javaHttpServer`,
  `-Drontolisp.fetch-spec.profiles=spring`).
- Sizes (raw / gzip -9), compile time and an instance's first request against today's
  hand-registered build; a module larger for AOT is measured and the trade-off recorded in
  `.kb/webmvc-fn-lite.md`, not assumed.

First measure: what the generated sources need that the Java front end lacks; whether the
generated metadata is the `reachability-metadata.json` format the compiler reads; whether AOT
mode leaves any class-file read (`MetadataReader`) or CGLIB class at run time (a proxied
`@Configuration` is o28's). If the AOT route measures worse than the compiler deriving the
hints itself (running the `RuntimeHintsRegistrar`s of `aot.factories` where the program is
compiled, synthesizing a proxy of any annotation interface), record the numbers and rewrite
this plan around the better route.

Provenance: Spring Framework is Apache-2.0 and used as a library at build time; no GraalVM
or JDK internals are read (`.kb` provenance rules).
