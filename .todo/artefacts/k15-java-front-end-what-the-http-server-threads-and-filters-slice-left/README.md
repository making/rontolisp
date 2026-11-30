# k15 artefacts

Programs written here; run 2026-11-30 under JDK 25.0.5.1 (`java X.java`, output in `X.out`)
and wasmtime 51.0.0. Nothing of a JDK's source or documentation text is in them
(`.kb/java-frontend-provenance.md`).

## cut/: how a body in chunks ends on a JDK

`Cut.java` reads the raw bytes of each way a program can end a body in chunks
(`sendResponseHeaders(200, 0)`, a chunk `sent`, a flush), a raw client reading until the
connection closes or 2 s pass:

| Path | JDK |
|---|---|
| `/handler-closes` | the last chunk; keep-alive serves the next request |
| `/handler-throws-runtime`, `/handler-throws-io` | the head and `4\r\nsent\r\n`, then the connection closed, no last chunk |
| `/handler-returns-open` | the head and the chunk, then nothing (open) |
| `/handler-waits-then-throws` (another thread wrote, the handler threw) | closed, no last chunk |
| `/handler-throws-after-a-close` (another thread closed, then the handler threw) | the last chunk; keep-alive serves the next request |
| `/other-closes`, `/other-closes-the-body` (after the handler returned) | the last chunk |
| `/other-closes-the-request-body`, `/other-throws`, `/wrapped-close-kept` | open |

Nothing on standard error in any case (`Cut.err` empty).

`Stop.java`: `stop(3)` takes 0 ms with a handler still running whose exchange is closed, and
3,000 ms with an exchange open (its handler running or returned) and once a handler threw,
after a head in chunks or before any head.

`Closed.java`: once a handler threw after a head in chunks, closing its exchange from another
thread -- `close()`, or the body's `close()`, 300 ms later, or the server's executor as soon as
the task it was handed returned -- sends nothing more (the client read 93 bytes ending
`4\r\nsent\r\n`, then the close) and `stop(3)` takes 0 ms; left alone, 3,000 ms. The
executor's close repeated 50 times: 50 the same.

## serve/: when a thread main put to sleep goes on

`Sleeper.java` starts a daemon thread sleeping 300 ms and serves `/when`.
`Sleeper.jdk.out`: the sleeper woke at 304 ms with no request. `Sleeper.serve.out`
(`wasmtime serve`, `--component`): nothing printed in the 3 s before the first request; the
first request answered at once, and the sleeper woke 301 ms after `main` began, which the
request started. `LongSleeper.serve.out`: the same program sleeping 2.5 s (`Thread.sleep(2500)`,
the class renamed by `sed`): the first request answered at once, the sleeper woke at 2,501 ms,
and a request 4 s later reached a new instance (`asked at 0 ms`).

## fields/: a field sent twice

`Twice.java` (`Twice.out`): `X-A: 1` and `x-a: 2` are two values `[1, 2]`; `X-B: a, b` one
value; two `Cookie` lines two values; the names as a JDK keeps them (`X-a`, `X-b`).
