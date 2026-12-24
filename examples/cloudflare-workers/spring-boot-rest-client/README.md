# spring-boot-rest-client — a Spring Boot application asking another server, as a Worker

There is **no Java in this directory**, and no build script. The program is
[`java/spring-boot-rest-client`](../../java/spring-boot-rest-client)'s: a Spring Boot 4.2.0
application whose controller asks another server through Spring's `RestClient`, and whose
`mvn package` writes the Worker beside the jar -- the module, its glue and its entry in
`target/worker/`, which [`wrangler.jsonc`](wrangler.jsonc) names as the Worker's `main`.

```bash
mvn -f ../../java/spring-boot-rest-client package   # target/worker/: worker.wasm + worker.js + index.js
npx wrangler dev                                    # http://localhost:8787
```

```console
$ curl -i 'http://localhost:8787/relay?url=http://localhost:8080/greet?name=Ann'
HTTP/1.1 200 OK
Content-Type: text/plain;charset=UTF-8

Hello, Ann!
$ curl -H 'Content-Type: application/json' -d '{"name":"json","message":"Hi"}' 'http://localhost:8787/greeting?url=http://localhost:8080/echo'
{"name":"json","message":"Hi"}
```

What the jar answers on a JDK in `java/spring-boot-rest-client`, the other server here
[`java/http`](../../java/http)'s on its port 8080 (`java http/Server.java` in `examples/java`);
deployed, the `url` is any server the Worker may ask.

## What builds it

The project's pom, and nothing here:
[`../spring-boot-webmvc`](../spring-boot-webmvc/README.md#what-builds-it)'s execution of the
`wasm` goal with two parameters more. `hostFetch`: `RestClient.create()` picks
`java.net.http.HttpClient`, as on a JDK, and a module with no WASI has no `wasi:http`: what
the client asks is a function of its host, which the generated glue answers with the
Worker's own `fetch`, awaited through JSPI
([A Spring Boot application](../../../doc/en/java/spring-mvc.md#a-spring-boot-application)).
`hostBoundary` `streaming`: `PUT /relay` sends on the octets it was sent, which the default
boundary would hand the module as text.

One instance answers one request at a time: while the client waits for the other server,
the instance takes no other request.

## Size and start-up

The module is 3.4 MB, 1.9 MB with `gzip -9`, within the 3 MiB of gzip a Worker of the free
plan may be: [`../spring-boot-webmvc`](../spring-boot-webmvc)'s and what the client adds,
`java.net.http.HttpClient`, Spring's `RestClient` and its JDK request factory. Its start-up
runs where the module is compiled (`startupImage` `all`), as that Worker's does, so
`SpringApplication.run` has run and the `RestClient` is made when an instance starts, and an
instance's first request takes some 0.3 s under node 24.

The rest is [`../spring-boot-webmvc`](../spring-boot-webmvc)'s.
