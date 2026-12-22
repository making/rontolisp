# A component's fetch states the length of a body it has whole

Difficulty: Low

Filed 2026-12-22 out of o76. How a request body is framed is the transport's
(`.kb/java-frontend.md`, "java.net.http", "Framing is the transport's, not the body's";
`.kb/fetch-http.md`, "The request on the wire"). Measured 2026-12-22 against an origin
echoing what it was sent (`BodyPublishers.ofString`, `ofByteArray`, `ofInputStream`,
`fromPublisher(p)`, `fromPublisher(p, 3)`):

| | the five bodies |
| --- | --- |
| JDK 25 | a length, a length, chunked, chunked, a length |
| the interpreter, the JVM backend, a `--native` executable | a length for each |
| node's `fetch` under a `--host-fetch` Worker | a length (the bodies `RestClient` gives) |
| a component under `wasmtime` | chunked for each |

So Spring's `RestClient`, which gives its publisher a length, reaches an origin with
`Content-Length` on a JDK and on every leg but the component. An origin may refuse a chunked
request (411 Length Required); every origin takes a length.

## Plan

1. `http.lisp`'s `%fetch-send` has the body's octets in hand before the request leaves:
   state `content-length` in the request's fields where the caller stated none, for a body
   that is no stream. Probe first what wasmtime 51's `wasi:http` does with it (the field
   may be refused, as the runner's wire refuses it; the host checks the body against it),
   and what `Content-Length: 0` an empty POST then states, as the other transports do.
2. Every language's fetch on a component changes: `fetch-spec.yaml` (its comment at
   `a-bodiless-request-offers-no-upgrade-and-states-no-length` says no case pins a body's
   framing), `clojure-http-spec.yaml`, `java-http-spec.yaml`. The pin to turn:
   java-http-server-spec `spring-boot-rest-client`, `how-the-text-sent-on-is-framed`, whose
   `component` deviation then goes, and the sentence in `doc/*/java/deviations.md`, "The HTTP
   client".
3. Bytes: a component that sends a body grows by the field; none of the `--no-wasi` Workers
   holds `http.lisp`.

Not planned: chunking where a JDK chunks (a stream, a publisher of no length). Every leg
takes the body whole.
