# rontolisp:fetch timeouts: where they are refused, and their consumers

Difficulty: Medium

State (2026-12-22, `.kb/fetch-http.md`, "Timeouts"): `:connect-timeout` and
`:first-byte-timeout` work on the interpreter, the JVM, a component under `wasmtime run`, a
component that SERVES (`wasmtime serve`; the serve block's `request-options` members are pruned
out for a program naming no timeout, so untimed served components keep their bytes) and a
`--native` output; a `--no-wasi --host-fetch` reactor keeps `:first-byte-timeout` (the glue's
`AbortController`) and refuses `:connect-timeout` at the call. Pinned by `fetch-spec.yaml` and
`java-http-server-spec.yaml`'s `async-handlers` (every served leg).

Measured 2026-12-22: the Spring examples that fetch (`spring-boot-rest-client`'s component and
Worker) name no timeout -- their bytes did not change -- so RestClient there never reached the
refusal. Not run: a Spring app that sets a read timeout reaches `HttpRequest.Builder.timeout`,
which served and Worker legs now keep (`async-handlers`); one whose client sets a connect
timeout fails every request on a Worker.

## Left

- **`:connect-timeout` on a `--host-fetch` reactor** is refused at the call: a platform fetch has
  no member for the connection. A decision is owed: keep refusing (a Spring Boot app with
  `spring.http.client.connect-timeout` fails on a Worker), or accept it unenforced as a documented
  deviation (the host's own connection limits apply). Not an approximation by the first-byte
  timer: that would abort a slow head after a fast connect.
- **The browser playground**: the request fails at the await (`Target_HttpSupport`). The page's
  broker would abort as the Worker glue does (`HostGlueEmitter.fetchEntries`, timed arm).

## Not made

- **A connect timeout that passes has no pin**: no local origin holds a connection open
  unanswered. Asked by hand of a blackholed address on four legs (k05's `Hang.java`). A
  listener whose backlog is full is one way to hold a connect on Linux; it has to be
  shown not to flake first.
- **`:between-bytes-timeout`**: wasi:http has it; the JDK client has no equivalent (a
  wrapper on the body reads), the runner would arm its `Deadline` per body read.
- **A program that builds the keyword at run time** and never spells it gets no timeout
  (the gate, `FetchResponseShape.namesTimeout`, reads the program's symbols).

## Consumer: `rontolisp.http-client`

babashka.http-client's request option `:timeout` (milliseconds, or a `java.time.Duration`) is
`HttpRequest.Builder.timeout`, the first-byte deadline. Measured on clj 1.12.6 against an origin
holding its head 2 s: `:timeout 300` throws `java.net.http.HttpTimeoutException` `request timed
out` (under `:async`, an `ExecutionException` over it at the deref); `:timeout 5000` answers.
`:connect-timeout` is a client option there (`client`, refused here). The client refuses
`:timeout` by name (`%clojure-http-refuse-options` in `clojure.lisp`); with
`:first-byte-timeout` it passes the option through and throws the oracle's class and words
(the texts each transport gives are in `.kb/fetch-http.md`, "Timeouts"; the Java client's
`TimedWire.failure` maps them), a case in `clojure-http-spec.yaml` on the four legs --
which makes that corpus a timed program, so keep one program naming no timeout.
