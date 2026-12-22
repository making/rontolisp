# spring-boot-webmvc — a Spring Boot application, as a Worker

There is **no Java in this directory**, and no build script. The program is
[`java/spring-boot-webmvc`](../../java/spring-boot-webmvc)'s: a Spring Boot 4.2.0
application as Spring Initializr writes one, whose `mvn package` writes the Worker beside
the jar -- the module, its glue and its entry in `target/worker/`, which
[`wrangler.jsonc`](wrangler.jsonc) names as the Worker's `main`.

```bash
mvn -f ../../java/spring-boot-webmvc package   # target/worker/: worker.wasm + worker.js + index.js
npx wrangler dev                               # http://localhost:8787
```

```console
$ curl -i http://localhost:8787/hello/Spring
HTTP/1.1 200 OK
Content-Type: text/plain;charset=UTF-8

Hello, Spring!
$ curl -i -H 'Content-Type: application/json' -d '{"name":"json","message":"Hi"}' http://localhost:8787/greeting
HTTP/1.1 200 OK
Content-Type: application/json

{"name":"JSON","message":"Hi"}
$ curl -i 'http://localhost:8787/add?a=x'
HTTP/1.1 400 Bad Request
Content-Type: text/plain;charset=UTF-8

error: For input string: "x"
```

What `mvn spring-boot:run` answers in `java/spring-boot-webmvc`.

## What builds it

The project's pom, and nothing here: its dependencies are the ones javac compiles against,
read from their sources jars, and the Worker is one execution of the
[Maven plugin](../../../doc/en/compiling/maven-plugin.md)'s `wasm` goal -- `noWasi`,
`hostOutput` (the log is the Worker's), `optimize` `closed` (one thread), `emitWorkerEntry`
and `startupImage` `all`. Spring Boot's own `process-aot` runs before it, as for a GraalVM native
image, and the module starts from what it generated
([A Spring Boot application](../../../doc/en/java/spring-mvc.md#a-spring-boot-application)).

## Size and start-up

The module is 4.5 MB, 2.2 MB with `gzip -9`, within the 3 MiB of gzip a Worker of the free
plan may be: [`../rest-controller`](../rest-controller)'s, the same kind of controller with a
bootstrap written by hand and a converter over tiny-json, is 1.92 MB (0.94 MB). The difference
is Spring Boot -- `SpringApplication`, the environment and its property sources, the binder,
the auto-configurations' beans --, Jackson, which makes the module 1.0 MB (0.45 MB) larger,
and logback.

`startupImage` `all` keeps the start-up run where the program is compiled
([The Start-Up Run Where the Program Is Compiled](../../../doc/en/compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)):
`SpringApplication.run` has run when the module is written, the banner and the log lines of
the start are the build's, and an instance's first request takes 0.23-0.35 s under node 24
(some 20 ms of it the module's memory decoded), every later one a few milliseconds. Without the parameter the compiler compiles the program
both ways and keeps the smaller module, which is this one too: the one its start-up is left
to is 4.9 MB (2.2 MB), and its first request takes 1.2-1.3 s.

The rest is [`../hello-mvcfn-one-source`](../hello-mvcfn-one-source)'s: the generated glue,
and
[what a Worker does not give a Java program](../hello-servlet-one-source/README.md#what-a-worker-does-not-give-a-java-program).
