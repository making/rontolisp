# Jackson on the compile paths: a Spring Boot application answers JSON

Difficulty: High

Spring's native-image route is the reference for this item: `.kb/spring-native-lessons.md`.

Filed 2026-12-13 from the Spring Boot example (`examples/java/spring-boot-webmvc`), whose
pom excludes `spring-boot-starter-jackson`. Without it no handler answers an object as
JSON, no `@RequestBody` is read, and Spring Boot's error page has an empty body (nothing
writes the error controller's map), so the example's handlers answer text. The Spring
examples with no Spring Boot register a converter over tiny-json by hand
(`examples/java/rest-controller`, 139 lines), which the same-source rule does not let a
Spring Boot application need: Spring Initializr's project answers JSON with no line
written.

Measured 2026-12-13 (the probe of `.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm/`,
the exclusion taken out, on the interpreter): the lowering stops at `CoreXMLDeserializers`
(`javax.xml.datatype.DatatypeFactory`), the first stop of an unknown count.

Plan, each step measured before the next:

1. The stops, in order, with the starter kept: which are JDK classes the library has not
   (`javax.xml.datatype`, and what comes after), which are refusals of the lowering. A class
   Jackson only names for a type nobody binds (the XML and `java.sql` deserializers) is a
   candidate for the answer a native image gives: not reachable, never loaded.
2. Binding on the interpreter: a record and a map out of a handler, a record in through
   `@RequestBody`, the error page. The reflection it needs is what Spring's AOT processing
   writes for a native image (the binding hints of the handler methods' types in the
   generated `reachability-metadata.json`, `@RegisterReflectionForBinding`): no entry
   written by hand.
3. The compile paths: the Worker's raw and gzip -9 bytes with Jackson against the example's
   6,128,790 B / 2,208,099 (2026-12-13), the first request, `mvn package`'s time. The size
   decides whether the example keeps Jackson or shows it as a second module.
4. The example without the exclusion; the docs' table of what is left out
   (`doc/en/java/spring-mvc.md`, "A Spring Boot application") and its mirror.

To measure beside it, not instead: Spring Boot's other JSON starters, which an author picks
in the pom and not in the source, if Jackson's size is past what a Worker affords.
