# Runtime hints in Java: `spring-boot-runtime-hints/`

A Spring Boot 4.2.0 application as Spring Initializr writes one, on the dependencies of
[`spring-boot-webmvc`](../spring-boot-webmvc/README.md), whose
[`GreetingController`](src/main/java/com/example/GreetingController.java) greets with a class
it never names in its source: `GET /greet/english/Ann` computes the name
`com.example.greeters.English`, finds the class by `Class.forName`, makes it by its constructor
and asks it `greet("Ann")`.

| Request | Answer |
| --- | --- |
| `GET /greet/english/Ann` | `Hello, Ann!` |
| `GET /greet/japanese/Ann` | `こんにちは、Annさん` |
| `GET /greet/esperanto/Ann` | a 404, `no greeter com.example.greeters.Esperanto` |

A program compiled ahead of time has no class path to look a name up in where it runs, so the
classes it finds by a computed name are declared, as GraalVM's `native-image` needs them
declared. [`reflection`](../reflection/README.md) declares them in a
`reachability-metadata.json`; this application declares them in Java, as Spring's runtime hints:
[`GreeterRuntimeHints`](src/main/java/com/example/GreeterRuntimeHints.java), a
`RuntimeHintsRegistrar` that `@ImportRuntimeHints` on the controller names. Spring Boot's
`process-aot`, which `mvn package` runs before the `wasm` goal, runs the registrar on the JDK and
writes its hints as reachability metadata into `target/classes`
(`META-INF/native-image/com.example/spring-boot-runtime-hints/reachability-metadata.json`), which
the `wasm` goal compiles with the program
([Reflection from reachability metadata](../../../doc/en/java/index.md#reflection-from-reachability-metadata)).
Take `@ImportRuntimeHints` out and the JDK still greets, while the module answers each request
with the 404, as `native-image` would. The annotation stays in the program, and with it the
registrar and the hint API it calls: 15 KB of the component, which a registrar listed in
`src/main/resources/META-INF/spring/aot.factories` instead does not add.

```bash
cd examples/java/spring-boot-runtime-hints
mvn package               # target/spring-boot-runtime-hints.jar, target/spring-boot-runtime-hints.wasm
mvn spring-boot:run       # JDK; or java -jar target/spring-boot-runtime-hints.jar
wasmtime serve --addr 127.0.0.1:8080 target/spring-boot-runtime-hints.wasm
```

```bash
curl http://localhost:8080/greet/japanese/Ann
```

```
こんにちは、Annさん
```

The JDK, the component, the interpreter, the JVM backend's jar and a Cloudflare Worker's module
compiled from the same sources (`--no-wasi --optimize=closed`) give the same answers. The pom
is `spring-boot-webmvc`'s with one `wasm` execution, the component's
([What the pom adds to Spring Initializr's](../spring-boot-webmvc/README.md#what-the-pom-adds-to-spring-initializrs)).
