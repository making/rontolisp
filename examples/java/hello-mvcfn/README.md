# Hello World in WebMvc.fn: `hello-mvcfn/`

[`HelloMvcfn.java`](src/main/java/HelloMvcfn.java) is the smallest WebMvc.fn application: one
`GET /` route, answering `Hello World!`, behind a `DispatcherServlet` on
[`servlet-httpserver`](https://github.com/making/rontolisp/tree/develop/servlet-httpserver).
The classes of `org.springframework` are those of
[`webmvc-fn-lite`](https://github.com/making/rontolisp/tree/develop/webmvc-fn-lite)
([A WebMvc.fn application](../../../doc/en/java/webmvc-fn.md)). It is a Maven project
([`examples/java/`](../README.md)) and listens on the port of the `PORT` environment variable,
8080 without one:

```bash
cd examples/java/hello-mvcfn
mvn package               # target/hello-mvcfn.wasm, a component
mvn exec:exec             # JDK
wasmtime serve --addr 127.0.0.1:8080 target/hello-mvcfn.wasm
curl http://localhost:8080/
```

The component is compiled
[`closed`](../../../doc/en/compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed),
with its start-up run where it is compiled
([`startupImage`](../../../doc/en/compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed))
`all`: an instance takes one request at a time, which costs a handler that waits for nothing no
time, and the start-up's `PORT` is the build's, none: `wasmtime serve --addr` picks the port.
The default level `auto` leaves a start-up that asks for `PORT` to the module. On
`webmvc-fn-lite` the start-up reads no clock, so `config` keeps the same image; the pom asks
for `all` because `-Pspring`'s context keeps its start time
(`StaticWebApplicationContext.startupDate`), which `config` declines.

The same file, unchanged, is a Cloudflare Worker:
[`cloudflare-workers/hello-mvcfn-one-source`](../../cloudflare-workers/hello-mvcfn-one-source).

## On Spring Framework

`webmvc-fn-lite` has the names and the signatures of the part of Spring MVC it covers, so the
source is the same. It is not Spring Framework. `-Pspring` (or `-Dspring`) swaps the dependency
for Spring Framework's own `spring-webmvc` (7.1.0), which the wasm goal then compiles with the
program from its sources jars. What Spring finds by a name it computes is declared by the
reachability metadata in
[`src/main/resources`](src/main/resources/META-INF/native-image/com.example/hello-mvcfn/reachability-metadata.json),
of which the lite build uses nothing: none of the classes and resources it names is there
([On Spring Framework itself](../../../doc/en/java/webmvc-fn.md#on-spring-framework-itself)):

```bash
mvn -Pspring package      # target/hello-mvcfn.wasm on spring-webmvc, 0.94 MB, and target/worker/
mvn -Pspring exec:exec    # the same source on spring-webmvc, on the JDK
curl http://localhost:8080/
```

`Hello World!` comes back from both. The component on `spring-webmvc` is 0.94 MB (gzip -9
0.50 MB) against 9.7 MB (2.1 MB) at the default level, and `wasmtime serve` compiles it in 4 s
of CPU time instead of 120 before it listens; on `webmvc-fn-lite`, 0.27 MB (0.12 MB) against
0.67 MB (0.18 MB). The profile writes the Worker of
[`cloudflare-workers/hello-mvcfn-spring`](../../cloudflare-workers/hello-mvcfn-spring) too, in
`target/worker/`, from a second execution of the `wasm` goal.
