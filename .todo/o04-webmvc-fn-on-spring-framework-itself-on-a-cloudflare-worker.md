# WebMvc.fn on Spring Framework itself, on a Cloudflare Worker

Difficulty: High

Goal: `examples/java/hello-mvcfn` and `examples/java/mvcfn` compiled against Spring Framework's
own `spring-webmvc` 7.1.0 (from its sources jars), deployable as a Cloudflare Worker: `--no-wasi
--host-output --optimize=size --emit-worker-entry`, within the 3 MB gzip of the Free plan
(`size-report/results/cloudflare-workers.md`).

Measured 2026-12-07 (integration after `5b3d23dc2`): both programs answer the served corpus's
requests (1 and 14) as a JDK does on the interpreter, the JVM, a component under `wasmtime
serve` and a Worker module under node. `examples/cloudflare-workers/hello-mvcfn-spring` is
deployed as `rontolisp-hello-mvcfn-spring`, its module 14,527,293 B / gzip -9 2,943,586
(`wrangler deploy`: 2,910.04 KiB gzip; 18,413,359 / 3,376,880 before): within the Free plan's
3 MiB. The first request of an instance 305-364 ms CPU (`wrangler tail`), a later one 3-10. What took it
there: the metadata declares the two resources Spring reads by computed names
(`.kb/java-frontend.md`, "Resources"), and a resume body's own bytes came down
(`.kb/async-await.md`, "What a suspend site costs"). Why the resumable functions stay (8,744 of
23,192, nearly half of the code): `.kb/webmvc-fn-lite.md`, "Spring Framework itself, compiled";
the lever left on a JS host is `.todo/o05-java-threads-on-a-js-hosts-own-stacks-jspi.md`.

Left:

1. **Pinned by a test**: the served corpus (`FetchSpecE2eTest`, `java-http-server-spec.yaml`)
   and `examples.yaml` hold the lite programs only. Each leg of a Spring one compiles Spring
   (2 min, 7 min of CPU on 64 cores): its cost on CI's 4 vCPUs (240 s a process) first.
2. **The log**: two INFO lines a JDK's has not (`Failed to introspect annotations on class
   rontolisp.internal.Environment`: Spring scans the `systemEnvironment` bean, whose class is
   the library's own, for `@ControllerAdvice`).
3. **`mvn -Pspring package`** of `examples/java/hello-mvcfn` skips the wasm goal: the metadata
   lives in the Worker example.
4. **A library class's own generic signature costs `examples/java/spring-di` +21,350 B** as
   arms of `%class-generic`; the JDK classes' lines of text (`jdkGenericLine`) would carry them.
