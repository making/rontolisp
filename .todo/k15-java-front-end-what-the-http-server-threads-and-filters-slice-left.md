# k15. Java front end: what the HTTP server's threads and filters slice (k11) left

Difficulty: High

**Important -- licence and naming: read `.kb/java-frontend-provenance.md` before writing
anything.** No JDK jar, source, Javadoc text or test is copied or translated; a behaviour is
matched by running a program under a JDK.

State (2026-11-30, `.kb/java-frontend.md`, "com.sun.net.httpserver"): a body in chunks goes
out as it is written on the interpreter, the JVM and under `wasmtime serve`, and a handler
that throws after the head cuts it short there as a JDK does ("The socket legs' cut");
`--native` and a reactor send a response whole by their framing (the runner's
`Content-Length`, the envelope's one JSON string). An instance under `wasmtime serve`
starts for a request, never before one (measured, nothing left to make). What
`deviations.md` ("The HTTP server") still states:

- **The values of a field sent more than once** are one value joined by `, `. JDK 25 keeps
  them apart: `X-A: 1` and `x-a: 2` are `[1, 2]`, `X-B: a, b` one value
  (`.todo/artefacts/k15-*/fields/Twice.java`). The Java subset reads the fields off Clack's
  environment (`%java-http-request-fields`, `:headers`, joined on three backends:
  `%http-headers-table`). Needed per leg: the interpreter and the JVM have them apart in
  `RontoHttpServer.Request.headers` (the taken `Reply` could hand them over, a seam of the
  socket legs alone); the component in the raw tuple `%http-serve-responding` builds the
  environment from; `--native` joins them in the runner (`serve.rs` `head_json`, an object by
  name), which would send pairs; a reactor's host `Headers` joins them (the fetch standard),
  so it stays a deviation there. Weigh against adding a key to Clack's environment, which
  every served program of every language would build.
- **What a served program costs on wasm.** Every one is lowered resumable and carries the
  scheduler, the monitors and the resume bodies (k11: the `hello` server's component 374,807
  -> 432,210 B, `--native` 7,199,696 -> 8,046,832). Not measured: lowering resumable only a
  program whose handlers or `main` can wait, with a plain call of the handler otherwise (the
  executor's hand-over is what reaches `wait` in every program).
- **Not there**: `HttpsServer` (`.todo/050`); `SimpleFileServer` -- its premise changed:
  the subset has `java.nio.file` (k86), so measure what a JDK answers (the listing, the types,
  the refusals, the output filter's lines) and what each target's files allow (a reactor has
  none); `InetAddress.getLocalHost`; an address of sixteen octets; any name lookup.

Decided (2026-11-30): **a second server stays refused by name** -- under `wasmtime serve`
the host binds one address and calls one exported handler, so two servers of one component
could not be told apart; the JVM's one handler slot (`.kb/clack.md`) could be lifted, the
component's cannot.

## Done when

Each item is made, or measured and decided with the numbers in `.kb/java-frontend.md`.
