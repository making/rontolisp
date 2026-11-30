# n44. Clack's streaming writer sends chunks as written on the interpreter and the JVM

Difficulty: Medium

State (2026-11-30, `.kb/http-server.md`, "Clack's streaming writer"): a responder handed
`(status headers)` answers a writer; the component sends each chunk as it is written, every
other transport keeps the chunks and sends the body whole once the delayed function returned
(`doc/*/guides/http-handler.md`, `doc/*/reference/functions/rontolisp-http-handler.md`). Since
k15 the Java subset's taken exchange streams on the same JDK transports
(`.kb/http-server.md`, "An exchange the application takes"): `%http-server-head .. t` sends the
head at once, each write is a write and a flush, and a failed end is cut by the dispatching
thread, the exchange then closed once its JDK task returned.

What it takes, as far as k15 read it (nothing measured):

- The writer of a Clack application served on the socket legs -- `clack:clackup` and Ring's
  `run-server` through `%http-serve`, and the `rontolisp:http-handler` directive -- runs on the
  transport's thread inside its delayed function, so no hold is needed: hand
  `%http-normalize-streaming` a RESPOND that streams through the exchange's reply, on the
  interpreter (`LispEvaluator.normalizeClackResponse` / `writeClackChunk`, the mirror) and on
  the JVM (the injected `handle(Request)` and its direct call of `%http-normalize-response`,
  `ClackEnv.NORMALIZE_RESPONSE`).
- A delayed function that unwinds with a body on its way ends it short
  (`%http-delayed-shut`): the cut, as the component's.
- Measure what every served Lisp and Clojure program pays (the JVM output's classes,
  `JvmHttpHandlerTravellingRuntimeTest`), and keep a body that is not written in chunks framed
  by its length.

## Done when

A Clack application's chunks are on their way when the writer returns on the interpreter and
the JVM (a case pinned like `java-http-server-spec.yaml`'s `/stream`), the guides say so, and
the line in `.kb/http-server.md` is gone -- or the numbers say why not.
