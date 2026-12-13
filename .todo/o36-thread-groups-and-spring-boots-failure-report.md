# Thread groups: a Spring Boot start that fails ends at Thread.getThreadGroup()

Difficulty: Medium

Filed 2026-12-13 from the Spring Boot example (`examples/java/spring-boot-webmvc`). A start
that fails -- a bean that cannot be made, a port in use, the server on a plain Preview 1
module, which cannot listen -- is reported by Spring Boot (`Application run failed` and the
causes), and then `SpringApplication.registerLoggedException` asks whether the thread is the
main one: `"main".equals(currentThread.getThreadGroup().getName())`. The subset has no
`ThreadGroup`, so the last line of every failed start is

    Exception in thread "main" java.lang.NoSuchMethodError: Thread.getThreadGroup() is not supported by the experimental Java subset yet

and not the failure. Measured 2026-12-13: the example as a Preview 1 module under
`wasmtime run` (the causes are printed above that line; status 1), and a proxied
`@Configuration` on the interpreter.

What the JDK does is measured: the probe `Groups` of
`.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm/probes/` (its JDK output beside
it) asks a thread's group, the group's name, parent, maximum priority, daemon flag and
text, `parentOf`, a thread made in a group and by a thread of a group, a virtual thread's
group, a terminated thread's (`null`), the constructors' refusals, `setMaxPriority` and the
priority of a thread made after it, the group as a thread's uncaught exception handler, and
`ThreadGroup.uncaughtException`. `java.lang.ThreadGroup`'s documentation is the
specification; what it leaves open is the probe's to decide, and a behavior neither says is
not made.

Plan:

1. `java.lang.ThreadGroup` as a library class and `Thread`'s side of it (the group of the
   main thread, of a made thread, `Thread(ThreadGroup, ..)`, `toString`, the handler a
   thread answers with none set), as far as the probe and the documentation say; the probe
   as a case of `java-spec.yaml`, the four backends.
2. Spring Boot's failure path after it: `SpringBootExceptionHandler` becomes the main
   thread's handler, so what the main thread's end does with a handler set on it has to be
   the JDK's (the failure is logged once, the status is 1). Measure on a JDK with the
   example and a port in use, then on the four backends.
3. No module that names no group grows (the Java examples, the Spring Workers).
