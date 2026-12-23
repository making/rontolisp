# k18. Java front end, `--native`: a request taken at a thread's turn (a socket wait left)

Difficulty: Medium

**Important -- licence and naming: read `.kb/java-frontend-provenance.md` before writing
anything.**

State (2026-12-23, `.kb/java-frontend.md`, "A reply waited for among the threads on
--native"): a `--native` module with a server started and no thread waiting for a socket
or a reply sets `%java-polling` to `%java-server-poll` (`%java-http-turn`'s start; the
take is `%java-taking`, `%http-serve-step server 0`; both nil at stop). At a thread's
turn `%java-thread-due`'s look takes a request that has arrived: its thread joins the
line of threads that can go on, so the turning thread lets it in. Replies keep the
server poller dispatching (`%java-suspending-http-reply` leaves a non-nil
`%java-polling`). Measured (linux-x86_64): a daemon incrementing an `AtomicLong` in a
loop answered requests in 1 ms (10 at once in 0.28 s); a second request arriving during
a handler's 0.5 s origin wait was answered in 0.39 s. `java-http-server-spec.yaml`
`turning` passes on the native leg (timed out before) and skips reactor and the closed
legs (reasons in its `skip`). The `--native` bullet in `doc/*/java/deviations.md` is
rewritten to what still holds.

Left: a thread waiting for a socket. `%java-socket-ready` sets `%java-polling` to
`%java-socket-poll`, and `%java-socket-poll` restores `%java-replying` or nil when the
socket wait ends; the server poller is not set again. So while a thread waits for a
socket a turn takes no request, and after any socket wait in a served program a loop
turning in the program holds requests back until no thread can go on (measured: a
300 ms socket read in a daemon, then GET /hello timed out after 4 s). Changing
`%java-socket-ready`/`%java-socket-poll` changes socket-waiting modules' bytes, which
this work kept byte-identical when the program serves nothing. What it takes:

- a per-program read-time feature of java.lisp for programs that serve (as
  `JavaLibrary.usesGroups` does for `rontolisp-java-groups`), restoring the server
  poller (or taking a request) in the socket wait's look and end only for served
  programs; or
- a measured decision to accept the growth in socket modules and change the socket
  pollers everywhere.

Sizes of the part done (native executable bytes, precompiled module bytes in its
trailer): `turning` 6,409,200 / 2,946,616 -> 6,413,432 / 2,950,848 (+4,232), the
server-spec `server` module 4,887,464 -> 4,887,560 (+96). Byte-identical: `waiting`
2,407,448, socket `threads` 2,293,816, a threads-only program 644,168, and Preview 1,
component, Worker and `.class` outputs of `turning`.

## Done when

A thread turning in a loop lets a `--native` server's next request in even after a
thread has waited for a socket (a case of `java-http-server-spec.yaml` on the native
leg), with socket-waiting modules without a server still byte-identical, and the
remaining sentence out of `doc/*/java/deviations.md` -- or the numbers say why not, in
`.kb/java-frontend.md`.
