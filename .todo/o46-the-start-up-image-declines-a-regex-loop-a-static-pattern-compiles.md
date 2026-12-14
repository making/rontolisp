# The start-up image declines a regex loop a static Pattern compiles

Difficulty: Medium

Measured 2026-12-14: `examples/java/spring-boot-webmvc` with `org.yaml:snakeyaml` and an
`application.yaml` (logback kept), compiled to a Worker by the CLI with
`-Drontolisp.startup-image=true -Drontolisp.startup-image.debug=true`:

```
startup-image: declined: a closure's variable is assigned where it is captured: [MIN, MAX, NEXT, CNT, IPOS, MEMO, INNER]
```

The Worker is 8,279,495 B (2,875,547 gzip -9) and starts in the module: `_initialize` 2.2 s,
first request 2.3 s under node 24, against 0.48-0.52 s with the image. The same application
with `application.properties` gets the image.

Cause: SnakeYAML's `Resolver` compiles its patterns in static initializers, and
`%regex-emit-loop` (`src/main/resources/am/ik/rontolisp/eval/regex.lisp`) binds `inner` to nil,
captures it in the step closure, then `setq`s it -- the one shape `.kb/startup-image.md`
lists as declined (a captured variable assigned in its top-level form).

Two ways, decide by measurement:
- the emitter ties the knot without assigning a captured variable (a cell the closure reads);
  every backend runs `regex.lisp`, so the regex tests and the four backends pin it, and the
  matcher's speed is measured before and after;
- the image learns to hold a captured, assigned variable (a box in the heap it writes).

Done when the Worker of that application is built with the image and answers as before;
then the doc's sentence on the `application.yaml` Worker's 2 s first request
(`doc/{en,ja}/java/spring-mvc.md`, "A Spring Boot application") goes.
