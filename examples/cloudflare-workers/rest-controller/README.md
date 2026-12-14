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
configuration instead, found by a component scan, which answers the same: the project's
`mvn -Pwebmvc prepare-package` runs Spring's AOT engine on it first, and the program starts
from what the engine generated, as a native image does
([Component scanning through Spring's AOT engine](../../../doc/en/java/spring-mvc.md#component-scanning-through-springs-aot-engine)).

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
needs, and one more: `--java-parameters`, as the project's javac has `-parameters`, since
Spring reads the name of a parameter its annotation names none of. The project's
[`ApplicationRuntimeHints`](../../java/rest-controller/src/main/java/com/example/ApplicationRuntimeHints.java),
whose hints its `mvn prepare-package` writes as the metadata `build.sh` compiles with,
declares what `hello-mvcfn-spring`'s does, but the handler adapters its context has a bean in
the place of, and nothing for the annotated controller: the JDK proxies of the annotations
Spring synthesizes need no entry
([Annotated controllers on Spring Framework](../../../doc/en/java/spring-mvc.md)).

## Size and start-up

The module is some 3.2 MB, 1.2 MB with `gzip -9` (`wrangler deploy`: 1,210 KiB gzip),
compiled `--optimize=closed` as `hello-mvcfn-spring`'s (3.0 MB, 1.1 MB): the controller's
part of Spring MVC (the handler mapping and adapter, the argument resolvers, the
annotations' synthesis) is some 0.25 MB of it, 0.10 MB with gzip -- more than it adds where
the start-up runs in the module (0.09 MB), since less of it is decided by what the start-up
left. For the same reason the module is only 0.09 MB smaller than the one its start-up is
left to (3.3 MB), and hardly smaller compressed; `build.sh` starts the compiler with
`-Drontolisp.startup-image=true`, which keeps the start-up run where the program is
compiled whatever the two sizes come to, and compiles once
([The Start-Up Run Where the Program Is Compiled](../../../doc/en/compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)).
The instance is made on a request: under node its first request takes 0.26 s (0.34 s with
the start-up in the module), some 0.07 s more than `hello-mvcfn-spring`'s, every later one
a few milliseconds. Deployed, its first request took 0.14-0.26 s of CPU time as the
platform reports it (`wrangler tail`), where `hello-mvcfn-spring`'s, deployed the same way,
took 0.10-0.25 s.

Under `@EnableWebMvc` (`./build.sh WebMvcApplication`) the module is some 4.0 MB, 1.5 MB with
`gzip -9`, and the first request under node takes 0.30 s: what the AOT engine generated
registers the beans with no reflection, and the start-up runs where the program is compiled.

The rest is [`../hello-mvcfn-one-source`](../hello-mvcfn-one-source)'s: the other flags of
`build.sh`, the generated glue, and
[what a Worker does not give a Java program](../hello-servlet-one-source/README.md#what-a-worker-does-not-give-a-java-program).

## Rebuilding

```bash
./mvnw clean package -DskipTests   # from the repository root
examples/cloudflare-workers/rest-controller/build.sh
```
