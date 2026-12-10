# `java.lang.reflect.Proxy`: what a proxy class does not answer yet

Difficulty: Medium

A proxy class is Java source written where the program is compiled (`JavaProxies`;
`.kb/java-frontend.md`, "Proxies"). Where it answers differently from JDK 25, measured
2026-12-10, all four backends alike (the probes and the JDK's answers:
`.todo/artefacts/o15-java-lang-reflect-proxy-from-reachability-metadata`):

- **A proxy class's own members by reflection.** `getMethods()`, `getMethod("greet", ..)`,
  `getDeclaredFields()`, `getDeclaredConstructors()` and
  `getConstructor(InvocationHandler.class)` are refused (`UnsupportedOperationException: ..
  whose members the program does not keep ..`), and `getDeclaredMethods()` lists the method
  finding the class's `Method` objects beside the interfaces' (2 for one method, a JDK's 5).
  The API specification says `getMethods` includes the interfaces' methods and `getMethod`
  finds them, and making an instance by the constructor taking the handler is the way it
  documents beside `newProxyInstance`. A method of an interface invoked on a proxy
  (`Greeter.class.getMethod("greet", String.class).invoke(proxy, "x")`) works.
- **`Proxy.getProxyClass`** (deprecated) and **`InvocationHandler.invokeDefault`** are not
  in the library: a statement naming one throws where it runs.
- **One method a signature.** Where the methods of a signature return different types
  (`Object v()` in `P`, `String v()` in a `Q` extending it) or a bridge stands for one
  (`put(String)` over `put(T)`), JDK 25 returns the handler's wider answer through the wider
  interface and hands another `Method` than the foremost interface's (`Order`, `Methods`);
  here the call is a `ClassCastException` and the `Method` the foremost's, the
  specification's rule.
- **A list holding a local interface** has no class (Java source cannot name the interface)
  and is refused in the words of a list no entry declares, which mislead: declaring it does
  not help.
- **Which of several conflicting signatures a refusal names** (`Signatures`, `Which`).
- **The loader is not asked** (`Classes`: a JDK refuses an interface the loader given does
  not see).

None is on the path of a Spring MVC controller (`.kb/webmvc-fn-lite.md`, "Annotated
controllers"). Decide each by what a program meets, a java-spec assertion first for each
taken; the API specification and probes only (`.kb/java-frontend-provenance.md`); a program
reaching no `newProxyInstance` stays byte-identical; four backends.
