# rest-controller — a `@RestController` on Spring Framework, as a Worker

There is **no Java in this directory**. The program is
[`java/rest-controller`](../../java/rest-controller)'s: a controller of Spring MVC's
annotations, [`HelloController`](../../java/rest-controller/src/main/java/com/example/HelloController.java),
behind a `DispatcherServlet` over Spring Framework's own `spring-webmvc` 7.1.0, whose sources
jar and those of what it depends on are compiled with the program by rontolisp's
**experimental** subset of the Java language, as far as the program reaches them.

```bash
./build.sh          # ../../java/rest-controller -> src/worker.wasm + src/worker.js + src/index.js
npx wrangler dev    # http://localhost:8787
```

`./build.sh WebMvcApplication` compiles the same controller under `@EnableWebMvc`'s
configuration instead, which answers the same.

```console
$ curl -i http://localhost:8787/hello/Spring
HTTP/1.1 200 OK
Content-Type: text/plain;charset=ISO-8859-1

Hello, Spring!
$ curl -H 'Content-Type: application/json' -d '{"x": 1, "y": [2.5]}' http://localhost:8787/map
{"received":{"x":1,"y":[2.5]},"types":{"x":"Integer","y":"ArrayList"}}
```

What a JDK answers on `mvn exec:exec` in `java/rest-controller`.

## What it needs

What [`../hello-mvcfn-spring`](../hello-mvcfn-spring/README.md#what-it-needs-that-the-lite-one-does-not)
needs, and two more: `--java-parameters`, as the project's javac has `-parameters`, since
Spring reads the name of a parameter its annotation names none of; and the entries of the
project's
[reachability metadata](../../java/rest-controller/src/main/resources/META-INF/native-image/com.example/rest-controller/reachability-metadata.json)
for annotated controllers: three handlers Spring's handler mapping finds a method of by name,
and the JDK proxies of the annotations Spring synthesizes and of a generic type it wraps
([Annotated controllers on Spring Framework](../../../doc/en/java/spring-mvc.md)).

## Size and start-up

The module is some 5.1 MB, 1.6 MB with `gzip -9`, compiled `--optimize=closed` as
`hello-mvcfn-spring`'s (4.6 MB, 1.4 MB): the controller's part of Spring MVC (the handler
mapping and adapter, the argument resolvers, the annotations' synthesis) is some 0.5 MB of
it, 0.15 MB with gzip -- more than it adds where the start-up runs in the module (0.2 MB),
since less of it is decided by what the start-up left. The instance is made on a request:
under node its first request takes some 0.07 s more than `hello-mvcfn-spring`'s, every later
one a few milliseconds. Deployed with its start-up still in the module (5.4 MB;
`wrangler deploy`: 1,560 KiB gzip), its first request took 0.17-0.72 s of CPU time as the
platform reports it (`wrangler tail`), where `hello-mvcfn-spring`'s, deployed the same way,
took 0.13-0.31 s.

Under `@EnableWebMvc` (`./build.sh WebMvcApplication`) the module is some 6.3 MB, 1.8 MB with
`gzip -9`, and its start-up runs in the module, 0.65 s for the first request under node: run
where the program is compiled it would leave a module larger compressed. A compiler started
with `-Drontolisp.startup-image=true` runs it there all the same (6.2 MB, 1.9 MB with
`gzip -9`; a first request of 0.33 s).

The rest is [`../hello-mvcfn-one-source`](../hello-mvcfn-one-source)'s: the other flags of
`build.sh`, the generated glue, and
[what a Worker does not give a Java program](../hello-servlet-one-source/README.md#what-a-worker-does-not-give-a-java-program).

## Rebuilding

```bash
./mvnw clean package -DskipTests   # from the repository root
examples/cloudflare-workers/rest-controller/build.sh
```
