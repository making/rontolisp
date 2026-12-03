# n79. Java front end: name lookup, the local host and addresses of sixteen octets

Difficulty: High

**Important -- licence and naming: read `.kb/java-frontend-provenance.md` before writing
anything.** No JDK jar, source, Javadoc text or test is copied or translated; a behaviour is
matched by running a program under a JDK.

`java.net.InetAddress` is an address written in numbers of four octets, or `localhost`
(`doc/*/java/deviations.md`, "The HTTP server": "No name is looked up"). Three things a JDK
has and the subset lacks, what a JDK 25.0.5.1 answers for each measured 2026-12-04
(`.todo/artefacts/k15-java-front-end-what-the-http-server-threads-and-filters-slice-left/addresses/Sixteen.java`,
`Sixteen.out`; summary in `.kb/java-frontend.md`, "com.sun.net.httpserver"):

- **An address of sixteen octets.** `getByName("::1")` is an `Inet6Address`
  `/0:0:0:0:0:0:0:1` (`[::1]` too; never shortened); `getByAddress` of sixteen octets; an
  address mapped from four octets (`::ffff:1.2.3.4`, written or as octets) is an
  `Inet4Address`, `::1.2.3.4` is not; a scope by number is kept in the text (`%1`), one by
  a name that is no interface is an `UnknownHostException` (`no such interface nosuchif`,
  `no scope_id found`); a text that is no address `<text>: invalid IPv6 address literal`;
  the hash code its answers fit (`Hashes.java`, `Hashes.out` beside it: one octet set at a
  time, a few together) is the sum, in an `int`, of each octet read as a `byte` and shifted
  left by 24, 16, 8 and 0 bits by its place in its group of four, a scope not counted; an
  `InetSocketAddress` prints `/[0:0:0:0:0:0:0:1]:80`. The library has one class and no `Inet4Address` /
  `Inet6Address`. Also to measure: whether each transport binds and connects to such an
  address (`rontolisp:tcp-*`; the component takes the first IPv4 address of a name and
  answers nil for a name of IPv6 addresses alone, `.kb/tcp-sockets.md`, "Addresses").
- **A name looked up.** `getByName` of a name asks the host's name service (`a name of no
  address`: `UnknownHostException: no-such-host.invalid: Name or service not known`, the
  host's words). rontolisp has no name-resolution primitive: the lookups live inside the
  transports' connect and bind (`.kb/tcp-sockets.md`: the component's
  `wasi:sockets/ip-name-lookup`, granted by `-S allow-ip-name-lookup=y`; the runner's and
  the JDK's connect). A primitive on the interpreter, the JVM, a component and a `--native`
  module (a new import of the runner's) is what this needs, and what would give usocket's
  `get-host-by-name` its real answer (its trigger in `.kb/tcp-sockets.md`); a reactor and a
  Preview 1 module have no service, and stay an `UnknownHostException`.
- **`InetAddress.getLocalHost()`** is the host's name looked up (here an `Inet4Address`
  under the machine's name, no loopback address): it needs the host's name -- a JDK's on
  the interpreter and the JVM, the runner's on `--native`, nothing a component or a reactor
  is told -- and the lookup above. Decide what a target with neither answers: the
  `UnknownHostException` a JDK throws where the name has no address, rather than a loopback
  address under a name the host does not have.

The reverse lookups (`getCanonicalHostName`, `getHostName` of an address made of octets)
go with the lookup.

## Done when

Each of the three is made on the targets that can, with the corpus (`java-spec.yaml` for
the addresses, `java-socket-spec.yaml` / `java-http-server-spec.yaml` for what binds and
connects) pinning a JDK's answers, and the targets that cannot are stated in
`deviations.md`; or one is measured not worth its primitive and the numbers are in
`.kb/java-frontend.md`.
