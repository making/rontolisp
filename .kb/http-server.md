# The server-side HTTP value model (`rontolisp:http-handler` = Clack)

A handler RECEIVES the Clack env plist and RETURNS the Clack response list; a Clack app IS
a rontolisp handler. `rontolisp:fetch` keeps `(:status :headers :body)`
(`compiler/FetchResponseShape`, `.kb/fetch-http.md`).

## Invariant: shape declared once, construction per backend
- 15 ordered keys in `runtime/RontoClackEnv.FIELDS`, re-exported by `compiler/ClackEnv`;
  consumers switch with `default -> throw`. `ClackEnvTest` pins the set.
- ONE Lisp copy, `eval/http-server.lisp` (`%http-make-env`, `%http-normalize-response`,
  percent-decoding, buffered-body Gray class), self-contained by rule. Building the env in
  interpreted Lisp cost 3.1x throughput (18880 -> 6125 rps), hence native construction per
  backend. The interpreter loads the library EAGERLY at server start (a lazy load races
  one-virtual-thread-per-request, `.kb/concurrent-served-requests.md`).
- JVM: a DIRECT INVOKESTATIC of compiled `%http-normalize-socket`
  (`ClackEnv.NORMALIZE_SOCKET`, survives `--optimize`'s class shaker). **The direct calls
  take the defun's calling convention from its `FunctionInfo`** (`LibraryCall`), because which
  defuns bounce is whole-program (`.kb/jvm-tail-bounce.md`): a program taking `#'error` made
  the normalizer bounce and a unary call named an undeclared method. Neither defun `handle`
  calls ends in a value tail today, so `HttpHandlerJvmTest#compiledDirectiveDecodesPathInfoAndServesBufferedRawBody`
  redefines one that does. Trap: a fixture that got the depth from a defun past 8,000 bytes (outlined
  into a value call) lost it when the generated code shrank. `RontoHttpClack`/
  `RontoHttpServer`/`RontoClackEnv`/`RontoHashTable` TRAVEL with the output
  (`.kb/jvm-export.md`).
- `RontoHttpServer.Request` holds raw facts only: target verbatim, headers in wire order with
  duplicates, body as BYTES, `scriptName` a RAW target prefix.

## --native: the runner's server
A `--native` module is Preview 1 (no incoming TCP), so the RUNNER owns socket and protocol
(`runner/src/http/serve.rs`, the `rlhttp` imports) and the module owns the application. Its
loop `%http-serve-exchange` IS the reactor transport (`.kb/clack.md`): one request model with
the Worker host, no third env builder. `awaitRequest` polls the server's bell, a `UnixStream`
pair a connection's thread writes a byte on after queuing a request, which `rltcp.wait` polls
beside the program's sockets (pinned by `tcp::tests`'s
`a_wait_answers_the_first_socket_that_has_something`; the scheduler's half in
[jdbc-postgresql.md](jdbc-postgresql.md), "In a served program").
- **A failure is the socket transports' 500.** An application (or the normalizer) signalling
  before any response went out answers, on all four backends, `500` `text/plain` `Internal
  Server Error`, the report on stderr as `HTTP-HANDLER: handler failed: <report>`
  (interpreter / JVM: `RontoHttpServer.dispatch`; `--native` and the component: `%http-failed`).
  On the interpreter and JVM transports the report line is followed by
  `ex.printStackTrace(System.err)` (the war's `RontoHttpServlet` too); a
  `LispEvalException`'s `printStackTrace` ends with its Lisp location lines
  (`locationLines`), since the Java frames name the interpreter. Measured 2026-12-23:
  before this the interpreter and JVM already printed the one-line report (toString
  only); the trace was the missing half. Pins:
  `HttpHandlerTest#directiveServesClackEnvironment`,
  `HttpHandlerJvmTest#compiledDirectiveReturnsCustomStatusPerRequest`.
  `--native` calls `%http-reactor-answer` (the reactor handle without its catch) in a
  `handler-case` of its own; the failure head's in-band body replaces chunks that crossed.
  Before, `--native` leaked the report to the client as JSON and the component trapped. A
  re-signal `(error c)` there carried the run-time FORMAT (component 240,547 -> 157,047 bytes
  without it). The Worker reactor answers the same 500 with the report under `"error"`
  (`.kb/clack.md`). Pins:
  `HttpHandlerJvmTest#aNativeExecutableServesTheDirectiveThroughItsRunner`,
  `WasmLispCompilerIntegrationTest#httpHandlerServesUnderWasmtimeServe` (`/boom`),
  `java-http-server-spec.yaml` `a-handler-that-throws-after-the-head`.
- **The directive too**: `HttpReactorInliner.lowerHttpHandlerForRunner` (BEFORE
  `HttpServeLibrary.process`) rewrites it to `%http-serve` with its `:raw-body` mode, so the
  default asynchronous body means what it means elsewhere (the adapters' calls get
  `:buffered`). Same pin.
- **Threads are the runner's**: an acceptor and a thread per connection read the head
  (64 KiB cap -> 431) and the WHOLE body (chunked decoded and re-labelled `content-length`,
  `Expect: 100-continue` answered), then queue the exchange. The module answers each when its
  response is whole, a delayed one whose future has not settled from the frame
  `%http-serve-later` awaits it in, out of order (taking the next request nested in the
  transport's call exhausted the one stack at 800 requests in hand). An idle or slow client
  never blocks another (Chrome's speculative preconnects blocked a one-socket loop).
  Keep-alive per HTTP/1.1, 60 s idle timeout.
- **The response goes out whole, `Content-Length`-framed**: body chunks cross BEFORE the head
  and an in-band `"body"` key replaces them (the mid-body 500), so no streaming responses
  (SSE), the reactor's limit too. The runner drops a handler's
  content-length/transfer-encoding/connection fields.
- Envelope keys for a host that owns a socket: `protocol`, `local-addr`, `local-port`,
  `remote-port` (`ReactorEnvelope.REQUEST_KEYS`; a Worker has none). `headers` joins a
  repeated field's values with `, ` in arrival order; such a head also has `fields` ("A
  request's fields apart" below).
- **Serving in steps**: `%http-serve-step server limit` serves one request within `limit` ms
  (nil: for ever) and answers whether it did, for an adapter with its own scheduler (the Java
  subset's threads on one stack, `.kb/java-frontend.md`, "com.sun.net.httpserver", whose timed
  threads are why the wait has a limit). Where its threads wait for replies or sockets too,
  the scheduler waits for the request in `awaitReply` or `rltcp.wait` beside them, and takes
  it with a step of no time; a serving thread's turn takes a request that arrived too
  (`%java-taking`, `.kb/java-frontend.md`, "A reply waited for among the threads on
  --native"). Pinned by `FetchSpecE2eTest#javaHttpServer`'s native leg and
  `serve.rs`'s tests.
- **Never returns**: no second thread, so `join`/`:use-thread`/`:join? false` are ignored. An
  exchange the collector drops unanswered answers 500.
- **A name is bound at the address a JDK takes** (`tcp::address`: the first IPv4 one), not the
  resolver's first ([tcp-sockets.md](tcp-sockets.md), "A name is bound where a JDK binds it").
- **The end waits for the last response** (5 s at most after `_start` returns): without it a
  program that answers and exits lost its last response (`a-servlet-counts-the-stop-down`,
  macOS CI only). `FetchSpecE2eTest#javaHttpServer`'s native leg pins it.
- Pins: `serve.rs` tests (keep-alive with both framings, repeated headers, in-band
  replacement, HEAD/204/1.0, 400, a taken port), `ClojureRingAdapterTest`'s native leg.

## Graceful shutdown (JDK transports)
**A termination signal drains the JDK server; an explicit stop does not.** One daemon
PLATFORM thread per server stops it, concurrently, with the grace ("What a stop waits for"
below). Grace: `rontolisp.http.shutdown-grace`, else `RONTOLISP_HTTP_SHUTDOWN_GRACE`, else **30 s**
(Kubernetes' default). `stopServer` (`clack:stop`) stays `stop(0)`; the hook does NOT release
`joinServer`'s latches; war/component take shutdown from the container/host. Tests:
`HttpHandlerTest.aGracefulShutdownStopsAcceptingAtOnceAndLetsAnInFlightRequestFinish`,
`RontoLispCliTest.aServedProgramJarDrainsInFlightRequestsWhenTheProcessIsTerminated`.

## Fifth transport: the Servlet war (`-o app.war`)
Servlet 6, deployed unmodified. `RontoHttpServlet` + `RontoHttpServletInitializer`'s
`jakarta.servlet` import is the one sanctioned exception to `runtime` importing nothing
(`.kb/jvm-export.md`). No handler => compile-time refusal.
- Trap: a container appends its default charset to a charset-less `text/*` (Jetty yes, Tomcat
  no), relabelling UTF-8 as Latin-1; `setCharacterEncoding(null)` AFTER adding a charset-less
  content-type, never when the handler declared one.
- Top level goes into `<clinit>`, run via `Class.forName(name, true, loader)`: containers load
  `@HandlesTypes` candidates WITHOUT initializing (the war 500'd on every request, and the
  reflective post-check made that a FAILED DEPLOYMENT).
- `%http-server-start` registers and returns (handle 0, `join` immediate, `stop` no-op).
  Handler slot VOLATILE, one per WEBAPP; the initializer WAITS a bounded **5 s** (a
  `clack:clackup` `:use-thread t` write lands only after `<clinit>` returns, `.kb/clack.md`).
- `scriptName` = `getContextPath() + getServletPath()` (context path UNDECODED per spec).
- ASYNC by default, an invariant not a knob (`.kb/concurrent-served-requests.md`): one virtual
  thread per request; opt out with the `rontolisp.async` context param `false`.
- `JvmWarWriter` is byte-identical across compiles (`.kb/emitted-output-determinism.md`).
- Tests: `WarE2eTest` (`-Drontolisp.war.e2e=true`) on embedded Tomcat AND Jetty,
  `RontoLispCliTest`'s war tests,
  `JvmHttpHandlerTravellingRuntimeTest.aWarCarriesTheServletTransportWhoseOnlyOutsideReferenceIsTheServletApi`,
  the war legs of `ClackE2eTest`/`NingleE2eTest`. Embedded Jetty needs
  `AnnotationConfiguration`; standalone Jetty its `annotations` module; Tomcat nothing.

## Environment contract (verified against upstream Clack)
- `:REQUEST-URI` raw target verbatim; `:QUERY-STRING` raw text after the first `?`, else nil.
- `:SCRIPT-NAME` percent-decoded mount point, `""` on every root-mounted transport (all but a
  war under a context path). The raw prefix comes off BEFORE percent-decoding; a non-prefix
  `scriptName` degrades to the root-mounted split.
- `:PATH-INFO` lenient decoder (malformed escape verbatim, `+` NOT decoded); the mount point
  itself gets `""`, not `/`.
- `:SERVER-PORT` from `Host` = last colon followed only by digits (IPv6 literals survive).
- `:REMOTE-ADDR`/`:REMOTE-PORT` nil on the component (`wasi:http@0.3.0` has no peer accessor).
- `:HEADERS` equal hash table, lowercased, repeats joined `", "`, never nil. An adapter that
  has to tell the values apart asks the transport ("A request's fields apart" below).
- **The UTF-8 decoder is a RANGE decoder** (`%http-utf8-complete-end` finds where a CHUNKED
  source may cut, `.kb/clack.md`); lenient: an invalid lead byte or truncated sequence answers
  its own chars.
- Tests: ci-spec `http-clack-environment-shape`, `http-percent-decode`,
  `http-clack-script-name`; `WarE2eTest`'s context-path leg.

## `:raw-body` — two modes, a compile-time constant
`:stream` (default) / `:buffered`, one flag per program: `ClackEnv.usesBufferedBody` scans the
program BEFORE `HttpLibrary` rewrites the directive away. The reactor decides at RUN time
(`.kb/clack.md`).
- `:stream`: drained with `(await (read-all ...))`; chunks are OCTET vectors on every backend.
- `:buffered`: what Clack needs (its `:raw-body` is SYNCHRONOUS and cannot block on a WASI
  future): a BIVALENT in-memory stream, character and byte reads off ONE byte cursor with a
  REAL `file-position`, so `circular-streams` -> `http-body:parse` run.
- **`:raw-body` is nil exactly for a request WITHOUT a body**: no octets and no
  `Content-Length` / `Transfer-Encoding` field (RFC 9112 section 6); `Content-Length: 0` is an
  empty stream. Why: tiny-routes' `wrap-request-body` reads `:raw-body` whenever
  `:content-length` is non-nil (it 500'd on every `Content-Length: 0`); hunchentoot/toot/wookie
  and lack's mock agree. Always-a-stream was rejected: it costs the GET an allocation. Two
  spellings of the rule: `RontoHttpServer.Request#declaresBody` and http-server.lisp's
  `%http-declares-body-p`. Pins: ci-spec `http-buffered-body-stream`,
  `HttpHandlerTest#aBufferedRawBodyIsNilExactlyForARequestWithoutABody`,
  `HttpHandlerJvmTest#compiledDirectiveDecodesPathInfoAndServesBufferedRawBody`.
- Interpreter: `eval/HttpRequestBodyStream`, not a Gray class (that measured -36% POST
  throughput); the TRANSPORT closes it at request end, a program's `close` answers t.
- The order in `CompileFrontend.expand`: `HttpServerLibrary.process`, the macro expansion, THEN
  `GrayStreamsLibrary.process`.
- `%http-body-stream` takes text **or** octets; octets are a correctness rule (decode +
  re-encode doubles a binary body, `ff fe 41` -> `c3 bf c3 be 41`).
- **`:raw-body` element type is `character` on every construction** (`.kb/gray-streams.md`).
  Pinned by ci-spec `http-buffered-body-stream`,
  `LispEvaluatorAsdfTest.aBufferedRawBodyAnswersACharacterElementType`.
- **Module-size filter**: a default-mode program drops the buffered half (35% of a WASM serve
  component), which is why the mode is compile-time.

## Response contract
`(status headers [body])`, normalized by ONE function `%http-normalize-whole`
(`%http-normalize-response` takes the delayed form too). The interpreter marshals a body of strings
in Java (`LispEvaluator.normalizeClackResponse`) and calls the library for every other: 12 us a
response, 30 us a written one (2026-12-24, load 200).
- A non-integer status SIGNALS (no implicit 200). A ningle 404 is `(404 () (NIL))`.
- `headers`: keyword plist, or a dotted alist so a fetch result's `:headers` passes through;
  `content-length`/`transfer-encoding` dropped (the transport frames).
- `body`: a LIST of strings, nil, an `(unsigned-byte 8)` vector of any shape, or a stream (drained
  to one octet vector or one string; mixed is refused). A NIL element is `""`. **A BARE STRING
  SIGNALS.** A PATHNAME body (`lack/app/file`) is refused.
- **`%http-payload` is the one rule for octets as a body, for a writer's chunk and for a chunk of a
  stream the program made itself (JDK legs): a string or an `(unsigned-byte 8)` vector, answered as a
  PACKED COPY; any other value signals `http-handler: unsupported response body type`.** `fetch`'s
  `:body` has the same rule ([fetch-http.md](fetch-http.md), "The request body").
  - Packed: what writes the wire takes the packed vector alone (`LispIntVector`, `byte[]`,
    `TYPE_I8ARR`), and one with a fill pointer, an adjustable or a displaced one is a general array
    that remembers its element type. Unpacked, such a body was 200 and empty on the JDK transports, a
    trap in a component and a streaming Worker, and the end of a `--native` executable.
  - A copy, of a packed one too: a component writes a whole body on after the handler returned
    (`-write-behind` copies only what a place is given for). 6,000,000 octets in a buffer another
    request fills anew, read by a slow client, arrived as 3,817,472 of the one and 2,182,528 of the
    other (wasmtime 51.0.0, 2026-12-24); chunks kept uncopied were the last buffer three times over.
  - Refused, a body is a 500, and so is a chunk where chunks are kept; where the head went out ahead
    the body is cut. A function that catches the condition writes on.
  - Pins: `ServedOctetBodyFixture`, one program and its answers for the interpreter, the JVM, a
    component, `--native`, a Worker (the envelope's too) and a war; ci-spec
    `http-response-normalizer` (packed, and a copy).
  - Size against a writer's chunk unchecked and three drains of their own, raw / `gzip -9`
    (2026-12-24): the 29 served components -731 to -4,143 / -64 to -1,147, the 27 Workers at
    `closed` -929 to +54 / -586 to -1, the 19 of `size-report` at `size` -1,207 to +15 / -740 to
    +415, Spring's three components -1,143 to -1,884 / -953 to -2,055, their Workers -773 to +116 /
    -662 to +432. What grows is Workers of Java's (`rest-controller` +116, seven of the examples +6
    to +54) and `httpbin-component`'s module (+15): the type test stood inline in the normalizer, its
    one place, and is a function now. The directive's served class 62,963 -> 62,798 B,
    `RontoHttpClack` 11,892 -> 10,713 B.
  - Measured larger, so not made: the type tested on the copy (`simple-array`, +0.2 KB), and a join
    written into `%http-chunks-join` (+0.4 to +3.7 KB: `replace`'s general arms come back;
    `%http-octets-join` is the prelude's `%octets-join` word for word, so the two are one function).
- A FUNCTION response is Clack's DELAYED form (next section). A function handed to its
  responder is refused, as Clack's handlers refuse it (they destructure a list): what it
  answered was awaited nowhere on a component.
- Migration hazard: the response side fails loudly, the request side SILENTLY —
  `(getf env :method)` just returns nil in a half-migrated handler.
- Tests: ci-spec `http-response-normalizer`; round trips by `HttpHandlerTest`/
  `HttpHandlerJvmTest`/`WasmLispCompilerIntegrationTest`/`ClackE2eTest`/
  `LackEcosystemE2eTest`/`LackEcosystemWasmE2eTest`.

## Clack's streaming writer
**A responder handed `(status headers)` answers a writer `(chunk &key start end close)`; the
component and the JDK transports (interpreter, JVM) send each chunk as it is written; `--native`,
the war and the reactor keep the chunks and send the response whole.**
- ONE responder and writer (`%http-delayed-responder`), called from one place for each way a
  transport waits: `%http-normalize-response` (the response whole: a war, a reactor),
  `%http-normalize-socket` (the JDK transports), `%http-serve-responding` (a component),
  `%http-serve-exchange` (`--native`).
- **The delayed function has answered all it will where it returns, or where the future it
  answers settles, and every transport waits for that.** The body ends there or at `:close t`: no
  transport writes after its request was answered, so a writer kept for later (SSE from another
  thread) is served while that future is pending. A write after the close is dropped where chunks
  are kept too (ci-spec `http-response-normalizer`).
  - The JDK transports wait on the thread dispatching the exchange, the only one that can cut a
    body; a component and `--native` (`%http-serve-later`) suspend; a reactor's futures are settled,
    and forcing one is what re-signals its failure.
  - **Trap**: `%future-force` of a value that is no future, a plain delayed function's, is a `cast
    failure` in a component with a scheduler and passes everywhere else: ask `futurep` first. Only
    the component leg of ci-spec `http-response-normalizer` shows it.
  - What the wait is for, measured without it (2026-12-23, wasmtime 51.0.0, JDK 25.0.5.1; an
    `async-lambda` writing `0;` `1;` `2;` with a `wait-for` after each): interpreter, JVM and war
    `0;` as a whole body, a failure after the wait the same and logged nowhere, a responder called
    after it a 500 `delivered no response`; a reactor's failed function 200 with the chunks before
    the failure.
  - `unwind-protect`, not a re-signalling `handler-case`: that made every served JVM program carry
    `RontoSignal.class` (`JvmHttpHandlerTravellingRuntimeTest`).
- **The JDK transports** (the interpreter, the JVM's `handle(Request)`) call
  `%http-normalize-socket`, which drains a stream body too and whose
  RESPOND is the reply of the exchange being dispatched (`%http-server-reply`, not taken; nil
  under a war, which keeps the chunks): the head is `%http-server-head .. t`, which takes the
  exchange, each chunk a write and a flush, the end the last chunk, an unwind the cut of "An
  exchange the application takes" below. The reply is fetched before the delayed function
  runs, so a responder called on another thread while it runs still streams.
  `http-server.lisp` is read with the target's
  features and these defuns are `#-rontolisp-wasm`: a served component or reactor is
  byte-identical to one built without them. Cost on the JVM (2026-11-30): the directive's
  served class 65,332 -> 66,700 B, a Ring `run-server` class 217,158 -> 218,101 B, no class
  added to the travelling set. Pins: `HttpHandlerTest#directiveSupportsTheDelayedResponse`,
  `HttpHandlerJvmTest#compiledDirectiveSupportsTheDelayedResponse` (`/stream`: the client
  asks `/seen` once it read the first chunk; `/cut`: an `IOException`, never a whole body;
  `/waiting`, `/waiting-cut`, `/waiting-boom`: the same of a function that waits).
- **An unwind ends a body on its way short** (`%http-delayed-shut`): the component writes the
  trailers `(:error :internal-error)` and `wasmtime serve` 51.0.0 closes with no last chunk
  (`.kb/java-frontend.md`, "A handler that throws after a chunked head"), so a client never
  reads a failure as a whole body. Where chunks are kept the unwind reaches the 500. The report
  is on standard error on every transport, the failure of a function whose body it had closed too
  (that body stays whole). Pins:
  `WasmLispCompilerIntegrationTest#httpHandlerServesUnderWasmtimeServe` (`/cut`: curl 18 or 52,
  never 0; `/waiting-cut`; their reports), `HttpHandlerJvmTest`'s `--native` one, `WarE2eTest`
  (`/delayed`), `java-http-server-spec.yaml` `a-handler-that-throws-after-the-head`.
- A kept body mixing strings and octets is refused (`%http-chunks-join`, a stream's drain too: the
  octet join needs no encoder, which a default-mode program does not carry).
- **The component streams**: the head goes by `task.return` from INSIDE the handler, each
  chunk by `-write-behind` (`.kb/wasi-component.md`, "A wait in a wrapper holds the instance"),
  whatever task calls the writer: what the client has yet to take comes to the set of the
  response's own task (`-write-place`, asked where that starts), which awaits the
  body's end (`%http-write-body`). So another request of the instance may write and close, its
  own task over before the client has read. Measured (wasmtime 49 and 51.0.0): a handler that wrote
  a chunk and asked an origin whether the client had read it was told yes
  (`java-http-server-spec.yaml` `/stream`), as the Java subset's taken exchange and Clack's
  writer on the interpreter and the JVM are ("An exchange the application takes" below);
  `--native` answers no.
- **A head is sent only on the response's own task**, which its place tells (`%serve-handle`): one
  another request's handler hands to a held responder stays, and the response goes out whole.
  `task.return` answers the CURRENT task: the held response went to the other request's client and
  the instance trapped, `called more than once` (measured 2026-12-24, wasmtime 51.0.0; the JDK
  transports answer each its own). +89 to +105 raw / -1 to +38 gzip of a component, Spring's at
  `closed` -29 to +46 raw. Pin:
  `WasmLispCompilerIntegrationTest#httpHandlerServesUnderWasmtimeServe` (`/held`, `/tell`).
- **The writer answers what the transport's function does of the chunk**, a contract Clack does
  not have (decided 2026-12-23): in a component the future of the client having taken all that
  was written, so a function that answers a future (`async-lambda`) may await it and write no
  faster than its client reads, holding neither the instance nor memory; nil on the JDK legs,
  whose write blocks a thread of its own, and where chunks are kept, which `await` passes on.
  +5 raw / +26 gzip of a component.
- **A delayed response's state is conses, `((live . sink) response . chunks)`, not a
  vector** (`%http-delayed-state`): an `aref` of a value of no known type is some 100 bytes inline
  at the default level, a `car` 20, and a `reverse` of the kept chunks was 450 (the loop that
  counts them turns them). `examples/net/http-handler.lisp` as a component 133,135 / 42,291 ->
  128,512 / 41,436 raw / gzip -9 (2026-12-23). With the writer's queue over it, before -> after
  over the served examples: 29 components at the default level -3,291 to -6,859 raw / -319 to
  -1,457 gzip, 27 Workers (`--no-wasi --optimize=closed`) -554 to -2,127 / -65 to -809. Spring at
  `closed`: `rest-controller` -480 / -184 and its Worker -1,464 / -129, `spring-boot-webmvc`'s Worker
  -1,476 / -204, `spring-boot-rest-client`'s -1,475 / -485; the two Boot components come out of the
  pack +4,675 / +4,862 and +723 / -261, the first having gone into it 5.7 KB smaller (its search:
  [optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "The initial memory, packed").
- **The call of the delayed function sits in the `unwind-protect` of its await**, so one protects
  both, and none is where nothing can be cut (a reactor, `--native`, a war). Against one around
  the call and one around the await, same corpus (2026-12-24): components -205 to -324 raw / -15 to
  -144 gzip, the directive's served class 62,963 -> 63,023 B. A Worker goes into the pack 162 B
  smaller and comes out -3 to -618; the pack's search left eight larger, the code of each smaller:
  `httpbin-ningle` +918 / +902 at `closed` and +234 at `size`, `httpbin-tiny-routes` +67, with the
  full library +283, `hello-clack` +1 and at `size` +78, `httpbin-clack` +86 at `size`,
  `spring-boot-rest-client` +1,318 / +867. `rest-controller` -399 / -181 and its Worker -147 / -55;
  `spring-boot-webmvc` -4,376 / -4,613 and -2,627 / -3,218, the other one's component -725 / -670.
- **A reactor and a native executable carry no sink** (`#-(or rontolisp-reactor
  rontolisp-native)` in the writer, the responder, the shut and the end). A Worker streaming
  through the writer 91,426 / 39,172 -> 91,194 / 39,081, one of Java's `HttpExchange` 166,693 /
  73,912 -> 166,424 / 73,858. Not `#+rontolisp-component`: a compile that names only
  `rontolisp-wasm` would drop the sink and keep the chunks of a body it sent the head of.
- `HttpServerLibrary.ENTRY_POINTS`: `http.lisp` is spliced first, so a component's program
  finds the library by `%http-serve-responding`.
- **Trap, measured**: locals named `write` and `open` in these defuns made every served JVM
  program carry `RontoComplex.class` (`JvmHttpHandlerTravellingRuntimeTest`): a library's
  locals are symbols the capability scans read. They are `sink` and `live`.
- Pins: `HttpHandlerTest#directiveSupportsTheDelayedResponse`,
  `FetchSpecE2eTest#javaHttpServer` (JVM, `--native`, the component's stream).

## A stop called by a handler
A stop on a thread running a handler returns at once and stops on a daemon thread with the
grace: the caller's response is written after its handler returns, so `stop(0)` there cut it.
The handle stays joinable until the stop is done. Any other thread's stop is `stop(0)`. Pin:
`HttpHandlerTest#stoppableSeamServesJoinsAndStops`.

**A draining stop, `(%http-server-stop handle t)` / `(%http-serve-stop server t)`, lets open
exchanges end first**, for a caller that answered every request it took (the Java subset's
`HttpServing.Server.stop`). Why: the
application answers INSIDE `Handler.handle` and `dispatch` writes after it returns, so the
Java layer's count reached 0 before the bytes went out and `main`'s `server.stop(..)` cut the
last response (a latch-and-stop repro: 34 of 40 replies lost on the JVM before, 0 of 200
after). One-argument stops (`clack:stop`) still cut. `--native` needs nothing (its runner
waits); under a component the host owns the stop.

## What a stop waits for (the JDK transports)
**The transport counts what is in hand itself; the JDK's count goes wrong.** Every stop runs
the JDK's `stop(delay)` on a thread of its own (it closes the listener at once and bounds the
wait) and, each 100 ms that one is still waiting, ends it with `stop(0)` where nothing is in
hand (`RontoHttpServer`'s `StoppableServer`):
- a signal's stop and a handler's own: every task the JDK handed its executor, so a request
  from its first octet on -- half a request whose client stays takes the whole grace;
- a draining stop: only the requests the application was given and whose response has not
  ended. One still arriving would get the Java gate's 503.

**Trap, measured** (JDK 25.0.5.1, its public API alone, 2026-12-26): a JDK's `stop(delay)`,
documented to block until "all current exchange handlers have completed", waits its WHOLE delay
with nothing in hand
- where a client closes its connection as the stop is called (0 or 20 us after its answer: 3 of
  150 runs each, 50 us or more: 0 of 150; a Java program whose `/stop` handler answers, then
  stops, 30 s late: 7 of 48, now 0 of 96), or while it waits after sending part of a head (6 of
  6): the executor is handed a task that ends with no exchange;
- in EVERY later stop once one exchange ended short of a whole response: closed with no head
  sent, an upload or a body of a told length its client left, a handler that threw. A chunked
  body whose client left does not count.
An interrupt ends its wait, cutting. As it is now, a stop ends some 100 ms after the last request
at most (3,500 stops with the client closing, 10 of each other way).

Rejected, measured:
- `stop(0)` as soon as the counts are at none: it drops requests that arrived and were not
  handed over, which `stop(delay)` serves (16 kept connections asking without a pause: a request
  written before the stop unanswered in 44 to 66 of 100 stops, against 1 to 11 of the JDK's own
  and 0 to 3 as it is now);
- asking the JDK to `stop(1)` once more as the last request ends: at once where a client
  closed, but a whole second, then a cut of what came in meanwhile, where its count is wrong;
- closing the exchange after a handler that threw: rights the count only where a head was sent.
  Nothing is retained without it (20,000 cut exchanges: heap +16 KB).

Pins: `HttpHandlerTest#stoppableSeamServesJoinsAndStops` (a handler's own stop, a draining
one), `HttpHandlerTest#aGracefulShutdownStopsAcceptingAtOnceAndLetsAnInFlightRequestFinish`: half
a request and a body cut short under a grace of 30 s. The travelling classes: 39,791 -> 40,014 B.

## An exchange the application takes (the socket legs)
**On the interpreter and the JVM an application may take the exchange it is dispatched and
answer it from any thread at any time — a JDK `HttpExchange`'s life.**
`rontolisp::%http-server-take` (on the handler thread; a thread-local of
`RontoHttpServer.dispatch`) answers the exchange's `Reply`, and the transport then writes and
closes nothing of what the handler returns. `%http-server-head reply status fields streamed`:
a whole response is kept and `%http-server-finish` writes it with its length and closes the
exchange on the calling thread (or the 500 of a failed application); a STREAMED head is
`sendResponseHeaders(status, 0)` at once, each `%http-server-write` a write and a flush, the
finish the last chunk -- or, failed, a cut. The users: `%http-serve-begin`'s socket leg
(the Java subset's `com.sun.net.httpserver`) and Clack's streaming writer
(`%http-normalize-socket`, above), whose streamed head takes the exchange. `RontoHttpServer$Reply` travels. A stop by a
handler of a taken exchange cuts at once.
- **The cut is the dispatching thread's**: a JDK closes a connection with no last chunk only
  for a handler's thread that throws (measured: [java-frontend.md](java-frontend.md),
  "com.sun.net.httpserver"), so `dispatch` waits, after the handler returned, while
  `%http-server-hold reply t` counts a handler of the exchange running on another thread
  (the Java subset's executor) and its response has not ended, and throws where the reply was
  cut. A stop releases the threads still waiting.
- Pinned by `FetchSpecE2eTest#javaHttpServer` (`/stream`, `/committed`) and
  `HttpHandlerTest#stoppableSeamServesJoinsAndStops` (a held handler's cut, then a draining
  stop under 5 s).

## A request's fields apart (the two-step serve)
**`(rontolisp::%http-serve-fields env responder)` answers a request's fields as they were
sent, `((name . value) ...)` with a pair for each value of a field sent more than once; no
program that does not name it carries anything of it.** Clack's `:headers` joins such values
(its contract), and a JDK's `HttpExchange` keeps them apart, so the Java subset's server asks.
- **The socket legs**: `%http-server-fields reply`, the list `RontoHttpServer.dispatch` read
  the request into, kept in the `Reply` (no copy; the JDK server's names, `X-probe`).
- **One stack**: the environment's `:fields`, the alist of the raw tuple `%http-make-env`
  builds the table from -- the host's own under `wasmtime serve`, a reactor's envelope's
  object (joined by its host already). `--native`: the runner's head has a member `fields`,
  every field a pair `[name, value]` as it arrived, **only when a name repeats** (so every
  other head is the bytes it was), and `%http-serve-apart` puts them into the tuple; it is
  no key of the reactor envelope (`ReactorEnvelope.REQUEST_KEYS`), the native leg reads it.
- **Who carries it**: the function, the key and the native leg's read are under the reader
  feature `rontolisp-fields-apart`, which is the libraries' read's alone
  (`HttpServeLibrary.serving`: the target's features plus it where the program names
  `%http-serve-fields`, asked before the splice, whose own defun names it; the interpreter
  always). No target has it and no program's `*features*` lists it. Why not a 16th key of
  the environment: every served program of every language would build the fields a second
  time per request, for one adapter. Trap, measured: the defun spliced unconditionally
  changed a Lisp `%http-serve` program's bytes on every target (the library's defuns reach
  the backend, which shakes bodies, not what they intern: reactor +27 B).
- Pins and sizes: [java-frontend.md](java-frontend.md), "com.sun.net.httpserver".

## A binary response body is byte-exact — everywhere but one named place
**An `(unsigned-byte 8)` response body reaches the wire as the octets it holds, on every
transport that writes the wire.** Carry the octets, do not render them. `--component` stages
raw bytes into a `list<u8>` (`WasmComponentImportCompiler.emitStageBytesParam`, `.kb/wit.md`,
"The settled type mapping"); the reactor uses the byte-shaped `env.writeResponseBody` sink.
- Tests assert RAW response bytes (the text spelling passes on a double-encode):
  `ServedOctetBodyFixture` ("Response contract").
- **The one exception, deliberately**: the reactor envelope's NO-SINK arm renders octets as the
  TEXT their UTF-8 bytes spell (its head is a JSON string); a host wanting binary registers
  `env.writeResponseBody`. Decode, not one-char-per-octet (which doubled every octet >= #x80).
  Stays while the envelope's `"body"` key is a JSON string.
