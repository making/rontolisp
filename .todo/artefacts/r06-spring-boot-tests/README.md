# r06 probes: a server and its client, extensions of a field, properties read through `put`

What each printed on GraalVM JDK 25.0.5 is in its `jdk.txt`. The probes of the other
extensions are the files of the `java-spec.yaml` case
`a-run-s-extensions-are-called-where-junit-calls-them-and-its-server-answers-its-client`.

- `http/LoopTest.java`: a `com.sun.net.httpserver.HttpServer` asked by the
  `java.net.http.HttpClient` of the same program: the fields each side sees, bodies cut and
  late, a server stopped under a request. `main` runs it; JUnit's API is on the class path.
- `register-extension/x/Rg.java`: `@RegisterExtension` fields and `@ExtendWith` on fields and
  parameters under JUnit Jupiter 6.1.3, run by `JavaTestOracle`: where each is registered among
  the class's, and what a `null` one throws.
- `properties/Put.java`: which of `Properties`' readers go through a subclass's `put`.
- `tls/Ssl.java`: what `SSLContext.getInstance`, `SSLParameters` and the client builder's
  `sslContext` and `sslParameters` say of `null` and of a protocol there is none of, and what
  `SSLParameters` copies.
- `enclosing-method/Enclosing.java`: which classes `Class.getEnclosingMethod` tells `null` of.
- `assertj/`: what AssertJ 3.27.7 says of a `CharSequence` that is no `String` and of a `Stream`
  (`CharSeq`, then `StreamProbe`, in `jdk.txt`).
