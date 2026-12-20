# An HTTP client on one thread of a component

Difficulty: High

A component whose program reaches `java.net.http.HttpClient` or a socket is compiled as at
`--optimize=size` when `closed` is asked for (`CompileFrontend.readForAComponent`,
`JavaLibrary.waitsForItsHost`), and its start-up is left to it. A Spring Boot application with a
`RestClient` is so 16.5 MB and 14 s to its first request where the one without is 5.2 MB and 0.3 s
(`.kb/java-frontend.md`, "One thread of a component", 2026-12-21).

Why it was refused: a reply waited for on the stack holds the instance. Measured 2026-12-21 with a
switch: a program asking itself waits for ever (its request is handed to the instance that waits),
and `sendAsync(..).get(700 ms)` beside an origin of 1.5 s answers after the origin.

What would make it sound: the wait on the stack ends at whichever comes first -- the reply, the
deadline of the thread waiting, the deadline of a thread below, `%java-patience` -- on the wait's
own waitable-set (`%wait-set-swap`), and a wait past the patience is refused by name as every other
is. A program asking itself then fails by name after thirty seconds instead of never; whether that
is enough to leave the scheduler out without being asked, or the build has to say so, is the
question to settle first.

Plan:

1. How a Spring application waits for a reply (`RestClient` over `JdkClientHttpRequestFactory`:
   `sendAsync` and `get`), and what its bodies wait on.
2. A blocking wait on a set holding a subtask and a timer; a reply that ends while another thread's
   code runs.
3. `java-http-server-spec.yaml`'s `server` and `async-handlers`, java-http-spec's `waiting`, `async`
   and `own` at `closed` as a component; the sockets (`peers`, java-socket-spec) after it.
