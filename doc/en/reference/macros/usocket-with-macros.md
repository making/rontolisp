# usocket:with-client-socket usocket:with-connected-socket usocket:with-server-socket usocket:with-socket-listener usocket:with-mapped-conditions

`(usocket:with-client-socket (socket-var stream-var host port &rest connect-args) body...)` --
`(usocket:with-connected-socket (var socket-form) body...)` --
`(usocket:with-server-socket (var socket-form) body...)` --
`(usocket:with-socket-listener (socket-var host port &rest listen-args) body...)` --
`(usocket:with-mapped-conditions (&optional socket host) body...)`

The usocket convenience macros. The first four bind a socket for the extent of
the body and close it afterwards. `with-client-socket` connects (passing
`connect-args` through to `usocket:socket-connect`) and additionally binds
`stream-var` to the socket's stream (pass `nil` to skip that binding);
`with-socket-listener` listens (passing `listen-args` through to
`usocket:socket-listen`); `with-connected-socket` and `with-server-socket`
(aliases in this shim) wrap an existing socket form such as a
`usocket:socket-accept` call.

```lisp
(usocket:with-socket-listener (listener "127.0.0.1" 0)
  (usocket:with-client-socket (client stream "127.0.0.1" (usocket:get-local-port listener))
    (write-line "ping" stream)
    (usocket:with-connected-socket (server (usocket:socket-accept listener))
      (read-line server)))) ; => "ping"
```

The expansion wraps the body in
[`unwind-protect`](../special-forms/unwind-protect.md), so the socket is
closed on **every** exit -- normal return, an error signaled inside the body,
or a `return`/`return-from` (usocket proper's semantics). Like
`rontolisp:with-arena`, these are built-in macro expansions, so they cannot be
passed to `funcall`/`apply`.

`with-mapped-conditions` runs the body with the implementation's socket
conditions signaled as usocket's: a read past the socket's `:receive-timeout`,
elsewhere an ordinary `error`, signals `usocket:timeout-error` here. Any other
condition goes on unchanged -- the socket operations signal
`usocket:socket-error` themselves. `socket` and `host` are accepted and unused.

```lisp
(usocket:with-socket-listener (listener "127.0.0.1" 0)
  (usocket:with-client-socket (client stream "127.0.0.1" (usocket:get-local-port listener))
    (setf (usocket:socket-option client :receive-timeout) 0.1)
    (handler-case (usocket:with-mapped-conditions (client) (read-line stream))
      (usocket:timeout-error () :timeout)))) ; => :TIMEOUT
```

## Backend support

- **Interpreter**, **JVM**, **WASM component** and **native executable**
  (`--native`): wherever the underlying socket functions work (the expansion is
  shared by all backends).
- **Browser playground**: not supported.
