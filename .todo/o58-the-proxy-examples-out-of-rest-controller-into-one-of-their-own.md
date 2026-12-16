# The proxy examples out of rest-controller, into one of their own

Difficulty: Medium

The user's request (2026-12-16): `examples/java/rest-controller` stays a simple
`@RestController` example; what shows Spring's proxies goes to an example of its own.

Two changes put proxies into it: the proxied `@Configuration` read from the CGLIB class the AOT
engine writes (`WebConfig`'s converter bean called from `configureMessageConverters`,
`ConverterController`, `GET /converter`, 2026-12-15) and the class-based AOP proxies
(`ProxyController`, `WebConfig`'s scoped proxy, `@Lazy` injection and advised
`ProxyFactoryBean`, `GET /proxy`, 2026-12-16). Before them the example's sources were those of
commit 245673c11 (`Application`, `HelloController`, `WebMvcApplication` under
`@EnableWebMvc`, `WebConfig` adding the converter).

1. A new example (e.g. `examples/java/spring-proxies`, a Maven project as the other Spring
   examples are: the plugin's `process-aot`, the `wasm` goal, `exec:exec` on a JDK) with both
   demonstrations, its README, and its cases moved from `rest-controller`'s in
   `java-http-server-spec.yaml` / `FetchSpecE2eTest` (the `spring` profile) and
   `examples/examples.yaml`, answering as the JDK does on the legs they ran on.
2. `examples/java/rest-controller` back to the simple example: its sources, metadata, README
   and spec cases as before the two changes, except what later unrelated changes made.
3. Docs and `.kb` that cite `rest-controller` for the proxies (`doc/{en,ja}/java/spring-mvc.md`,
   `classes.md`, `index.md`, `.kb/java-frontend.md`) point at the new example; en/ja in the
   same commit.
4. Sizes (raw / gzip -9): `rest-controller`'s modules and Worker
   (`examples/cloudflare-workers/rest-controller`) before and after, expected the same as or
   smaller than before the two changes; the new example's modules recorded.
