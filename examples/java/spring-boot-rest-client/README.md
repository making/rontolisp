# A Spring Boot application asking another server: `spring-boot-rest-client/`

A Spring Boot 4.2.0 application whose controller,
[`RelayController`](src/main/java/com/example/RelayController.java), asks another server
through Spring's `RestClient` and answers with what it was answered: a text, octets, and a
record read from JSON and written as JSON.
[`Application`](src/main/java/com/example/Application.java) is `@SpringBootApplication` and
`SpringApplication.run`, as in [`spring-boot-webmvc/`](../spring-boot-webmvc/README.md), and
nothing in `src/` is written for WebAssembly. `RestClient.create()` picks the client it picks
on a JDK with no other HTTP client library on its class path, `java.net.http.HttpClient`,
whose requests are the host's: `wasi:http` in the component, the Worker's own `fetch` in the
Worker.

The URL asked is the request's `url` parameter:

| Request | Answer |
| --- | --- |
| `GET /relay?url=U` | the text `U` answers |
| `POST /relay?url=U` with a text | the text sent on to `U`, and what `U` answers to it |
| `PUT /relay?url=U` with any body | the octets sent on to `U` as they came, and what `U` answers |
| `GET /greeting?url=U` | the JSON `U` answers, read as a record (`{"name":"..","message":".."}`) and answered as JSON |
| `POST /greeting?url=U` with such a JSON object | the record sent on to `U` as JSON, and the JSON `U` answers read as one |
| a status of 400 or more from `U` | a 502, `the other server answered 404` |

The JSON is Jackson's: `RestClient.create()` finds its converter as on a JDK, by the class
being there.

```bash
cd examples/java/spring-boot-rest-client
mvn package               # target/spring-boot-rest-client.jar, target/spring-boot-rest-client.wasm, target/worker/
java -jar target/spring-boot-rest-client.jar --server.port=8081    # JDK
wasmtime serve --addr 127.0.0.1:8081 target/spring-boot-rest-client.wasm
```

With [`examples/java/http`](../http/README.md)'s server as the other one, on its port 8080
(`java http/Server.java` in `examples/java`):

```bash
curl 'http://localhost:8081/relay?url=http://localhost:8080/greet?name=Ann'
curl -H 'Content-Type: text/plain' -d 'a text' 'http://localhost:8081/relay?url=http://localhost:8080/echo'
curl -H 'Content-Type: application/json' -d '{"name":"json","message":"Hi"}' 'http://localhost:8081/greeting?url=http://localhost:8080/echo'
curl 'http://localhost:8081/relay?url=http://localhost:8080/nope'
```

```
Hello, Ann!
a text
{"name":"json","message":"Hi"}
the other server answered 404
```

[`cloudflare-workers/spring-boot-rest-client/`](../../cloudflare-workers/spring-boot-rest-client)
runs `target/worker/` as a Cloudflare Worker.

## What the pom adds to `spring-boot-webmvc/`'s

Two lines, both in the Worker's execution of the `wasm` goal:

- `<hostFetch>true</hostFetch>`. A module with no WASI has no `wasi:http`, so what the client
  asks is a function its host gives it, which the generated glue answers with the Worker's
  `fetch` ([Maven Plugin](../../../doc/en/compiling/maven-plugin.md)).
- `<hostBoundary>streaming</hostBoundary>`. The bodies cross as octets. On the default
  boundary they are text, so octets that are no UTF-8 reach `PUT /relay` as others
  ([Choosing the Body Boundary](../../../doc/en/guides/wasm-host-boundary.md#choosing-the-body-boundary---host-boundary)).

The component needs neither: `wasmtime serve` gives it `wasi:http`, whose bodies are octets.

## What differs from the JDK

The answers are the same. What the other server sees of a request differs by the fields the
host that sends it adds: a host's `fetch` adds its own -- node's, which the Worker was
measured under, `Accept: */*`.

One instance answers one request at a time: while the client waits for the other server,
the instance takes no other request
([`--optimize=closed`](../../../doc/en/compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)).
