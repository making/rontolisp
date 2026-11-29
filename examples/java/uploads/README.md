# Uploads through a form: `uploads/`

[`Uploads.java`](src/main/java/uploads/Uploads.java) is a page on the Jakarta Servlet API
listing what was uploaded, with a form that uploads files; the servlet keeps each with
`part.write(name)`.

| Request | Answer |
| --- | --- |
| `GET /uploads/` | 302 to `/uploads/files` |
| `GET /uploads/files` | the HTML page: the files this instance took, and the form |
| `POST /uploads/files` | each file of the form written as its own name, then 302 back to the page; `sendError` 400 when the form holds no file |

The program names no place for the files. The servlet's `@MultipartConfig` names the
location `uploads` and `part.write` the file's name; where that is, is the container's:

| Run | Where a file goes |
| --- | --- |
| Tomcat, `target/uploads.war` | the directory `uploads` of the context's temporary directory (the attribute `jakarta.servlet.context.tempdir`), which the listener makes: Tomcat refuses a location that is not there |
| a JDK (`mvn exec:exec`), the interpreter, the JVM | `./blobstore/uploads/`, `FileBlobstore`'s (`BLOBSTORE_DIR` names another directory) |
| a component under `wash dev` (wasmCloud 2.12.3) | the container `uploads` of the host's store, kept in memory |
| a Cloudflare Worker: [`cloudflare-workers/uploads-one-source`](../../cloudflare-workers/uploads-one-source) | the R2 bucket bound as `uploads` |

On servlet-httpserver the switch is
[`servlet-httpserver-blobstore`](https://github.com/making/rontolisp/tree/develop/servlet-httpserver-blobstore),
a dependency of the pom: the `PartStore` the server finds, which writes a part to the
object of its name in the container of `wasi:blobstore` the location names
([Parts in `wasi:blobstore`](../../../doc/en/java/servlet.md#parts-in-wasiblobstore)).
It is `provided`, as the container is: the war holds the program's classes alone, and
Tomcat writes the parts itself.

```bash
cd examples/java/uploads
mvn package               # target/uploads.war and target/uploads.wasm (a component importing wasi:blobstore)
mvn exec:exec             # JDK: http://localhost:8080/uploads/, the files in ./blobstore/uploads/
curl -F file=@photo.jpg http://localhost:8080/uploads/files     # 302, location: files
```

From the repository's root, the command line compiles the same file for the interpreter and
the JVM, and wasmCloud builds and serves the component ([`.wash/config.yaml`](.wash/config.yaml),
the rontolisp binary on the PATH):

```bash
JAR=target/rontolisp-0.1.0-SNAPSHOT-exec.jar
APP=examples/java/uploads/src/main/java/uploads/Uploads.java
LIBS="--java-source-dep am.ik.servlet:servlet-httpserver-blobstore:0.1.0-SNAPSHOT --java-snapshots"
java -jar $JAR $APP $LIBS                                  # interpreter
java -jar $JAR $APP $LIBS -o Uploads.class && java Uploads # JVM
(cd examples/java/uploads && wash dev)                     # wasmCloud: http://localhost:8000/uploads/
```

Measured 2026-11-29 with a 300,000-byte binary file and a text file in one form, and a
5,000,000-byte file: the objects read back equal to what was sent on the interpreter, a JDK,
Tomcat 11.0.27 and a Worker under `wrangler dev`. wasmCloud's store in memory took an
object of 1,000,000 bytes and refused one of 1,000,001 (the value's stream closes: an
`IOException`, `the stream has ended`, and a 500); it starts an instance a request, so the
page's list there is empty.

| Output | Size |
| --- | --- |
| `uploads.wasm` (component) | 1.1 MB |
| `uploads.war` | 8 KB |
