# `@ImportRuntimeHints` keeps its registrar in the module

Difficulty: Medium

Measured 2026-12-14 (`.kb/spring-native-lessons.md`, "A program's hints: JSON, or a registrar
where an AOT engine runs"): `examples/java/spring-boot-runtime-hints`' component is 15,448 B raw
(6,054 gzip -9) larger with `@ImportRuntimeHints(GreeterRuntimeHints.class)` on its controller
than with the same registrar listed in `META-INF/spring/aot.factories` (28,780,257 against
28,764,817). The registrar runs only in Spring's AOT engine, on the JDK where the application
is built; under `spring.aot.enabled` nothing reads the annotation for it. The module keeps the
annotation (Spring reads the controller's annotations where it runs), its `Class` value, and so
the registrar with every member of it -- a class of the program answers all of its members --
and the hint API it calls.

Goal: the annotation costs what `aot.factories` costs (nothing), on every target, the answers
unchanged. Measure first what keeps `registerHints` and the hint API: the class value of a kept
annotation, the member tables of a program class reachable by reflection, or a call site of
`RuntimeHintsRegistrar.registerHints` the program reaches. Then decide where the cut belongs
(a class named only by an annotation value that nothing instantiates, or what the AOT mode
leaves unread). Spring Framework's source is Apache-2.0 and may be read; no GraalVM or JDK
internals.
