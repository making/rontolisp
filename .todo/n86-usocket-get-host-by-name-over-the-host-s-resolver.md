# n86. usocket's get-host-by-name over the host's resolver

Difficulty: Medium

`usocket:get-host-by-name` renders its designator through `host-to-hostname` instead of
resolving (`.kb/tcp-sockets.md`, "The usocket shim"), because rontolisp had no name
resolution primitive. It has one now on the interpreter, the JVM, a component and a
`--native` module: `rontolisp::%host-lookup` (a list of octet vectors, four-octet ones first,
or the host's words of why there are none; `.kb/java-frontend.md`, "java.net's names and
addresses of sixteen octets"). The kb's trigger ("return upstream's real vector quad there")
is met.

What a real answer has to keep:

- An address in numbers and `localhost` answer without the resolver: a component asks
  `wasi:sockets/ip-name-lookup`, which wasmtime refuses every text without
  `-S allow-ip-name-lookup=y`, literals too, and clack's normalize step
  (`(host-to-hostname (get-host-by-name address))`) runs in every clack program.
- `host-to-hostname` renders a vector of four only: sixteen octets need the JDK's text.
- A name of no address signals `ns-host-not-found-error`, as upstream does.
- A Preview 1 module and a reactor have no resolver (`%host-lookup` is a call-time error
  there; the Java subset answers a text of its own in `java.lisp`).
- `SocketsLibrary` splices the resolver's defuns only where a program names them
  (`withoutResolver`): a usocket program that calls `get-host-by-name` will carry them,
  measure the sizes (a clack component, a `--native` dexador client).

Pins to extend: the usocket legs of `LispEvaluatorTest`, `JvmLispCompilerTest`,
`WasmLispCompilerIntegrationTest#componentUsocket*`, `NativeTcpTest`, and the clack E2Es on
a component under `wasmtime serve`.
