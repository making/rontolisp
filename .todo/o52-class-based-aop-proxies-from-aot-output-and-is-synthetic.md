# Class-based AOP proxies from what Spring's AOT engine writes, and `Class.isSynthetic()`

Difficulty: Medium

Filed 2026-12-15 by o28, which reads a class no source declares from its class file
(`.kb/java-frontend.md`, "A class no source declares: its class file") and so runs a proxied
`@Configuration` from the CGLIB classes Spring's AOT engine writes. A proxy of a class through
Spring AOP -- `@Lazy` on an injection point of a class type, a scoped proxy with
`proxyMode = TARGET_CLASS`, advice on a class with no interface -- goes through
`DefaultAopProxyFactory.createAopProxy`, which asks `ClassUtils.isLambdaClass` and so
`Class.isSynthetic()`, which the library lacks: the call is a `NoSuchMethodError` where it runs.

Decided 2026-12-15 (o28): `isSynthetic()` stays out until a program needs it. A JDK answers
`true` for a lambda's class alone (probe: three lambdas `true`; an anonymous class, the program's
class, an array, a primitive and an interface `false`), which the lambdas' kind bit gives
(`(kind & 1 << 29) != 0`). Measured with it (raw / gzip -9): the proxied rest-controller
`WebMvcApplication` Worker +6,276 / +3,557 (`ObjenesisCglibAopProxy` and what it reaches),
spring-di's Preview 1 +334, `Application`'s Worker byte-identical.

Goal: a program with such a proxy answers as a JDK does on the four backends and a Worker,
starting from what the AOT engine wrote. To find out first, by probes on a JDK in AOT mode and
in native-image: which proxy classes the engine writes for each case, what `ObjenesisCglibAopProxy`
does where Objenesis cannot make an instance (`SpringObjenesis.isWorthTrying`, the fallback to
the constructor), and what the class-file reader is asked that CGLIB's configuration classes did
not ask (`Factory`'s methods, `useFactory`). Then `isSynthetic()` with its cost recorded.
