# HttpServer: refuse an unresolved address, and answer the socket's own address

Difficulty: Medium

Two deviations recorded in `doc/{en,ja}/java/deviations.md` (the HttpServer section, "An
`InetSocketAddress` of a name is looked up where the server binds"):

1. `HttpServer.create` (and `bind`) with an `InetSocketAddress.createUnresolved(...)`
   address looks the name up and binds. A JDK refuses it with a `SocketException`.
   Sockets already refuse it with `UnknownHostException`, as a JDK does.
2. `getAddress()` answers the address given, with the bound port and the name kept
   (`localhost/127.0.0.1:8000`). A JDK answers the socket's own address with no name
   (`/127.0.0.1:8000`; the wildcard is `/[0:0:0:0:0:0:0:0]:8000` on a host with IPv6).

The code is `java/library/rontolisp/internal/HttpServing.java` and
`java/library/java/net/InetSocketAddress.java`.

## Plan

- Probe a JDK for the exact behavior: the exception type and message for an unresolved
  address in `create` and in `bind`; and `getAddress()` for a name, a numeric address, the
  wildcard, and port 0. Keep the probes as artefacts; JDK behavior comes from probes and the
  Javadoc only.
- Match both on every target that runs an HttpServer. Under `wasmtime serve` the host owns
  the address, so `getAddress()` keeps its documented behavior there.
- Pin both in the java-http-server spec (or `FetchSpecE2eTest`), and remove the two
  deviations from the en and ja pages in the same commit.
