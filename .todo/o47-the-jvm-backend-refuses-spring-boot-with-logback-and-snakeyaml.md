# The JVM backend refuses Spring Boot with logback and SnakeYAML

Difficulty: Medium

Measured 2026-12-14 (CLI `-o app.jar`, `examples/java/spring-boot-webmvc` and its sources
path):

| the example with | `-o app.jar` |
| --- | --- |
| logback (the starter's default) | 13,395,720 B jar, answers as the JDK; 8:34, 13.1 GB |
| SnakeYAML, `application.yaml`, no logback | 12,499,253 B jar, reads the YAML |
| logback and SnakeYAML | refused |

```
error: the class's fixed part -- its fields and the 18 methods it must keep -- needs 61722 constant pool entries, past the 61438 one class can give it; no split can make it fit
```

`.kb/jvm-method-size-limits.md` ("Still bounded"): every field stays in the main class, so
fields plus the kept methods must fit one pool. The application needs 284 entries more.
Measure what the fixed part holds (fields by kind, the kept methods' own references) and move
what can go -- fields into the `$PartN` classes, or one holder class per group of globals --
without a `Fieldref` that changes per call site costing the common program.

Done when the application above compiles to a jar that answers as on the JDK; then the doc's
note on the JVM backend (`doc/{en,ja}/java/spring-mvc.md`, "A Spring Boot application") goes.
