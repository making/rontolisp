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

Done (2026-12-16, second round):

1. The wasm legs: a branch's label was written as one byte, so `FastClass$$1.invoke` (47
   cases in a `try` of an async resume) branched past 128 labels into garbage -- not an
   uncounted block (`.kb/do-return-block.md`, "A branch's label is a LEB128"). The closed
   Worker's 500: the start-up fold's join with anything dropped a `Match` read back from an
   `ArrayList` (`.kb/startup-image.md`, "What anything stands for is handed out"). `mvn
   package` read no AOP proxy class: a member class's class file ended `binaryNamed`'s search
   (`.kb/java-frontend.md`, "A member class's class file is no class of its name"). The
   `skip:` map is gone; `FetchSpecE2eTest#javaHttpServer` (`-Drontolisp.fetch-spec.profiles=spring`)
   1280 run, 0 failures: `component`, `reactor` and `closed` answer as the JDK.
2. Sizes by `mvn package` (raw / gzip -9): `rest-controller` component 11,781,518 / 2,505,302
   -> 11,775,515 / 2,503,753, Worker 2,962,245 / 1,057,796 -> 2,952,894 / 1,054,748 (the
   deployed bytes); `spring-proxies` component 14,285,884 / 2,974,718, Worker 3,897,631 /
   1,366,483, in its README.
