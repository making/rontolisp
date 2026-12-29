# rontolisp-java-wasi-blobstore

`wasi:blobstore@0.2.0-draft`, the files a program keeps by name in containers the host
holds, for a Java program compiled by rontolisp. Its interfaces are `@WitImport` interfaces
of [`rontolisp-java-wit`](../rontolisp-java-wit), its one dependency.

- `am.ik.rontolisp.wasi.blobstore`: `Blobstore` opens a container, a
  `Containers.Container`, which reads, writes, lists and deletes its objects; `Types` makes
  and consumes the values an object's bytes cross as.
- `am.ik.rontolisp.wasi.io`: a value's body is a stream of `wasi:io/streams@0.2.2`,
  `Streams`, whose `Streams.outputStream` and `Streams.inputStream` make a `java.io` stream
  of one; `Errors` is `wasi:io/error`. Blobstore is their only user, so they are here.
- `FileBlobstore` is the provider a JDK, and rontolisp's interpreter and JVM, find
  (`META-INF/services`): a directory of `BLOBSTORE_DIR` (else `./blobstore`). A
  WebAssembly component's host (wasmCloud's), and a `--no-wasi` module's glue (a Worker's
  R2 buckets), are the store there.
- The WIT, `wit/` beside the package with `wasi:io` in `deps/io`, is in `src/main/resources`.

The manual's page is
[WIT interfaces and worlds](https://making.github.io/rontolisp/docs/en/java/wit.html#a-programs-files);
the example is [`examples/cloudflare-workers/hello-blobstore/`](../examples/cloudflare-workers/hello-blobstore),
and [`servlet-httpserver-blobstore`](../servlet-httpserver-blobstore) keeps a servlet's parts
here.

```bash
../mvnw -f rontolisp-java-wit/pom.xml install
../mvnw -f rontolisp-java-wasi-blobstore/pom.xml spring-javaformat:apply verify
```

A program compiled by rontolisp takes both modules' sources jars on its source path
(`--java-source-dep am.ik.rontolisp:rontolisp-java-wasi-blobstore:VERSION`, which brings
`rontolisp-java-wit`'s); a JDK takes the two jars on its class path. `VERSION` is the newest on
[Maven Central](https://central.sonatype.com/artifact/am.ik.rontolisp/rontolisp-java-wasi-blobstore).
