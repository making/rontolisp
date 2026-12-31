# Java sample programs

Programs for the **experimental** subset of the Java language: `.java` files read as that
subset, as described in the [Java section](../../doc/en/java/index.md). Each is checked in
[`examples.yaml`](../examples.yaml). Each application has a README of its own:

- [`hello-java/`](hello-java/README.md): a compact source file that prints `Hello World!`
- [`hello-servlet/`](hello-servlet/README.md): the smallest Servlet application
- [`hello-session/`](hello-session/README.md): `hello-servlet` with a session, kept in `wasi:keyvalue`
- [`hello-mvcfn/`](hello-mvcfn/README.md): the smallest WebMvc.fn application
- [`shop/`](shop/README.md): an order book of six packages
- [`no-wasi/`](no-wasi/README.md): a class with no `main`, whose public static methods are the exports of a module with no WASI, called with `wasmtime run --invoke`
- [`http/`](http/README.md): an HTTP server and its client
- [`httpbin/`](httpbin/README.md): a miniature httpbin
- [`guestbook/`](guestbook/README.md): a Servlet application
- [`uploads/`](uploads/README.md): uploads through a form, kept with `Part.write`: a file on Tomcat, `wasi:blobstore` on servlet-httpserver
- [`mvcfn/`](mvcfn/README.md): routes in the style of Spring MVC's WebMvc.fn
- [`rest-controller/`](rest-controller/README.md): a controller of Spring MVC's annotations on Spring Framework itself
- [`spring-proxies/`](spring-proxies/README.md): Spring's proxies on Spring Framework itself: a proxied `@Configuration` and class-based AOP proxies, from the class files Spring's AOT engine wrote
- [`spring-boot-webmvc/`](spring-boot-webmvc/README.md): a Spring Boot application as Spring Initializr writes one, and its Cloudflare Worker from the same `mvn package`
- [`spring-boot-rest-client/`](spring-boot-rest-client/README.md): a Spring Boot application asking another server through Spring's `RestClient`, JSON by Jackson, and its Cloudflare Worker
- [`jdbc/`](jdbc/README.md): JDBC on PostgreSQL
- [`yavi/`](yavi/README.md): validation with YAVI
- [`mustache/`](mustache/README.md): templates with jmustache
- [`spring-di/`](spring-di/README.md): beans made by Spring Framework's `AnnotationConfigApplicationContext`
- [`reflection/`](reflection/README.md): classes chosen by name through reflection, as GraalVM reachability metadata declares them
- [`spring-boot-runtime-hints/`](spring-boot-runtime-hints/README.md): a Spring Boot application that finds a class by a computed name, declared in Java by a `RuntimeHintsRegistrar`
- [`spring-boot-test/`](spring-boot-test/README.md): a Spring Boot application's tests, with `RestTestClient` and `MockMvc`, run on a JDK and as rontolisp compiles them
- [`logging/`](logging/README.md): `java.util.logging`, SLF4J and Commons Logging through it, and the same records in the host's `wasi:logging`
- [`shiori/`](shiori/README.md): a web application on PostgreSQL, `db/shiori` in Java
- [`spin-postgres/`](spin-postgres/README.md): JDBC through Spin's connection, TLS included: a servlet whose driver runs on `spin:postgres/postgres`
- [`java-calls-rust/`](java-calls-rust/README.md): a WIT interface that a Rust component implements, composed with `wac`
- [`rust-calls-java/`](rust-calls-java/README.md): a WIT world implemented in Java, which a Rust component calls, composed with `wac`

## The applications that use a library

`hello-java/`, `hello-servlet/`, `hello-session/`, `hello-mvcfn/`, `httpbin/`, `guestbook/`, `uploads/`, `mvcfn/`, `rest-controller/`, `spring-proxies/`, `jdbc/`,
`yavi/`, `mustache/`, `spring-di/`, `reflection/`, `logging/`, `shiori/`, `spin-postgres/`, `java-calls-rust/` and `rust-calls-java/` are Maven projects: the sources in `src/main/java`, the
resources in `src/main/resources`, and a standalone `pom.xml` with no parent: it holds the versions it uses and declares Central's
snapshot repository, where the plugin, rontolisp and this repository's modules are
`-SNAPSHOT`s. Copy one directory out of the repository and it builds. In an application's
directory (`mvn` or the repository's `../../../mvnw`):

```bash
mvn package               # javac, then rontolisp-maven-plugin's wasm goal: target/<name>.wasm
mvn exec:exec             # the main class on the JDK running Maven
mvn -Pnative package      # also target/<name>, a native executable
```

The four `hello-*` projects, `uploads/`, `rest-controller/`, `spring-proxies/`, `spin-postgres/`, `java-calls-rust/` and `rust-calls-java/` have no `-Pnative`
profile, and `hello-java` builds the Preview 1 module only. `rust-calls-java/` has no
main class either: it is a component exporting a WIT world, and its test calls the
exported function under a JDK and on rontolisp's interpreter (the plugin's `test` goal).

`spring-boot-webmvc/`, `spring-boot-rest-client/`, `spring-boot-runtime-hints/` and
`spring-boot-test/` are Maven projects too, with the parent Spring Initializr gives them,
`spring-boot-starter-parent`: `mvn spring-boot:run` runs one on the JDK, and `mvn package`
builds a component (and the first two's Cloudflare Worker). `spring-boot-webmvc/`,
`spring-boot-runtime-hints/` and `spring-boot-test/` are
checked by the Maven plugin's build test (`MavenBuildE2eTest`), not by `examples.yaml`;
`spring-boot-webmvc/` and `spring-boot-rest-client/` are served on every target, beside a
JDK, by `FetchSpecE2eTest#javaHttpServer` under `-Drontolisp.fetch-spec.profiles=spring`.

A server is a component for
`wasmtime serve` (`spin-postgres`'s is for Spin alone, and its `exec:exec` runs over a socket; `hello-session`'s for a host with
`wasi:keyvalue@0.2.0-draft2`, `uploads`'s for wasmCloud, a host with `wasi:blobstore`; `hello-servlet`, `hello-session`, `hello-mvcfn` and `uploads`, unchanged, are also Cloudflare
Workers: [`cloudflare-workers/`](../cloudflare-workers/README.md)); a program that ends is a Preview 1 module and a component for `wasmtime run`;
the guestbook, the uploads and the shiori are also a WAR for a servlet container. The plugin compiles
`src/main/java` from its main class, or with none from the classes `@WitExport` marks, the
libraries from their sources jars
([Maven Plugin](../../doc/en/compiling/maven-plugin.md#a-java-project)). `-Pnative` needs a rontolisp
carrying the native toolchain, which the jar on Central does not: one installed from a
checkout (`rontolisp-native/build.sh`, then `./mvnw install -DskipTests` and
`./mvnw -f rontolisp-maven-plugin/pom.xml install -DskipTests`).

Upgrading a library is an edit of each pom that names it. `examples.yaml` and the tests compile
each from its `src/main/java` with the libraries the pom names, this repository's modules from their sources in this checkout.

An application added here gets a README of its own, in its directory, and a line above.
