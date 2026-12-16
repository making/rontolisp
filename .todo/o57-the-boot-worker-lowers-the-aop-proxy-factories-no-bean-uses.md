# The Boot Worker lowers the AOP proxy factories no bean uses

Difficulty: Medium

Measured 2026-12-16 when `Class.isSynthetic()` came in (`.kb/java-frontend.md`, "A class no
source declares: its class file"): `examples/java/spring-boot-webmvc`'s Worker grew +11,863 /
+3,616 B (raw / gzip -9; 7,440,995 -> 7,452,858 on that tree). Before, `ClassUtils.isLambdaClass`
ended in a `NoSuchMethodError` stub, which cut the auto-proxy infrastructure off at
`DefaultAopProxyFactory.createAopProxy`; now the CGLIB and JDK proxy factories lower past
the two checks. The example declares no advice, no scoped proxy and no `@Lazy` injection
point, so on its heap no bean is proxied.

1. Measure first on the current integration: the Worker with and without the two methods
   (a throw-stub build, not a valid one), and which functions the difference holds
   (`-Drontolisp.startup-image.fold.stats=true`, `.fold.reached`, `.fold.edges`).
2. Find what the start-up image already knows that cuts it: the auto-proxy creators'
   advisor lists as the image holds them (empty), the bean post-processors the context
   keeps, `createAopProxy`'s callers. Extend the fold (`.kb/startup-image.md`) where it
   decides the reach, not a pass of its own.
3. `examples/java/rest-controller`, which now proxies three ways, must keep answering
   `GET /proxy` as the JDK does (`java-http-server-spec.yaml`); every other Worker the
   same or smaller.
