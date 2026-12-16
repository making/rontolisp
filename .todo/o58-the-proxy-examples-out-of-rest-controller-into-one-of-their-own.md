# The proxy examples out of rest-controller, into one of their own

Difficulty: Medium

The user's request (2026-12-16): `examples/java/rest-controller` stays a simple
`@RestController` example; what shows Spring's proxies goes to an example of its own.

Partial (2026-12-16, integration `93bf5400e`): the move is done and verified on the JDK,
`jdk-aot`, interpreter and JVM legs of `FetchSpecE2eTest#javaHttpServer`; the wasm EH legs
(`component`, `reactor`) and the `closed` Worker are skipped in the spec and remain.

Done in the commits of this item:

1. `examples/java/spring-proxies`: `Application` (the `@EnableWebMvc` component-scan main),
   `WebConfig` (proxied `@Configuration`, scoped proxy, `@Lazy`, advised `ProxyFactoryBean`),
   `ConverterController`, `ProxyController`, the pom (`process-aot`, component and closed
   Worker `wasm` executions, `exec:exec`), README, Commons Logging metadata; its cases in
   `java-http-server-spec.yaml` moved from `rest-controller` (`aot: true`).
2. `examples/java/rest-controller` back to the unproxied `WebConfig` (`proxyBeanMethods =
   false`, no converter `@Bean`), the two controllers removed, README and
   `cloudflare-workers/rest-controller` README back, spec cases removed; all its legs pass.
3. `doc/{en,ja}/java/spring-mvc.md`, `examples/java/README.md`, `.kb/java-frontend.md` cite
   `spring-proxies`; the doc's WebConfig sample is unproxied again.

Found (measured 2026-12-16, also with the exec jar of `fe4e408cb`): the proxy program's
AOT output fails the wasm EH backends. Compiling
`WebConfig$$SpringCGLIB$$FastClass$$1.invoke` (an async resume body whose protected form is
a 44-level `if` chain) throws `WasmCarriedLocals: Carry[pushStart=897, pushEnd=919,
popStart=18189, popEnd=18211] is not a carry` in `component` and `reactor`: at the handler-case's
`END try_table` the emitted block depth is one more than `ctx.wasmCtrlDepth` says -- one
`block` opener emitted uncounted after the `%break` block inside the protected form. The
`closed` Worker (`--optimize=closed`) starts and answers 500 `the program took a branch its
start-up image found no run takes (--optimize=closed)` on `GET /converter` and `GET /proxy`.
The old `rest-controller-webmvc` failed the same wasm legs at `93bf5400e`.

Also found: Spring's AOT bean definition of a `@Bean ProxyFactoryBean` has an instance
supplier and the generic `FactoryBean<Object>`, so `getType` answers `Object`; injection by
`Speaker` finds no bean on JDK, `jdk-aot`, interpreter and JVM. `WebConfig` now has
`@Primary @Bean Speaker speaker(ProxyFactoryBean speakerProxy)` returning its product.

Remaining:

1. Fix the wasm EH async-resume codegen (block-depth accounting in the protected form of
   `FastClass.invoke`, the `WasmCarriedLocals` claim) and the closed start-up image's branch
   fold; then drop the `skip:` map of `spring-proxies` in `java-http-server-spec.yaml` and
   verify `component`, `reactor` and `closed` answer as the JDK does.
2. Sizes (raw / gzip -9): `rest-controller` default `mvn package` at `93bf5400e` before the
   change: component 11,781,518 / 2,505,302, Worker 2,962,245 / 1,057,796; after not
   measured (the `Application` main does not reach `WebConfig`); `spring-proxies`'s modules
   not measurable until 1 is fixed. The doc/README of `spring-proxies` carries no size yet.
