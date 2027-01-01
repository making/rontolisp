# usocket:socket-server and the waits destroy-thread ends: evidence

What `usocket-server.lisp` and `SocketSupport` answer beyond the published documents, each
measured as a black box. `.kb/tcp-sockets.md` ("`socket-server`") and `.kb/threads.md` state the
decisions.

## Upstream (`sbcl/`)

usocket 0.8.9, its system `usocket-server`, and bordeaux-threads 0.9.4 (Quicklisp) on SBCL 2.2.9;
`setup.lisp` loads them and `p` prints a form beside its values or its condition.

- `probe1`: the lambda list, `*remote-host*`/`*remote-port*`/`*server*` unbound outside a server,
  the two values of `:in-new-thread`, the thread's name, a handler's arguments.
- `probe2`: what ends a server -- a handler's error reaches the caller of a server in the calling
  thread, ends one in a thread of its own (`join-thread` signals it) and only the connection of a
  `:multi-threading` one; a closed listener serves one more connection, then the accept fails.
- `probe3`: peers that go away: half a line, no word, a reset while the handler reads, a reset
  before the accept, a reset while the handler writes; a `throw` out of the handler.
- `probe4`: a port in use, `:protocol`, the hosts, `:element-type`, the two example handlers, an
  undefined handler, `:multi-threading` in the calling thread.
- `oracle-calling`, `oracle-threads`: the two programs of `UsocketServerFixture` (written to
  `../fx/`), whose expected output these are; the threads program's last line is rontolisp's alone
  (`#-sbcl`).

## The JDK (`jdk/`, GraalVM 25)

`ServerSocket` and `Socket` document that an interrupt of a virtual thread closes the socket it
waits on, and nothing of a platform thread's, which is the interpreter's.

- `ChProbe`: accept, read and write under an interrupt, a close and a limit, on a platform and a
  virtual thread, of a plain socket and of a channel's: the plain socket's messages are what the
  JVM output prints, so the interpreter keeps plain sockets and closes them itself.
- `StatusProbe`: the interrupt came before the operation: one that must wait fails with `Closed by
  interrupt`, one that need not goes on.
- `SubProbe`: a `ServerSocket` subclass over the documented `implAccept`, and a connect after
  `InetAddress.getByName`, answer as the plain classes do, but for an accept on a listener closed
  before it.
- `TlsProbe` (a self-signed `ks.p12`: `keytool -genkeypair -alias key -keyalg EC -storetype PKCS12
  -keystore ks.p12 -storepass changeit -dname CN=localhost`): a server-mode socket over an accepted
  one (`SSLSocketFactory.createSocket(Socket, InputStream, boolean)`) answers as an
  `SSLServerSocket`'s own.
