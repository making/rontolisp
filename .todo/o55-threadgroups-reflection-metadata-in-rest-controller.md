# ThreadGroup: rest-controller's module grows, and Spring Boot's failure on every backend

Difficulty: Medium

Filed 2026-12-16 as the remainder of o36. ThreadGroup and the main thread's handler
dispatch are in (`.kb/java-frontend.md`, "Threads"); two parts of o36's plan were not met.

1. `examples/java/rest-controller` (CLI, default level, `--java-parameters`): 11,004,149 ->
   11,005,082 B (+933). Spring's `SimpleAsyncTaskExecutor` reaches
   `CustomizableThreadCreator` from its dependency source: `createThread` was a
   `NoSuchMethodError` stub and now calls the new `Thread(ThreadGroup, Runnable, String)`,
   and the `ThreadGroup%class` reflection entry gains its members from `jdk-members.txt`
   and the `UncaughtExceptionHandler` interface. The group runtime itself is not in the
   module (`groups()` is false). Other examples measured on the same run: yavi Member
   543,113 -> 543,113, mvcfn 622,240 -> 622,240, spring-di 3,664,287 -> 3,664,205 (-82),
   Spring Boot Worker 7,682,189 -> 7,691,188 (+8,999 raw, +4,604 gzip -9, allowed and
   recorded). Make the rest-controller module not grow (e.g. ThreadGroup's class object
   emits no ThreadGroup members for a program that never reaches it, or the constructor's
   lowering stays a throw for a program with no group) or record the growth as accepted
   with the reason in `.kb`.
2. Spring Boot failure with a port in use, `examples/java/spring-boot-webmvc`: JDK and the
   interpreter measured (old final line `Exception in thread "main" java.lang.NoSuchMethodError:
   Thread.getThreadGroup() is not supported by the experimental Java subset yet`; new:
   `APPLICATION FAILED TO START` once, last line the JDK's `Action` line, status 1; the
   warnings drop 532 -> 529). Not yet run on the JVM backend, Preview 1 wasm, the
   component or the Worker: compile the example with each and trigger a start failure
   (occupied port on the hosts with sockets, an invalid configuration or the proxied
   `@Configuration` on the others) and compare the last line and status with the JDK's.
