# wit/filesystem -- a Java program on the host's own wasi:filesystem

[`Notebook.java`](Notebook.java) is a notebook in the directory the host opened for the
program: it makes a directory, writes two notes into it, lists it, reads a note back and
removes everything again. It calls `wasi:filesystem/types@0.3.0` and
`wasi:filesystem/preopens@0.3.0` through [`Filesystem.java`](Filesystem.java) and
[`Preopens.java`](Preopens.java), Java interfaces annotated `@WitImport`
([WIT interfaces and worlds](../../../doc/en/java/wit.md)) and checked against
[`wit/filesystem.wit`](wit/filesystem.wit), upstream's members trimmed to the ones the
program calls.

What the host answers in pieces is a type of `rontolisp-java-wit`:

| WIT | Java | In `Notebook.java` |
| --- | --- | --- |
| `result<T, E>` | `WitResult<T, E>`, or the ok arm with a `WitException` thrown | `createDirectoryAt`, `openAt`, `getType` |
| `async func` | a method that waits for the answer | `createDirectoryAt`, `openAt`, `getType`, `removeDirectoryAt`, `unlinkFileAt` |
| `stream<directory-entry>` | `WitStream<DirectoryEntry>` | `readDirectory`'s entries |
| `stream<u8>` the host answers | `InputStream` | `readViaStream` |
| `stream<u8>` the program hands | `Consumer<OutputStream>` | `writeViaStream` |
| `future<result<_, E>>` | `WitFuture<Void>` | beside each stream |
| `flags` | a `Set` of an enum | `openAt`'s flags |

A note is also read through `java.nio.file`, beside the interface. In a component that is
the runtime's own file I/O, and the component imports `wasi:filesystem` once, for both:
the interfaces are part of its own WASI surface.

Under a JDK, on the interpreter and on the JVM,
[`LocalPreopens.java`](LocalPreopens.java), named in
[`META-INF/services/Preopens`](META-INF/services/Preopens), answers over `java.nio.file`,
the working directory its one directory, with `WitStream.of`, `WitFuture.of` and an
`OutputStream` of its own. In a component the host answers. The output is the same:

```bash
API="--java-source-path ../../../rontolisp-java-wit/src/main/java"
rontolisp Notebook.java $API                                   # interpreter
rontolisp Notebook.java $API -o Notebook.class && java Notebook  # JVM
rontolisp Notebook.java $API -o notebook.wasm --component
wasmtime run --dir . notebook.wasm                             # wasmtime's wasi:filesystem
```
```console
opened:      . Directory[]
notebook/:   created
again:       Exist[]
listed:      monday.txt RegularFile[], tuesday.txt RegularFile[]
monday.txt:  bought milk
tuesday.txt: drank it
sunday.txt:  NoEntry[]
not empty:   NotEmpty[]
removed:     notebook/
```

`--dir .` opens the working directory for the component. Commands say `rontolisp`, the
native binary; with the executable JAR it is
`java -jar ../../../target/rontolisp-0.1.0-SNAPSHOT-exec.jar`.
