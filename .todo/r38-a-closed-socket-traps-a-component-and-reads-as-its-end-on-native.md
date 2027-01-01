# r38. A closed socket traps a component and reads as its end on --native

Difficulty: Medium

`.kb/error-handling.md` ("A closed stream and a stream of the wrong direction") has every
operator refuse a closed stream on all four backends. A socket on the wasm targets does not.
Measured 2027-01-01 on 82a46cdfcc, each operator alone on a socket the program had closed,
under `(handler-case ... (error (c) (princ-to-string c)))`:

| operator | interpreter, JVM | component | `--native` |
|---|---|---|---|
| `read-line`, `read-char`, `read-byte` | `#<STREAM> is closed` | trap, `unreachable` | end of file |
| `write-line` | `#<STREAM> is closed` | trap, `unreachable` | answers the string, nothing is sent |
| `listen` | `#<STREAM> is closed` | the error of a stream without a probe | the same error |
| `tcp-peer-address` | expects a connected socket handle | nil | as the interpreter |
| `tcp-set-timeout` | expects a socket or listener handle | nil | as the interpreter |
| `tcp-accept` (a closed listener) | expects a listener handle | nil | as the interpreter |

The trap ends the module: a server whose handler writes after it closed its stream takes every
other connection with it, where the interpreter and the JVM signal a `stream-error` the handler can
catch.

Plan: a failing test first (`componentTcp*` in `WasmLispCompilerIntegrationTest`, `NativeTcpTest`,
with the interpreter's answers), then the refusal at the socket libraries' own dispatch
(`sockets.lisp`, `runner-sockets.lisp`), whose table no longer has the handle; a program without
sockets stays byte-identical. Measure what the check adds to a socket loop (a component of 74,879
bytes today).
