# hello-blobstore — a Java program's files on a Worker

[`Uploads.java`](Uploads.java) keeps files through `wasi:blobstore`, with the `Blobstore`
of [`rontolisp-java-wasi-blobstore`](https://github.com/making/rontolisp/tree/develop/rontolisp-java-wasi-blobstore),
in the container `uploads`: `PUT /<name>` stores the request's body as the object
`<name>`, `GET /<name>` answers it, `GET /` lists the names, `DELETE /<name>` deletes it,
and `POST /report` writes a report of what is kept as `report.txt`. On a Worker the
container is the R2 bucket bound as `uploads`, which the generated glue answers
`wasi:blobstore` over.

```bash
./build.sh                  # Uploads.java -> src/worker.wasm + src/worker.js + src/index.js
npx wrangler dev            # http://localhost:8787, the bucket kept in .wrangler/
```

```console
$ curl -X PUT --data-binary @photo.jpg http://localhost:8787/photo.jpg
stored photo.jpg, 48213 bytes
$ curl -X POST http://localhost:8787/report
photo.jpg 48213
48213 bytes in all
$ curl http://localhost:8787/
photo.jpg
report.txt
$ curl -o back.jpg http://localhost:8787/photo.jpg
```

An object's bytes cross as they are, binary or not: the build asks for
`--host-boundary=streaming`, so the bodies leave the JSON envelope. The glue holds what a
program writes to a value and puts it whole when the value is finished, since R2 takes a
stream only of a known length.

## The same file elsewhere

The program says nothing about where its files are:

```bash
LIB=../../../rontolisp-java-wasi-blobstore/src/main
API="--java-source-path ../../../rontolisp-java-wit/src/main/java:$LIB/java:$LIB/resources"
JARS=rontolisp-java-wit.jar:rontolisp-java-wasi-blobstore.jar
PORT=8080 rontolisp Uploads.java $API                  # the interpreter: ./blobstore/uploads/
rontolisp Uploads.java $API -o uploads.wasm --component
wash dev                                               # wasmCloud: http://localhost:8000
```

Under a JDK (`java -cp $JARS Uploads.java`), on the interpreter and on
the JVM the provider `FileBlobstore` keeps a container as a directory of `./blobstore`
(or of the directory `BLOBSTORE_DIR` names), an object as a file in it. A component's
store is its host's: [`.wash/config.yaml`](.wash/config.yaml) builds the component and
`wash dev` (wasmCloud 2.12.3) serves it with its own store, kept in memory. wasmtime has
no `wasi:blobstore`.

## Deploying to Cloudflare

```bash
npm install
npx wrangler login
npx wrangler r2 bucket create rontolisp-hello-blobstore
./build.sh
npx wrangler deploy
```
