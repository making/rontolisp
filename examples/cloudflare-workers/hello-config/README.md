# hello-config — a Java program's settings on a Worker

[`Greeting.java`](Greeting.java) reads its settings through `wasi:config/store`, with the
`Config` of [`rontolisp-java-api`](https://github.com/making/rontolisp/tree/develop/rontolisp-java-api):
`GREETING`, a variable, and `ADMIN_TOKEN`, a secret, which `/settings` asks for before it
lists the names of the settings (never their values). On a Worker the settings are the
Worker's `env`, which the generated glue answers `wasi:config` from.

```bash
./build.sh                                     # Greeting.java -> src/worker.wasm + src/worker.js + src/index.js
echo 'ADMIN_TOKEN=let-me-in' > .dev.vars       # the secret, for wrangler dev
npx wrangler dev                               # http://localhost:8787
```

```console
$ curl http://localhost:8787/Workers
Hello, Workers!
$ curl -H 'Authorization: Bearer let-me-in' http://localhost:8787/settings
ADMIN_TOKEN
GREETING
```

`GREETING` is the `vars` entry of [`wrangler.jsonc`](wrangler.jsonc). A secret is never
written there: `wrangler dev` reads `.dev.vars`, and a deployed Worker takes it from
`npx wrangler secret put ADMIN_TOKEN`.

## The same file elsewhere

The program says nothing about where its settings come from:

```bash
API="--java-source-path ../../../rontolisp-java-api/src/main/java:../../../rontolisp-java-api/src/main/resources"
GREETING=Hi ADMIN_TOKEN=t PORT=8080 rontolisp Greeting.java $API      # the interpreter: the environment
rontolisp Greeting.java $API -o greeting.wasm --component
wasmtime serve -S cli -S config -S config-var=GREETING=Hi -S config-var=ADMIN_TOKEN=t greeting.wasm
```

Under a JDK (`java -cp rontolisp-java-api.jar Greeting.java`), on the interpreter and on
the JVM the settings are the environment variables, which the library's provider
`EnvironmentConfig` reads; in a component, wasmtime's own `wasi:config` (`-S config-var`).

## Deploying to Cloudflare

```bash
npm install
npx wrangler login
./build.sh
npx wrangler secret put ADMIN_TOKEN
npx wrangler deploy
```
