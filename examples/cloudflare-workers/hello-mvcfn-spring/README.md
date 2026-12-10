# hello-mvcfn-spring — WebMvc.fn on Spring Framework itself, as a Worker

There is **no Java in this directory**. The program is
[`java/hello-mvcfn`](../../java/hello-mvcfn)'s
[`HelloMvcfn.java`](../../java/hello-mvcfn/src/main/java/HelloMvcfn.java), the file
[`../hello-mvcfn-one-source`](../hello-mvcfn-one-source) compiles, here over Spring
Framework's own `spring-webmvc` 7.1.0 in the place of
[`webmvc-fn-lite`](https://github.com/making/rontolisp/tree/develop/webmvc-fn-lite):
its sources jar and those of what it depends on (`spring-web`, `spring-context`,
`spring-beans`, `spring-core`, `spring-aop`, `spring-expression`, Commons Logging,
Micrometer's observation API) are compiled with the program by rontolisp's
**experimental** subset of the Java language, as far as the program reaches them.

```bash
./build.sh          # ../../java/hello-mvcfn/src/main/java/HelloMvcfn.java -> src/worker.wasm + src/worker.js + src/index.js
npx wrangler dev    # http://localhost:8787
```

```console
$ curl -i http://localhost:8787/
HTTP/1.1 200 OK
Content-Type: text/plain;charset=ISO-8859-1

Hello World!
$ curl -i http://localhost:8787/nope
HTTP/1.1 404 Not Found
```

What a JDK answers on `mvn -Pspring exec:exec` in `java/hello-mvcfn`.

## What it needs that the lite one does not

`DispatcherServlet` makes its default strategies from the class names
`DispatcherServlet.properties` lists, and Commons Logging finds its
`java.util.logging` logger by a name it holds. A compiled program finds a class by
a name computed where it runs only where reachability metadata declares it, as
`native-image` does: the project's own,
[`../../java/hello-mvcfn/src/main/resources/META-INF/native-image/com.example/hello-mvcfn/reachability-metadata.json`](../../java/hello-mvcfn/src/main/resources/META-INF/native-image/com.example/hello-mvcfn/reachability-metadata.json)
(what its `mvn -Pspring package` compiles with), names those twelve classes. Without it
the servlet's initialization fails with
`Could not find DispatcherServlet's default strategy class`. Spring reads
`DispatcherServlet.properties` and `META-INF/spring.factories` by names it computes too;
the metadata's `resources` section names them, so the module carries those two files and
not every file of Spring's and the Servlet API's jars (2.2 MB of XSDs, TLDs and the like),
as `native-image` would.

## Size and start-up

The module is some 3.9 MB, 1.3 MB with `gzip -9` (`wrangler deploy`: 1,255 KiB gzip); the
lite Worker's module is 0.4 MB.
`build.sh` compiles it with `--optimize=closed`, which runs the program on one thread: a
request's thread runs to its end on the host's call, so no function is compiled a second
time to be suspended and resumed. At `--optimize=size` the module is 9.7 MB, 2.4 MB with
`gzip -9`, nearly half of its code that second form, which Spring's synchronized regions
make of most of what the program reaches.

At `closed` the compiler also runs `main` and the servlet's initialization itself, and the
module begins from the objects they left
([The Start-Up Run Where the Program Is Compiled](../../../doc/en/compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)):
what only they ran, and what they decided for good, is not in it (0.3 MB), and the time in
the two log lines of the start-up is the compilation's. The instance is made on a request:
the first request of an isolate makes those objects again and answers, 0.10-0.25 s of CPU
time as the platform reports it (`wrangler tail`: 96-245 ms, half of them 96-122), every
later one a few milliseconds.

The rest is [`../hello-mvcfn-one-source`](../hello-mvcfn-one-source)'s: the other flags of
`build.sh`, the generated glue, and
[what a Worker does not give a Java program](../hello-servlet-one-source/README.md#what-a-worker-does-not-give-a-java-program).

## Rebuilding

```bash
./mvnw clean package -DskipTests   # from the repository root
examples/cloudflare-workers/hello-mvcfn-spring/build.sh
```
