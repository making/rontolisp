# Spring's RestClient over the JDK's client

Difficulty: High

What is left (measured 2026-12-21; numbers and the tries in `.kb/java-frontend.md`, "One thread
of a component", the `RestClient` bullet). Done: a library's qualified name of a class no root
has (`io.smallrye.mutiny.Uni.createFrom()`) throws where it runs.

1. `java.util.concurrent.Flow` without a Worker growing. With it (written and measured, not
   kept) every Spring Worker grows (hello-mvcfn-spring +1,645 B raw, mvcfn-spring +632,
   rest-controller +222, the Boot example +621): `ReactiveAdapterRegistry`'s registrars, lowered
   where they threw, sit behind `REACTIVE_STREAMS_PRESENT`, false on a JDK and here (no
   `org.reactivestreams`). A lever: such a `static final` decided where the program is compiled
   (".kb", "A condition the classes the program has decide"), or the user's call to accept the
   bytes. `RestClient` over `JdkClientHttpRequestFactory` needs `Flow` (`JdkClientHttpRequest`
   names `OutputStreamPublisher`); with it a GET answers as a JDK's at `component-closed`.
2. `RestClient.create()` picks `SimpleClientHttpRequestFactory` here (`ClassUtils.isPresent(
   "java.net.http.HttpClient")` is false: a computed `Class.forName`), a JDK the JDK factory.
   A constant passed on to `Class.forName` found (tried) flips 15 presence answers of the Boot
   example (Logback, JUL, Jackson 3, Commons Logging ..) and breaks every request: a class
   literal of a class the subset takes as unlinked throws where a JDK's `ldc` loads it
   (`AbstractJackson2HttpMessageConverter`). Needs that class literal loading without linking,
   then each flipped answer's path checked against the JDK.
3. A request body: `BodyPublishers.fromPublisher` (a `BodyPublisher` a `Flow.Publisher`).
4. The relay component's start-up runs where it starts (the fold's budget): first request
   1.19 s beside the example's 0.33 s.
