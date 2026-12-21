# rest-controller — a `@RestController` on Spring Framework, as a Worker

There is **no Java in this directory**, and no build script. The program is
[`java/rest-controller`](../../java/rest-controller)'s: a controller of Spring MVC's
annotations, [`HelloController`](../../java/rest-controller/src/main/java/com/example/HelloController.java),
behind a `DispatcherServlet` over Spring Framework's own `spring-webmvc` 7.1.0, whose sources
jar and those of what it depends on are compiled with the program by rontolisp's
**experimental** subset of the Java language, as far as the program reaches them. The
project's `mvn package` writes the Worker beside its component -- the module, its glue and
its entry in `target/worker/`, which [`wrangler.jsonc`](wrangler.jsonc) names as the Worker's
`main`.

```bash
mvn -f ../../java/rest-controller package   # target/worker/: worker.wasm + worker.js + index.js
npx wrangler dev                            # http://localhost:8787
```

`mvn -f ../../java/rest-controller -Pwebmvc package` compiles the same controller under
`@EnableWebMvc`'s configuration instead, found by a component scan, which answers the same:
the plugin's `process-aot` runs Spring's AOT engine on it first, and the program starts from
what the engine generated, as a native image does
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
needs, and one more: parameters that keep their names, as the pom's
`maven.compiler.parameters` gives javac `-parameters` and the `wasm` goal
`--java-parameters`, since Spring reads the name of a parameter its annotation names none of. The project's
[reachability metadata](../../java/rest-controller/src/main/resources/META-INF/native-image/com.example/rest-controller/reachability-metadata.json)
declares what `hello-mvcfn-spring`'s does and the exception resolvers, which `Application`'s
context has no bean of, and nothing for the annotated controller: the JDK proxies of the
annotations Spring synthesizes need no entry
([Annotated controllers on Spring Framework](../../../doc/en/java/spring-mvc.md)).

## Size and start-up

The module is 2.1 MB, 1.1 MB with `gzip -9`, compiled `--optimize=closed` as
`hello-mvcfn-spring`'s (0.93 MB, 0.50 MB). The controller's part of Spring MVC (the handler
mapping and adapter, the argument resolvers, the annotations' synthesis) is 0.32 MB of the
difference, what it adds where both start-ups run in the module. The rest is what a request
can ask for: it looks the controller up in the context by its name and evaluates the default
values of parameters as expressions, which may name any bean, so what makes beans stays in
this module, and leaves the hello world's, whose requests find every bean made. The module is
0.25 MB smaller than the one its start-up is left to (2.4 MB); the pom's Worker execution
sets `startupImage` `all`, which keeps the start-up run where the program is compiled whatever
the two sizes come to, and compiles once (Spring's context keeps its start time, so `config`
declines the image)
([The Start-Up Run Where the Program Is Compiled](../../../doc/en/compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)).
The instance is made on a request: under node its first request takes 0.25 s (0.29 s with
the start-up in the module), some 0.11 s more than `hello-mvcfn-spring`'s, every later one
a few milliseconds. Deployed, its first request took 0.14-0.26 s of CPU time as the
platform reports it (`wrangler tail`).

Under `@EnableWebMvc` (`-Pwebmvc`) the module is some 4.0 MB, 1.4 MB with
`gzip -9`, and the first request under node takes 0.30 s: what the AOT engine generated
registers the beans with no reflection, and the start-up runs where the program is compiled.

The rest is [`../hello-mvcfn-one-source`](../hello-mvcfn-one-source)'s: the generated glue,
and
[what a Worker does not give a Java program](../hello-servlet-one-source/README.md#what-a-worker-does-not-give-a-java-program).
