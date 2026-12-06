# o00 artefacts: what a JDK's HttpServer does with an unresolved address, and its getAddress()

`Bound.java`, written here, run 2026-12-06 under JDK 25.0.5.1 on Linux (a host with IPv6;
`java Bound.java`, output in `Bound.out`; with `-Djava.net.preferIPv4Stack=true` in
`Bound.ipv4.out`). Nothing of a JDK's source is in it (`.kb/java-frontend-provenance.md`).

| Question | Answer |
|---|---|
| `create` / `bind` with `createUnresolved(...)`, a name or numbers | `java.net.SocketException: Unresolved address`; the server stays unbound (`getAddress()` null) and binds again |
| a name of no address (`new InetSocketAddress("no-such-host.invalid", 0)`) | the same refusal |
| order | `null address` (NPE), then `HttpServer already bound`, then the refusal |
| `getAddress()` given `localhost`, `127.0.0.1`, the loopback, 127.0.0.1 named `files.invalid` | `/127.0.0.1:p`: the socket's address, no name (`getHostString()` the numbers), a new object, the same after `stop` |
| `getAddress()` given every interface (`new InetSocketAddress(0)`, `0.0.0.0`, `::`) | `/[0:0:0:0:0:0:0:0]:p` (an `Inet6Address`); `/0.0.0.0:p` under `preferIPv4Stack` |
| `new InetSocketAddress(0)` itself | `0.0.0.0/0.0.0.0:0`, an `Inet4Address` |
