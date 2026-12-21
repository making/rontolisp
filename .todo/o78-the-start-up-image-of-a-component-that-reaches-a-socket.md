# The start-up image of a component that reaches a socket

Difficulty: Medium

## Why

A component at `--optimize=closed` waits for its sockets on the stack of one thread
(`.kb/java-frontend.md`, "One thread of a component"), so a served application over JDBC is
compiled like one without. Its start-up still runs where each instance starts: the run where the
program is compiled declines for every program `SocketsLibrary` splices.

Measured 2026-12-21 (a served program whose `main` asks a peer through a socket before it starts
its server, `--component --optimize=closed -Drontolisp.startup-image=true`): `warning: the start-up
runs where the component starts, not where it is compiled: a form after the entry is no
definition: RONTOLISP::%SOCK-FLUSH-ALL`; the module is the same bytes with the option and without
(236,977) and answers alike. The form is the flush of what is buffered at the program's end
(`SocketsLibrary.process` appends it after the program), which `StartupImage` refuses before the
run starts (`.kb/startup-image.md`, "A component").

What the image is worth where it applies: Boot's first request 5.7-5.8 s -> 0.28-0.37 s, 5,569,096
-> 5,191,294 B (the same file).

## Plan

1. Measure first what a start-up that opens a connection does in the run once the trailing form
   is not what declines it: where the run ends (the first `wasi:sockets` member, the swap of
   `%java-in-wait-set`), and whether a start-up that only builds its application -- a
   `DataSource` made, no connection opened until a request -- runs to its end. A Spring Boot
   application with a JDBC `DataSource` is the case that matters; write its numbers into
   `.kb/startup-image.md`.
2. If the run can end before the first socket is made: let the flush at the program's end pass
   (nothing is buffered where no socket was made in the run; an image is declined where one was),
   and pin it by a served program of `StartupImageTest` or `java-http-server-spec.yaml`.
3. Else record why not and close.
