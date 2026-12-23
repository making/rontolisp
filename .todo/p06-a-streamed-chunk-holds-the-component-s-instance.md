# A streamed chunk holds the component's instance

Difficulty: Medium

A body a served component is given whole is written a piece at a time with an await
between, so a client that reads slowly holds up nobody (`.kb/wasi-component.md`, "A wait
in a wrapper holds the instance"). A chunk of a streamed response is not: Clack's writer
and the Java subset's `HttpExchange` body (`write0`) go through `%http-write-chunk`
(`http.lisp`), which waits inside the wrapper. Measured 2026-12-23, 20,000,000 octets
written in chunks to a client that takes 4,000,000 a second, five requests sent beside it
from 0.4 to 2.4 s: answered 3.69 to 1.69 s later on wasmtime serve 51.0.0, 4.05 to 2.05 s
on Spin 4.3.0, when the body had ended.

Plan:

1. The Java subset first: a thread of a component that runs its threads as coroutines can
   wait for the piece's future (`(%http:body-stream-write-from writable chunk at nil)`) as
   it waits for a reply, so `write0` need not hold the instance. One whose threads take
   turns on the stack (`--optimize=closed`) cannot. Measure the size of what every served
   Java component would carry for it.
2. Clack's writer is called by an application's function, no coroutine: a function that
   answered a future (`async-lambda`) could await a writer that answers one. Decide
   whether that is worth a contract Clack does not have.
3. A failing test first: the `/slow` leg of
   `WasmLispCompilerIntegrationTest#httpHandlerServesResponseLargerThanIoChunkUnderWasmtimeServe`,
   with a streamed body.
