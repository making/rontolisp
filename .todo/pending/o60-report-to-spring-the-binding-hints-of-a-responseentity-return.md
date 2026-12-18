# o60. Report to Spring Framework the binding hints of a `ResponseEntity` return type

Difficulty: Low

Filed 2026-12-18 by the binding-hints measurement of `.todo/o27` (`.kb/java-frontend.md`,
"Binding hints of Spring's AOT output"). The text is paste-ready in
`.todo/artefacts/o60-report-to-spring-the-binding-hints-of-a-responseentity-return/`
(`issue.md`, its reproducer `BindingHintsOfResponseEntity.java` and `output.txt`: 24 types
registered for a `@RestController`'s `ResponseEntity<String>` method, 2 for a
`@Controller`'s; Spring Framework 7.1.0, JDK 25.0.5.1). All that is left here is a person
pressing post.

## Why

`ControllerMappingReflectiveProcessor.registerReturnTypeHints` asks `@ResponseBody` before
`HttpEntity`, so a `@RestController` method returning `ResponseEntity<T>` registers
`ResponseEntity`'s own properties (`HttpHeaders` and the types of its accessors). Read on
7.1.0's sources jar and on `main` (2026-12-18); no issue of
`spring-projects/spring-framework` names it (its tracker searched for the processor's name
that day: #29194, #29331, #29770, #29938, #30975, #31765, none of them this).

What it costs here (raw / gzip -9, measured 2026-12-18 on 2440a8732, `mvn -Pwebmvc package`
of `examples/java/rest-controller`): with the example's `@ExceptionHandler` returning
`String` under `@ResponseStatus` in place of `ResponseEntity<String>`, the AOT metadata 96 ->
77 reflection entries (28,268 -> 12,844 B), the closed Worker 2,600,190 / 1,255,897 ->
2,513,159 / 1,222,940 (-87,031 / -32,957), the component 13,313,517 / 2,799,407 ->
13,112,163 / 2,774,294 (-201,354 / -25,113). `spring-boot-webmvc` carries the same entries.

## What to do

1. Post `issue.md` at https://github.com/spring-projects/spring-framework/issues/new (the
   title is its first heading), attaching the reproducer.
2. Record the issue's number in `.kb/java-frontend.md` beside "Binding hints of Spring's AOT
   output".
3. With a Spring Framework release that registers the entity type alone: bump the examples,
   measure the two Workers again, record the numbers there, and close this item. Whether the
   examples' handlers stop returning `ResponseEntity` before that is the user's to decide
   (not done: the examples' sources were out of the measurement's scope).
