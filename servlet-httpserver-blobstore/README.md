# servlet-httpserver-blobstore

The parts a servlet of [`servlet-httpserver`](../servlet-httpserver) writes with
`part.write(name)`, kept in a blob store, `wasi:blobstore@0.2.0-draft`. On the class path,
or on the source path of a program rontolisp compiles, it is the `PartStore` the server
finds (`META-INF/services/am.ik.servlet.httpserver.PartStore`), with no code of the
application's. It is `am.ik.servlet:servlet-httpserver-blobstore` on Maven Central
([versions](https://central.sonatype.com/artifact/am.ik.servlet/servlet-httpserver-blobstore))
and brings the server with it.

- A part is the object `name` of the container the `location` of the servlet's multipart
  configuration names (`@MultipartConfig(location = "uploads")`), made where the host has
  none of that name and makes containers. A configuration with no `location` names no
  container, and an absolute name no object: each is an `IOException` of `write`, as is
  every failure of the host (its error in the message).
- The store is [`rontolisp-java-wasi-blobstore`](../rontolisp-java-wasi-blobstore)'s
  `Blobstore`: in a WebAssembly component rontolisp compiles the host's (wasmCloud's), in a
  `--no-wasi` module the glue rontolisp writes, over a Cloudflare Worker's R2 bucket bound
  under the container's name; under a JDK, and on rontolisp's interpreter and JVM,
  `FileBlobstore`, a directory of `BLOBSTORE_DIR` (else `./blobstore`).
- A part past the configuration's threshold waits in `java.io.tmpdir`, not below the
  location, which names no directory here; a program compiled to WebAssembly has none, and
  keeps every part in memory.
- The package is `@NullMarked` (JSpecify), as the server's; the annotations are a `provided`
  dependency, which nothing needs where the classes run.

The manual's page is
[A Servlet application](https://making.github.io/rontolisp/docs/en/java/servlet.html#parts-in-wasiblobstore);
the example is [`examples/java/uploads/`](../examples/java/uploads), a Cloudflare Worker as
[`examples/cloudflare-workers/uploads-one-source/`](../examples/cloudflare-workers/uploads-one-source).

```bash
../mvnw -f servlet-httpserver/pom.xml install -DskipTests
../mvnw -f rontolisp-java-wit/pom.xml install
../mvnw -f rontolisp-java-wasi-blobstore/pom.xml install
../mvnw -f servlet-httpserver-blobstore/pom.xml spring-javaformat:apply test
```
