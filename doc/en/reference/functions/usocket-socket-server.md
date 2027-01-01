# usocket:socket-server

`(usocket:socket-server host port function &optional arguments &key in-new-thread multi-threading name element-type reuse-address protocol timeout max-buffer-size)`

Listens on `host` and `port` and calls `function` with the stream of every
connection, followed by `arguments`. Each connection is closed when the handler
returns. This is upstream usocket's server (its system `usocket-server`).

A handler finds its peer in two variables, which are unbound outside one:
`usocket:*remote-host*`, a vector of four or sixteen octets, and
`usocket:*remote-port*`.

```lisp
(defun greet (stream greeting)
  (write-line (format nil "~A, ~A from ~S!" greeting (read-line stream) usocket:*remote-host*)
              stream))

(multiple-value-bind (thread listener)
    (usocket:socket-server "127.0.0.1" 0 #'greet '("Hello") :in-new-thread t)
  (unwind-protect
      (usocket:with-client-socket (socket stream "127.0.0.1" (usocket:get-local-port listener))
        (write-line "rontolisp" stream)
        (read-line stream))
    (rontolisp:destroy-thread thread))) ; => "Hello, rontolisp from #(127 0 0 1)!"
```

- **In the calling thread** (the default) the call serves one connection after
  another and does not return. It is left by what leaves a handler -- an error, a
  `throw` -- or by the handler closing the listener, `usocket::*server*`.
- **`:in-new-thread t`** serves in a thread of its own, named by `:name` (default
  `"USOCKET Server"`), and returns that thread and the listener once it listens.
  End it with `rontolisp:destroy-thread` (or `bt2:destroy-thread`) of the thread, or
  `usocket:socket-close` of the listener. An error in a handler ends it too, and
  `join-thread` signals that error. Its thread is a daemon: a program whose last form
  starts a server has to wait for it, with `join-thread`.
- **`:multi-threading t`** calls the handler in a new thread for each connection, so
  one may wait while others are served. An error then ends its own connection only,
  and is reported on `*error-output*`. It combines with either of the above.

However a server ends, its listener is closed. A program that has loaded
`bordeaux-threads` (the built-in system `usocket-server` does) gets threads of that
library's, which `bt2:all-threads` lists.

`:element-type` and `:reuse-address` are accepted and ignored, as by
[`usocket:socket-listen`](usocket-socket-listen.md), and `:timeout` and
`:max-buffer-size` are a datagram server's. `:protocol :datagram` (UDP) signals an
error.

Two example handlers come with it: `usocket:default-tcp-handler` writes
`Hello world!`, and `usocket:echo-tcp-handler` writes every line back until the
peer closes.

## Backend support

- **Interpreter** and **JVM**: full support.
- **WASM component** and **native executable** (`--native`): a server in the calling
  thread. A module runs one thread, so `:in-new-thread` and `:multi-threading` signal
  an error before anything listens.
- **WASM Preview 1**: no sockets; the call signals an error.
- **Browser playground**: not supported.
