# n43. rontolisp-java-wit, and a module of its own for each WASI interface

Difficulty: Medium

`rontolisp-java-api` is meant to be the names rontolisp gives meaning to (`am.ik.rontolisp.wit`:
`WitImport`, `WitExport`, `WitResult`, `WitException`, `WitStream`, `WitFuture`), with no
dependency. It also holds `wasi:config` (`am.ik.rontolisp.wasi.config`, with `EnvironmentConfig`)
and `wasi:blobstore` + `wasi:io` (`am.ik.rontolisp.wasi.blobstore`, `am.ik.rontolisp.wasi.io`, with
`FileBlobstore`), and their `META-INF/services` entries, while `wasi:keyvalue`'s `KeyValueStore`
and its WIT sit in `servlet-httpserver-keyvalue` (`am.ik.servlet.httpserver.keyvalue`). So a
program that only wants `@WitImport` gets two JDK providers on its class path, a WASI draft's
change re-releases the annotations, and keyvalue is where the others are not.

Decided by the user (2026-11-30):

- `rontolisp-java-api` -> `rontolisp-java-wit`: `am.ik.rontolisp.wit` only.
- One module per WASI interface, `rontolisp-java-wasi-*`, each depending on `rontolisp-java-wit`:
  - `rontolisp-java-wasi-config`: `Config`, `EnvironmentConfig`, the WIT, the service entry.
  - `rontolisp-java-wasi-blobstore`: `Blobstore`, `Containers`, `Types`, `FileBlobstore`, the
    WIT with `deps/io`, and `wasi:io`'s `Streams` / `Errors` (blobstore is their only user; a
    `rontolisp-java-wasi-io` when a second one comes).
  - `rontolisp-java-wasi-keyvalue`: `KeyValueStore` and `MemoryKeyValueStore` moved out of
    `servlet-httpserver-keyvalue` into `am.ik.rontolisp.wasi.keyvalue`, the WIT with them;
    `servlet-httpserver-keyvalue` keeps the session store and depends on it.
- Package names `am.ik.rontolisp.wit` / `am.ik.rontolisp.wasi.*` stay.

What changes with it (`git grep rontolisp-java-api`, `git grep 'am.ik.rontolisp.wasi'`):

- The modules' poms and their deploy workflows (`.github/workflows/rontolisp-java-api.yaml`,
  the side modules' jobs that install it first, `ci.yaml`), `.kb/session-workflow.md` ("The side
  modules deploy from their own workflows").
- Dependents: `jdbc-spin-postgres` (wit only), `servlet-httpserver-blobstore`,
  `servlet-httpserver-keyvalue`, `rontolisp-maven-plugin`'s `MavenBuildE2eTest`, the examples
  (`examples/cloudflare-workers/*`, `examples/java/*`, `examples/wit/*`, `examples/examples.yaml`,
  `.wash/config.yaml`), `size-report/measure.sh`.
- The compiler's words: `JavaWitScaffold` prints `--java-source-path rontolisp-java-api/...`;
  `JavaWitImports`' javadoc. Tests that put the library on the source path
  (`JavaWitImportTest`, `java-http-server-spec.yaml`, others found by grep).
- `doc/{en,ja}/java/wit.md` and every other doc page naming the module, `.kb/java-frontend.md`,
  `.kb/servlet-httpserver.md`, `.kb/wasm-import.md`, `.kb/jdbc-spin-postgres.md`,
  `THIRD-PARTY-NOTICES.txt`, the READMEs.
- A program's output must not change: the compiled modules of the examples and the pinned tests
  byte-identical before and after (only paths move), all four backends as before.
