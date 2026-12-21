# An HTTP client on one thread of a component: what is left, the sockets

Difficulty: High

Done 2026-12-21: at `--optimize=closed` a component waits for a reply of `java.net.http` on the
stack, bounded by the first of the reply, a deadline below, a resting thread's time, the patience
and thirty seconds after a thread below could go on; past one it is refused by name
(`.kb/java-frontend.md`, "One thread of a component"). `java-http-spec`'s programs and
`java-http-server-spec`'s `server` and `async-handlers` run on `component-closed`.

Left: a program that reaches a socket's connect, accept or read still keeps its threads'
scheduler there (`JavaLibrary.waitsForItsHost`, `CompileFrontend.readForAComponent` reads it
again at `size`, with a note): `java-http-server-spec`'s `peers` and java-socket-spec.

Plan:

1. A socket's waits as a reply's steps (`%java-reply-in`): the connect, the accept and each read
   started on `%java-wait-set` and waited for there with the same bounds, a read deadline
   (`SO_TIMEOUT`) the thread's own. A program that serves itself (a thread accepting, `main`
   connecting) needs the accepting thread to run above the connect's wait: what the socket
   corpora's programs do, measured first.
2. `peers` and java-socket-spec on `component-closed` (a leg of `javaSockets`), then
   `waitsForItsHost` and the read again go. Byte-identical: every component reaching no socket.
