# n83. A call on an abstract class reads the arms of classes never made

Difficulty: High

A program with no server that names any member of `rontolisp.internal.HttpServing` (as
`Headers.of` does, or `SimpleFileServer.createOutputFilter`'s filter run by the program) and
calls a method on `HttpExchange` -- an exchange of its own class -- does not compile to a
Preview 1 module:

    rontolisp::%FUTURE-SETTLE requires an async program compiled with the state machines

Measured 2026-12-05 (`.kb/java-frontend.md`, "SimpleFileServer"): the call's dispatcher reads
the arm of `HttpServing.Exchange`, a class nothing made, so its `sendResponseHeaders` and
`close` are lowered with the transport's natives, the server's monitors and the futures of a
`--native` exchange. The same program compiles where the target has the state machines
(the component) or a server is made (its serve leg brings them).

`lowerReached` reads only the MADE classes for `%string`, `%equals`, `%hash`, `%class-name`
and interface tests; a method's dispatcher reads every class of the files reached.

## What to make

Read a method dispatcher's arms off the made classes too (a first instance lowers the
program again, as for the others), or decide why not with numbers: the sizes of the corpora
and examples before and after, and what a program of an abstract library class
(`InputStream`, `HttpExchange`) loses.

## Done when

java-spec's `a-file-handler-answers-each-request-as-the-directory-has-it` can run its
exchange through `SimpleFileServer.createOutputFilter` and `Headers.of` on every leg.
