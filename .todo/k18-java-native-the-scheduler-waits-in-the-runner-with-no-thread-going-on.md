# k18. Java front end, `--native`: a request is taken only where no thread can go on

Difficulty: Medium

**Important -- licence and naming: read `.kb/java-frontend-provenance.md` before writing
anything.**

State (2026-11-30, `.kb/java-frontend.md`, "A reply waited for among the threads on
--native"): a thread waiting for a reply waits among the others, and where no thread can go
on the scheduler waits in the runner for a reply's end, a socket and the server's next
request at once. The `waiting` program and a `main` asking its own server run on the native
leg (`java-http-spec.yaml`'s `waiting` and `own`), and the client's deviation is gone. What
is left is the server's: `doc/*/java/deviations.md`, "The HTTP server", "A `--native`
executable takes the next request where no thread can go on".

- **The server is asked only where no thread can go on**: `%java-http-turn`'s serving
  closure, which `%java-thread-finish` calls. So a thread that goes on without waiting -- a
  loop taking its turns included -- holds the next request back until it waits. Measured
  (2026-11-30): a daemon incrementing an `AtomicLong` in a loop kept every later request out
  (curl gave up after 5 s); JDK 25 answered at once. A component lets the host in at a turn:
  `%java-thread-others` counts the host as another thread while a server runs.
- A handler that waits already lets the next request in: two requests to a handler sleeping
  500 ms took 0.51 s with an executor and 1.02 s without (JDK 25: 0.60 / 1.12 s).

What it takes, as far as k18 read it (nothing measured):

- A turn asks the runner in `%java-thread-due`'s look with no time
  (`(funcall %java-polling 0 nil)`). While a server runs, that look could take a request
  that has arrived: its thread joins the line, so `%java-thread-others` answers t and the
  turning thread lets it in. Needed: a poller while a server runs and no thread waits for a
  socket or a reply; the pollers' look taking the request, through a function the server's
  start sets (so that a socket program reaches nothing of the server); and the take running
  inside a thread's turn, which runs only the transport's glue (`%java-http-request` makes
  the request's own carrier and swaps the task).
- Weighed: an arm reading `%java-serving` in `%java-thread-others` or `%java-thread-finish`
  changes every threaded native module, server or not; the look through `%java-polling`
  changes only the served ones.
- Cost to measure: one look at the server (`awaitRequest(server, 0)`, two system calls) at
  every turn while a server runs, a turn coming every 1,024 rounds of a loop; then the
  native leg of `java-http-server-spec.yaml` whole, whose logs may depend on when a request
  is taken.

## Done when

A thread turning in a loop lets a `--native` server's next request in (a case of
`java-http-server-spec.yaml` on the native leg), and the bullet is out of
`doc/*/java/deviations.md` -- or the numbers say why not, in `.kb/java-frontend.md`.
