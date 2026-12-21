# Spring's RestClient over the JDK's client

Difficulty: Medium

A `RestClient` over `JdkClientHttpRequestFactory` -- what `RestClient.builder()` picks with no
other client on the class path -- answers no request at any level (measured 2026-12-21, the Boot
example plus a `@RestController` asking an origin): its first call is a 500,
`NoClassDefFoundError: .. JdkClientHttpRequest cannot be linked: .. OutputStreamPublisher cannot be
read: .. ReactiveAdapterRegistry.java:269:24: cannot find symbol: class Flow.Publisher`
(`.kb/java-frontend.md`, "One thread of a component", the `RestClient` bullet).

With a `java.util.concurrent.Flow` of the API's interfaces (tried the same day) the Boot example no
longer compiles: `ReactiveAdapterRegistry` is read, and its `MutinyRegistrar` names
`io.smallrye.mutiny.Uni.createFrom()`, a qualified name of a class no source has, which the front
end refuses at the compile (`:403:20: cannot find symbol: variable io`); only a JDK package's
(`JavaClasses.namesPlatformClass`) throws where it runs.

Plan:

1. A qualified name of a class no source has, in a library's code, throws where it runs, as a JDK
   package's does; then `Flow` (JDK 25's answers: `defaultBufferSize()` 256, `Publisher` a
   `@FunctionalInterface`, `Processor` extending both).
2. Measure what reading `ReactiveAdapterRegistry` costs every Spring program: no Worker's raw may
   grow (hello-mvcfn-spring, mvcfn-spring, rest-controller, the Boot example's).
3. The `RestClient` Boot component at `closed`: its size and first request beside the example's,
   and a GET answered through `RestClient` on `component-closed` (a request body needs
   `BodyPublishers.fromPublisher`).
