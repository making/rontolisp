# rontolisp-java-wasi-keyvalue

`wasi:keyvalue/store@0.2.0-draft2`, a key-value store the host keeps, for a Java program
compiled by rontolisp. It is a `@WitImport` interface of
[`rontolisp-java-wit`](../rontolisp-java-wit), its one dependency.

- `am.ik.rontolisp.wasi.keyvalue.KeyValueStore`: `open` a bucket by its identifier (`""`
  the default), whose `get`, `set`, `delete` and `listKeys` are the draft's; a failure is a
  `WitException` carrying a `KeyValueStore.Error`. The interface declares what
  [`servlet-httpserver-keyvalue`](../servlet-httpserver-keyvalue)'s session store calls.
- `MemoryKeyValueStore` is the provider a JDK, and rontolisp's interpreter and JVM, find
  (`META-INF/services`): a store in memory, the default one only. A WebAssembly component's
  host, and a `--no-wasi` module's glue (a Worker's KV namespace), are the store there.
- The WIT, `wit/keyvalue.wit` beside the package (the draft's `store` verbatim), is in
  `src/main/resources`. Java 21 (`List.getLast`).

The manual's page is [A Servlet application](../doc/en/java/servlet.md#sessions-in-wasikeyvalue).

```bash
../mvnw -f rontolisp-java-wit/pom.xml install
../mvnw -f rontolisp-java-wasi-keyvalue/pom.xml spring-javaformat:apply verify
```

A program compiled by rontolisp takes both modules' sources on its source path, this one's
resources with them (`--java-source-path
rontolisp-java-wit/src/main/java:rontolisp-java-wasi-keyvalue/src/main/java:rontolisp-java-wasi-keyvalue/src/main/resources`);
a JDK takes the two jars on its class path.
