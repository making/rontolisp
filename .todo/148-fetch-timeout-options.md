# rontolisp:fetch timeouts: the Clojure client's `:timeout`, lispresen's broker

Difficulty: Medium

State (2026-12-23, `.kb/fetch-http.md`, "Timeouts"): `:connect-timeout` and
`:first-byte-timeout` work on the interpreter, the JVM, a component (run and served) and a
`--native` output. A `--no-wasi --host-fetch` reactor keeps `:first-byte-timeout` and accepts
`:connect-timeout` unenforced (a documented deviation: the host's connection limits apply), so a
JDK Spring app's `spring.http.client.connect-timeout` runs on a Worker. The browser playground's
broker (`brokerFetch`) keeps `:first-byte-timeout`; its sync XHR path and the compiled route
(`BrowserModule`) refuse it at the await; a connect timeout is unenforced there too.

## Left

- **Consumer: `rontolisp.http-client`'s `:timeout`.** babashka.http-client's request option
  `:timeout` (milliseconds, or a `java.time.Duration`) is `HttpRequest.Builder.timeout`, the
  first-byte deadline. Measured on clj 1.12.6 against an origin holding its head 2 s:
  `:timeout 300` throws `java.net.http.HttpTimeoutException` `request timed out` (under
  `:async`, an `ExecutionException` over it at the deref); `:timeout 5000` answers. The client
  refuses `:timeout` by name (`%clojure-http-refuse-options` in `clojure.lisp`).
  **The gate is the work**: the transport carries its timeout arm only for a program whose
  forms name `:FIRST-BYTE-TIMEOUT` (`FetchResponseShape.namesTimeout`), and that scan runs on the
  lowered Clojure program BEFORE `ClojureLibrary` splices `clojure.lisp`. So spelling the keyword
  in `%clojure-http-send` alone gives no timeout anywhere compiled, and making the option read
  unconditional grows every http-client program. A design that keeps untimed programs' bytes:
  a whole-program check after lowering (the program names the Clojure keyword `timeout`, a
  `(:C%KEYWORD "timeout")` literal, and the http kernel) that makes the lowered program name
  `:FIRST-BYTE-TIMEOUT` and has `ClojureLibrary` splice the timed variants of the send/refusal
  defuns (as `HttpLibrary.untimed` substitutes). Failure words to the oracle's class:
  `TimedWire.failure` (Java library) lists each transport's texts. A case in
  `clojure-http-spec.yaml` on the four legs (it makes that corpus timed; the Java `async`
  program stays the untimed cover). Touches `FetchSpecE2eTest`: native verify.
- **lispresen's broker** (`broker` in `lispresen/src/player.lisp`) ignores the message's
  `firstByteTimeout`: a deck's program gets no first-byte timeout. Mirroring `brokerFetch`
  changes the embedded player, so `lispresen/examples/intro.html` and the rendered decks under
  `decks/` change with it (`lispresen/check.sh --update`).

## Not made

- **A connect timeout that passes has no pin**: no local origin holds a connection open
  unanswered. Asked by hand of a blackholed address on four legs. A listener whose backlog is
  full is one way to hold a connect on Linux; it has to be shown not to flake first.
- **`:between-bytes-timeout`**: wasi:http has it; the JDK client has no equivalent (a
  wrapper on the body reads), the runner would arm its `Deadline` per body read.
- **A program that builds the keyword at run time** and never spells it gets no timeout
  (the gate, `FetchResponseShape.namesTimeout`, reads the program's symbols).
