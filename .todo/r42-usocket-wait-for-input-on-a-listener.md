# r42. usocket:wait-for-input on a listening socket

Difficulty: Medium

Measured 2027-01-01: hunchentoot (with easy-routes over it) loads on the interpreter and compiles for
the JVM as shipped, and its acceptor thread ends at the first step of its loop:

```lisp
(usocket:wait-for-input listener :ready-only t)   ; hunchentoot's accept-connections
;; LISTEN expects an input stream, got: 3
```

`usocket:wait-for-input` (`usocket.lisp`) asks `cl:listen` of every socket, and a listener's handle is
no input stream (the component answers nil for it, so there the wait never ends). Upstream's answers
once a connection can be accepted. `socket-server`-like loops elsewhere spell the same call.

## Plan

A readiness question for a listener, asked by the function's own poll where the handle is one (a helper
defun's `listen` skips the check of a closed stream, `.kb/error-handling.md`), with no accept:

- interpreter: a selectable or timed accept of `Environment`'s `tcp-accept` listener (a connection
  taken while asking is kept and handed to the next `tcp-accept`);
- JVM: the same in `JvmSocketRuntimeBuilder`'s `_tcpAccept`;
- component: `sockets.lisp`'s accept stream probed the way `listen` probes a connection (a read
  started and withdrawn, `.kb/tcp-sockets.md`);
- `--native`: `runner-sockets.lisp`.

Size: nothing for a program that does not name `wait-for-input`; the sites in
`size-report` that use usocket (none of the rows) and cl-postgres's are the ones to measure.

Test first: extend `UsocketWaitFixture` (all four run it) by a listener: a wait with a timeout and no
peer answers no ready socket, and one after a `socket-connect` answers the listener, whose
`socket-accept` then gives that connection.

After it hunchentoot stops at its own guard, not at ours: `set-timeouts.lisp` ends in
`#-(or :clisp ... :sbcl ...) (not-implemented 'set-timeouts)`, a list of implementations.
Whether a program may pass it (`:read-timeout nil :write-timeout nil` still calls it) is to be
decided there; with that function defined away by the program the probe is
`GET /hello?name=bob` over `usocket:socket-connect`, SBCL answering `Hey bob!`.
Pages that say what the wait takes: `doc/{en,ja}/guides/tcp-sockets.md`,
`doc/{en,ja}/reference/functions/usocket.md`.
