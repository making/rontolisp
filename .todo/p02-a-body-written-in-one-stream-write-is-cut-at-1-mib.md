# A body written in one stream write is cut at 1 MiB

Difficulty: Medium

Measured 2026-12-23 (wasmtime serve 51.0.0 and Spin 4.3.0, the same component): a served
Lisp handler answering `(list 200 nil (list (make-string 8000000 :initial-element #\b)))`
sends status 200 and 1,048,576 bytes of body, and the client cannot tell the body was cut
(`curl -w '%{size_download}'`). `%http-write-body` (http.lisp) makes one
`%http:body-stream-write`; its wrapper (`WasmComponentImportCompiler.emitStreamWrite`)
answers the count the host took in that rendezvous, and the host takes at most 1 MiB of
one write. The caller ignores the count and drops the writable end.

`.kb/java-frontend.md` ("A call started") reads "one write of 1 MiB was taken whole" as
"a write waits for the host's read": true up to 1 MiB, not past it.

Plan:

1. A failing test first: a served body past 1 MiB, read back whole (extend
   `WasmLispCompilerIntegrationTest#httpHandlerServesUnderWasmtimeServe` or the served
   corpus), and a fetched request body past 1 MiB.
2. Decide where the rest is written: the wrapper writing again from where the host stopped
   until all is taken or the reader is gone (every caller at once, no re-staging), or each
   caller looping over the count. Callers: http.lisp's served and fetched bodies, Clack's
   streaming writer, the Java subset's `OutputStream` of a started call, the TCP and TLS
   writes, a program's own `<alias>-write`.
3. Measure what a host does with a writer that waits: Spin and wasmtime serve, a client
   reading slowly.
