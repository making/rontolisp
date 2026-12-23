# A served Java component with a client warns of an undefined wait-for

Difficulty: Low

Compiling a Java program that serves (`HttpServer`) and names neither a sleep nor a
thread prints `warning: the function RONTOLISP:WAIT-FOR is undefined; compiled as a
call-time error` under `--component` where it also calls `HttpClient.send` in a handler,
and for `examples/java/http/Server.java`, `examples/java/httpbin` and the Java examples
`hello-config` and `hello-blobstore` of `examples/cloudflare-workers` (2026-12-23).
`java.lisp`'s thread functions name `rontolisp:wait-for` (`%java-thread-alarm`,
`%java-thread-nap`), and `WaitForLibrary.process` splices the timer only for a program
that sleeps, waits with a limit or runs as one thread.

No program was found that reaches the call: a handler that fetched, one whose thread
yielded beside a reply, and one with two spinning threads all answered.

Plan:

1. Find whether a program without a sleep can reach either function. If one can, it is a
   failing test and the trigger is wrong: splice the timer where it is reached.
2. If none can, the definitions should not be in the program: gate them on what makes them
   reachable, and compare the sizes of those examples before and after.
