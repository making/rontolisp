# A `@RestController` on Spring Framework, as a Cloudflare Worker: deployed

Difficulty: Low

Waits for the user's permission to deploy a new Worker.

Done 2026-12-10 (`.kb/webmvc-fn-lite.md`, "Annotated controllers", "The example"):
`examples/java/rest-controller` and its Worker `examples/cloudflare-workers/rest-controller`
(`wrangler.jsonc` name `rontolisp-rest-controller`) answer the JDK's 15 answers on the
interpreter, the JVM, the component, the closed Worker module under node 24 and under
`wrangler dev`; pinned by `FetchSpecE2eTest#javaHttpServer`'s `rest-controller`
(`-Drontolisp.fetch-spec.profiles=spring`); `doc/{en,ja}/java/spring-mvc.md`.

Measured 2026-12-10: the Worker module 5,426,037 B / gzip -9 1,589,082
(hello-mvcfn-spring's 5,237,054 / 1,543,453); the first request of an instance under node 24
412-502 ms (hello-mvcfn-spring's 354-463, in turn), later ones 2-25 ms.

Left:

1. `examples/cloudflare-workers/rest-controller/build.sh`, then `npx wrangler deploy` (never
   over `rontolisp-hello-mvcfn-spring`): the 15 requests of the corpus's `rest-controller`
   against the deployed Worker, and `wrangler tail`'s CPU time of a request that makes the
   instance and of a later one, beside a deployment of hello-mvcfn-spring of the same tree.
2. Record `wrangler deploy`'s size (KiB, gzip) and the CPU in `.kb/webmvc-fn-lite.md` ("The
   example"), the Worker's `README.md` ("Size and start-up") and the row of
   `examples/cloudflare-workers/README.md`.
