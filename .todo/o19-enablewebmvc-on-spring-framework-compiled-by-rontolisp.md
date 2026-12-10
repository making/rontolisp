# `@EnableWebMvc` on Spring Framework, compiled

Difficulty: Medium

Depends on: o17 (`java.beans`), o15 (proxies), o18 (the example and its converter).

Goal: o18's controller under the configuration most Spring MVC applications without Spring
Boot write -- an `AnnotationConfigWebApplicationContext` given `register(WebConfig.class,
HelloController.class)`, `WebConfig` a `@Configuration(proxyBeanMethods = false) @EnableWebMvc`
`WebMvcConfigurer` adding the tiny-json converter in
`configureMessageConverters(HttpMessageConverters.ServerBuilder)` -- answering as a JDK does on
the four targets and as a Worker. Out of scope, said so in the docs: component scanning (it
reads class files, which a compiled program has none of) and a `@Configuration` whose bean
methods are proxied (CGLIB defines classes where the program runs).

Measured 2026-12-10 (`.kb/webmvc-fn-lite.md`, "Annotated controllers"): the JDK answers the 17
requests as o18's bootstrap does; `native-image-agent` lists 174 reflection entries (87 for
o18's), among them `WebMvcConfigurationSupport`'s `@Bean` methods and
`DelegatingWebMvcConfiguration.setConfigurers`, the context's post-processors
(`ConfigurationClassPostProcessor`, `AutowiredAnnotationBeanPostProcessor`,
`EventListenerMethodProcessor`, `DefaultEventListenerFactory`) and
`DefaultFormattingConversionService`; resources `WebMvcConfigurationSupport.class` (the `@Bean`
order, read by ASM, falling back to reflection) and `META-INF/spring.components`. The
interpreter, with that metadata (Spring's and the program's entries) and the probe's stand-ins
for o14/o15, stops in the context's refresh: `CachedIntrospectionResults` ->
`PropertyDescriptorUtils` names `java.beans.PropertyDescriptor` (o17). Seen on the way:
`DefaultConversionService` registers `StringToCurrencyConverter`, whose generic type needs
`java.util.Currency`'s class, absent (`NoClassDefFoundError`); `DefaultFormattingConversionService`
registers more (JSR-354 when present, the `java.time` and number formatters).

Measured again 2026-12-10 after o17 (`java.beans`, `Currency` by code, `HexFormat`,
`InputSource`, `ProtectionDomain` as a type, and a JDK overload the library lacks made a
warning instead of a type error): the interpreter with the stand-ins gets past the
introspection and stops at `requestMappingHandlerMapping`'s parameter
`@Qualifier("mvcApiVersionStrategy") @Nullable ApiVersionStrategy`, whose bean is `null`:
Spring injects it only where it sees the parameter `@Nullable` (JSpecify's type-use
annotation, read through the parameter's annotated type or its annotations).

1. Make Spring see that `@Nullable` as a JDK does (a java-spec case first), run the probe again,
   record what stops it next; for each missing JDK class or member a java-spec case against
   JDK 25, then the member (`Currency`'s locale members if the formatters reach them).
2. The smallest metadata that works (the agent's 174 entries trimmed by measurement, as o18's
   were: no annotation type needed an entry there), kept in the example.
3. A second program of o18's example (or a profile of it) with this bootstrap; the served
   corpus under the `spring` profile; sizes and first-request times against o18's, recorded in
   `.kb/webmvc-fn-lite.md`.
4. `doc/{en,ja}/java/` beside o18's page.

Constraints: provenance rules of `.kb/java-frontend-provenance.md` (Javadoc, ISO 4217 and
probes; nobody reads OpenJDK's sources). Spring Framework's jars as they are.
