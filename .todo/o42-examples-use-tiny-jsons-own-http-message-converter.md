# The examples use tiny-json's own TinyJsonHttpMessageConverter

Difficulty: Low

tiny-json 0.5.0 (on Central) ships `am.ik.json.spring.TinyJsonHttpMessageConverter`
(spring-web an optional dependency). It is `rest-controller`'s converter plus a
`TinyJsonHttpMessageConverter(boolean mapAndList)` constructor and the refusal of a non-finite
`Double` or `Float`. The user (2026-12-14) wants the examples to use it, not their own copies.

1. `examples/java/rest-controller` and `examples/java/mvcfn`: delete their own
   converter class, import `am.ik.json.spring`'s, set
   `tiny-json.version` to 0.5.0. The other examples on tiny-json (`guestbook`, `httpbin`,
   `shiori`) to 0.5.0 too, so the repository names one version.
2. The jar now holds `am.ik.json.yavi` (yavi optional) and jspecify's `@Nullable`: confirm the
   compile path reaches neither where it is not used, and the four backends answer as before
   (`FetchSpecE2eTest#javaHttpServer`'s `rest-controller` and `mvcfn` cases, the JDK leg too).
3. Sizes raw / gzip -9 before and after of every module built from those examples
   (`examples/cloudflare-workers/rest-controller`, the components). Redeploy a Worker only if its raw gets smaller.
4. Docs that describe the example's own converter (`doc/en/java/spring-mvc.md`,
   `doc/en/java/webmvc-fn.md`, their `doc/ja` mirrors, the examples' READMEs, `.kb/webmvc-fn-lite.md`, `.kb/servlet-httpserver.md`):
   name tiny-json's class instead.
