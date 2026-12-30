# rontolisp-java-wasi-config

`wasi:config/store@0.2.0-rc.1`, the settings a host keeps for a program by name (a
database's address, a password), for a Java program compiled by rontolisp. It is a
`@WitImport` interface of [`rontolisp-java-wit`](../rontolisp-java-wit), its one dependency.

- `am.ik.rontolisp.wasi.config.Config`: `get` answers a setting's value, empty where there
  is none, `getAll` every setting; a host that cannot answer throws a `WitException`
  carrying a `Config.Error`.
- `EnvironmentConfig` is the provider a JDK, and rontolisp's interpreter and JVM, find
  (`META-INF/services`): the environment variables, `getAll` sorted by name. A WebAssembly
  component's host, and a `--no-wasi` module's glue (a Worker's variables and secrets), are
  the settings there.
- The WIT, `wit/config.wit` beside the package, is in `src/main/resources`.

The manual's page is
[WIT interfaces and worlds](https://making.github.io/rontolisp/docs/en/java/wit.html#a-programs-settings);
the example is [`examples/cloudflare-workers/hello-config/`](../examples/cloudflare-workers/hello-config).

```bash
../mvnw -f rontolisp-java-wit/pom.xml install
../mvnw -f rontolisp-java-wasi-config/pom.xml spring-javaformat:apply verify
```

A program compiled by rontolisp takes both modules' sources jars on its source path
(`--java-source-dep am.ik.rontolisp:rontolisp-java-wasi-config:VERSION`, which brings
`rontolisp-java-wit`'s); a JDK takes the two jars on its class path. `VERSION` is the newest on
[Maven Central](https://central.sonatype.com/artifact/am.ik.rontolisp/rontolisp-java-wasi-config).
