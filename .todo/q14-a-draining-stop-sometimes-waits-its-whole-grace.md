# q14. `HttpServer.stop` of a Java program sometimes ends 30 s late

Difficulty: Medium

On the interpreter and the JVM, a server stopped with no request in hand usually closes at once, and
sometimes only after the 30 s grace, the program ending as late. It takes a client that closes its
connection as the stop is called -- a `/stop` handler that answers, then calls `server.stop(1)`, asked
by an `HttpClient` closed after the answer. `FetchSpecE2eTest#javaHttpServer`'s `Server.java` driven
so (2026-12-26, JVM): 3 of 24 and 6 of 24 runs ended after 30.0 s; with the client left open 0 of 184.
The test itself does not see it: its `/silent` leaves an exchange open, so its stop cuts.

**A JDK's own `stop(delay)` does it.** One exchange answered and closed, then `stop(5)` called on
another thread as the client closes: 3 of 33 calls took 5,000 ms, with no exchange open and no handler
running; 0 of 200 with the client's close 100 us later, or none. (A handler that threw is the other way
to it: `.kb/http-server.md`, "An exchange the application takes".) The draining stop hands that `stop`
its grace (`RontoHttpServer.finishStop`), so the late answer costs the whole of it.

Not the way: ending `Reply.awaitHandlers` once the reply ended (4 of 48 runs still late; no thread of
ours was left in an exchange).

Plan: `RontoHttpServer` counts the exchanges it has open itself -- up as `dispatch` takes one, down
once it is closed, a reply's (`Reply.finish`) and a cut's (`closeCut`) among them --, a draining stop
waits for that count with the grace as its bound, then calls the JDK's `stop(0)`. That may make
`closeCut`'s close needless too. New requests must be refused while it waits, as the JDK's `stop`
refuses them. Failing test first: extend `HttpHandlerTest#stoppableSeamServesJoinsAndStops` with a
client that closes as the stop is called, enough times to fail before (its last assertion, a draining
stop under 5 s, is the model). The class travels with a served `.class`: measure its size.
