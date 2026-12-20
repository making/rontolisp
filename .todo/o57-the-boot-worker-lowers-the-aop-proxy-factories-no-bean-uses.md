# The Boot Worker lowers the AOP proxy factories no bean uses

Difficulty: High

`examples/java/spring-boot-webmvc` proxies no bean, yet its Worker keeps the CGLIB branch
of `DefaultAopProxyFactory.createAopProxy` (97 functions past `Class.isSynthetic()`,
+15,791 / +3,630 B). Measured 2026-12-17 (`.kb/startup-image.md`, "What keeps the AOP proxy
factories reached"): the premise that the auto-proxy creators' empty advisor lists cut it
was wrong. Two callers reach `ProxyFactory.getProxy`, and only both stopped free it:
`AbstractAutoProxyCreator.createProxy` (alone -1,151 B) and
`ContextAnnotationAutowireCandidateResolver.buildLazyResolutionProxy` (alone -590 B). Neither
is a decision the walk can make today, nor with the floods of the reach stopped alone: with
the hello world's six flood entries held both stay reached; with them and both callers held the Worker
is -19,391 / -7,113 B below the six alone.

Plan; measure first. Spring Boot's reach floods whatever this decides (`.kb/startup-image.md`, "The
fine walk first": what is not closed), so a decision here moves the module by these bytes at most:

1. `createProxy`: `getAdvicesAndAdvisorsForBean` answering `DO_NOT_PROXY`. Needs the creator
   receiver to be the heap's instance alone (no reflective construction of the creator
   classes), `length` of a heap array that no code can resize answering its count (the
   helper's `cachedAdvisorBeanNames` is the start-up's empty array), and the
   `new ArrayList<>()` `findAdvisorBeans` answers then kept apart so that `isEmpty()` is
   decided.
2. `buildLazyResolutionProxy`: `isLazy(descriptor)` answering nil. The program writes `@Lazy`
   only on non-void `@Bean` methods (`WebMvcConfigurationSupport.mvcPreFlightRequestHandler`,
   Boot's task executor), so no field, parameter, constructor or void method carries it and
   no annotation type is meta-annotated with it. The walk must see that through the
   annotation tables (`annotations0`'s element kinds) and through
   `AnnotationUtils.findAnnotation(annotationType, Lazy.class)`.
3. Verify: `examples/java/spring-proxies` (three kinds of proxy) answers `GET /proxy` as the
   JDK on every leg (`FetchSpecE2eTest#javaHttpServer`, `-Drontolisp.fetch-spec.profiles=spring`);
   every other Worker the same or smaller. Pin each decision with a test that fails where the
   decision would cut a branch a run takes.
