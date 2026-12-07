# WebMvc.fn on Spring Framework itself, on a Cloudflare Worker

Difficulty: High

Goal: `examples/java/hello-mvcfn` and `examples/java/mvcfn` compiled against Spring Framework's
own `spring-webmvc` 7.1.0 (from its sources jars), deployable as a Cloudflare Worker: `--no-wasi
--host-output --optimize=size --emit-worker-entry`, within the 3 MB gzip of the Free plan
(`size-report/results/cloudflare-workers.md`).

Measured 2026-12-07 (integration after `c0cffb34a`): both programs compile and answer the served
corpus's requests (1 and 14) as a JDK does on the interpreter, the JVM, a component under
`wasmtime serve`, a Worker module under node and under `wrangler dev`.
`examples/cloudflare-workers/hello-mvcfn-spring` is the Worker (deployed as
`rontolisp-hello-mvcfn-spring`: `wrangler deploy` 17,987.54 KiB / gzip 3,351.51 KiB; the first
request of an instance 372-381 ms CPU, later ones 2 ms, `wrangler tail`). What it took and
what the module is made of: `.kb/webmvc-fn-lite.md`, "Spring Framework itself, compiled";
`.kb/java-frontend.md` (the seven fixes, each in its section).

Left:

1. **Under 3 MiB gzip.** The Worker module is 18,413,359 B / 3,376,880 gzip -9: 232 KB of gzip
   over. Its code is 13,833,088 B, of which the resume bodies are 7,729,649 (6,159 functions;
   8,744 of 23,192 functions and lambdas resumable). The roots (`-Drontolisp.java.resumable`):
   regions of the library's and Spring's monitors held around a call some thread may suspend
   in (`Synchronized.Each.toString()` around `%string`, `CopyOnWriteArrayList.addAll` around
   `Collection.toArray()`, `ConcurrentHashMap.forEach` around `BiConsumer.accept`,
   `SimpleAsyncTaskExecutor.TaskTrackingRunnable.run()`), whose locks a `mayBe` of an
   interface or `Object` type makes every entry's; loops' turns on a volatile access (247
   roots; making Spring's loops turn as the library's do took 7 functions off: measured, not
   made); `ReentrantLock`s taken where no `try` gives them back (76). Each feeds the others: a
   cut must find which seeds keep the cycle. The data, 4,398,175 B (gzip 876,466), carries the
   source path's resources a computed name can find (60 XSDs, 7 TLDs, 9 GIFs, FreeMarker
   macros): a name bounded by what reaches `ClassPathResource`'s path. The backend levers of
   `.todo/o03-spring-di-the-wasm-as-small-as-it-goes.md` scale with the module.
2. **Pinned by a test**: the served corpus (`FetchSpecE2eTest`, `java-http-server-spec.yaml`)
   and `examples.yaml` hold the lite programs only. Each leg of a Spring one compiles Spring
   (2 min, 7 min of CPU on 64 cores): its cost on CI's 4 vCPUs (240 s a process) first.
3. **The log**: two INFO lines a JDK's has not (`Failed to introspect annotations on class
   rontolisp.internal.Environment`: Spring scans the `systemEnvironment` bean, whose class is
   the library's own, for `@ControllerAdvice`).
4. **`mvn -Pspring package`** of `examples/java/hello-mvcfn` skips the wasm goal: the metadata
   lives in the Worker example.
5. **A library class's own generic signature costs `examples/java/spring-di` +21,350 B** as
   arms of `%class-generic`; the JDK classes' lines of text (`jdkGenericLine`) would carry them.
