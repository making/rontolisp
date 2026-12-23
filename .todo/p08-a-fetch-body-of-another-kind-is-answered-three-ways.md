# A `fetch` `:body` that is neither a string nor a simple octet vector is answered three ways

Difficulty: Low (closing it is all that is left)

**Done 2026-12-24 by claude-opus-5-6**: both steps of the plan and the exit below. Left: this file's
removal, a commit of its own, and the row in `.todo/history/2026-12.md` (`completed`). What it found
beside it has items of its own: p17 (served bodies), p18 (`fetch`'s other options), p19 (the size of the
octet vector test).

As it was, measured 2026-12-24, a POST to a local origin, one program a body:

| `:body` | interpreter | JVM | component | `--native`, `--host-fetch` |
| --- | --- | --- | --- | --- |
| octets with a fill pointer, adjustable, displaced | signals | signals | trap | sent |
| a general vector, a list | signals | signals | trap | signals |
| `42`, a character | signals | signals | signals | signals |
| a symbol | signals | its name is sent | signals | signals |

The trap is `cast failure`, which no handler sees. The JVM's report is "the value is not of the
expected type" and the component's `LENGTH: The value 42 is not of type SEQUENCE`: neither names
`fetch` or `:body`.

Plan:

1. The table's rows as a case of `fetch-spec.yaml`, on its four legs.
2. Each leg sends any `(vector (unsigned-byte 8))` and signals at the call for the rest, naming both
   kinds, as `%host-fetch-octets` (`HostFetchLibrary`) does: `Environment.fetchBody`,
   `JvmFetchRuntimeBuilder`, `%fetch-send` in `http.lisp`. That function is 370 B of a reactor, so
   about as much of a component that fetches.

Exit: the four legs answer alike, `.kb/fetch-http.md` ("The request body", "Not pinned") says so.
