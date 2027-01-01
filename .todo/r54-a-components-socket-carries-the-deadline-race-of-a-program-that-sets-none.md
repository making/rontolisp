# r54. A component's socket carries the deadline race of a program that sets none

Difficulty: Medium

`sockets.lisp`'s `%sock-fill` and `%tcp-accept-f` race a read and an accept against a
`rontolisp:wait-for` timer under the entry's deadline (`.kb/tcp-sockets.md`, "Read deadlines"),
whether or not the program can set one. Measured 2027-01-02 by taking the race, the withdrawal and
`Read timed out` out of the two (raw / `gzip -9`):

| program | default | `--optimize=size` |
|---|---|---|
| the accept loop by hand (`usocket`, `.kb/tcp-sockets.md`, "`socket-server`") | 74,215 / 31,292 -> 71,914 / 30,351 | 53,807 / 27,626 -> 52,168 / 26,343 |
| a client (`tcp-connect`, a line each way) | 72,197 / 30,016 -> 70,296 / 29,133 | 52,015 / 26,120 -> 50,750 / 25,414 |
| an echo server (`tcp-listen`, `tcp-accept`) | 78,621 / 33,031 -> 76,323 / 32,109 | 56,206 / 28,205 -> 54,504 / 27,397 |

## Plan

- The two arms under one more feature of the library read, as the TLS pace is
  (`SocketsLibrary.TLS`), for a program that can set a deadline: `tcp-set-timeout`,
  `(setf usocket:socket-option)`, the TLS client (its handshake honours the deadline), the Java
  subset's `setSoTimeout` and a connect with a limit, and each of them as a function value or a
  symbol the program calls.
- **The trap**: `usocket.lisp` is spliced whole ahead of `SocketsLibrary.process`, and its
  `(setf socket-option)` names `tcp-set-timeout`; the pruner runs later. The question is the
  program's before that splice (as `UsocketLibrary` asks for `*remote-host*`), not the spliced
  program's.
- `WaitForLibrary`'s trigger is any usocket, tcp or client-TLS reference, for this race: it has to ask
  the same question, or the component keeps the clock import.
- A program with a deadline stays byte-identical; the tests are `UsocketWaitFixture` and
  `WasmLispCompilerIntegrationTest#componentTcpReadDeadlineListenProbeAndWithdrawnReads`, and
  `StdinLibraryTest` for which reading a program is given.
