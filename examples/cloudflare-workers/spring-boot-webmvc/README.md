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
and `startupImage`. Spring Boot's own `process-aot` runs before it, as for a GraalVM native
image, and the module starts from what it generated
([A Spring Boot application](../../../doc/en/java/spring-mvc.md#a-spring-boot-application)).

## Size and start-up

The module is 6.1 MB, 2.2 MB with `gzip -9`:
[`../rest-controller`](../rest-controller)'s, the same kind of controller with a bootstrap
written by hand, is 3.2 MB (1.2 MB). The difference is Spring Boot -- `SpringApplication`,
the environment and its property sources, the binder, the auto-configurations' beans.

`startupImage` keeps the start-up run where the program is compiled
([The Start-Up Run Where the Program Is Compiled](../../../doc/en/compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)):
`SpringApplication.run` has run when the module is written, the banner and the log lines of
the start are the build's, and an instance's first request takes 0.42-0.48 s under node 24,
every later one a few milliseconds. Without the parameter the compiler keeps the smaller
module of the two, here the one its start-up is left to: 5.9 MB (2.0 MB), whose first request
takes 1.7 s.

The rest is [`../hello-mvcfn-one-source`](../hello-mvcfn-one-source)'s: the generated glue,
and
[what a Worker does not give a Java program](../hello-servlet-one-source/README.md#what-a-worker-does-not-give-a-java-program).
