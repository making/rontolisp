# MVC.fn as the smallest way to run Spring MVC

Difficulty: Medium

The user (2026-12-14): an application that wants a smaller module should be able to choose
MVC.fn and get one. Today the choice buys little. Measured 2026-12-14 on spring-webmvc 7.1.0,
with the closed Worker build of `examples/cloudflare-workers/rest-controller` (its flags, one jar
for all three; raw / gzip -9):

- `examples/java/rest-controller` `Application` (annotations): 3,238,893 / 1,229,125
- `examples/java/mvcfn` (MVC.fn): 3,014,852 / 1,141,984 (-224,041 raw)
- mvcfn, also registering `HandlerFunctionAdapter`, `ResponseStatusExceptionResolver` and
  `DefaultHandlerExceptionResolver` as beans and with their seven HandlerAdapter / resolver
  entries gone from its metadata: 2,774,558 / 1,068,673 (a further -240,294). Behaviour
  not checked.

`DispatcherServlet` falls back to `DispatcherServlet.properties` for every strategy the context
has no bean of, so an MVC.fn program reaches Spring MVC's annotation half
(`RequestMappingHandlerAdapter`, `ExceptionHandlerExceptionResolver`) as soon as their names are
reachable. o27 (the examples' metadata) was told of this; start from what it landed.

1. Break the MVC.fn module down: which of Spring MVC's parts it still holds that a program of
   handler functions never runs (the view resolver, the locale resolver, the flash map manager,
   the view name translator, `DispatcherServlet` paths for a `ModelAndView`, multipart), and
   their bytes.
2. Remove what the program provably never runs: from the compile path where Spring's code
   decides it (a strategy the context has a bean of), or from the example's bootstrap where
   only the application can (a bean registered). The example must stay as short as Spring's
   own MVC.fn documentation reads; a bootstrap listing ten beans is no better DX.
3. Check the four backends against the JDK (`FetchSpecE2eTest#javaHttpServer`'s mvcfn and
   hello-mvcfn-spring cases). Record the sizes for mvcfn, hello-mvcfn-spring and rest-controller
   in `.kb/webmvc-fn-lite.md`, and state the gap between MVC.fn and annotations in
   `doc/en/java/webmvc-fn.md` and its ja mirror.
   Redeploy `rontolisp-hello-mvcfn-spring` only if its raw size gets smaller.
