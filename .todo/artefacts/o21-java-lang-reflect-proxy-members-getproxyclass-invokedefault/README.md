# `java.lang.reflect.Proxy`: a proxy class's members, `getProxyClass`, `invokeDefault`

Nothing here was read off a JDK's or GraalVM's sources. Each behaviour is the API
specification's (Java SE 25: `Proxy`, `InvocationHandler.invokeDefault`; GraalVM's
Reachability Metadata page for an entry's member flags) or what the probes under `probes/`
printed on JDK 25.0.5.1 and Oracle GraalVM `native-image` 25.0.5.1 (2026-12-10).
`probes/outputs/jdk/<name>.out` is `java -XX:-ShowCodeDetailsInExceptionMessages <name>.java`.

| Probe | Asks |
| --- | --- |
| `Own` | a proxy class's `getMethods`, its public declared methods, constructors and fields; a lookup by name; calls by reflection; the constructor taking the handler; `getProxyClass` and its refusals; `invokeDefault` of an interface's, one above, one overridden, a JDK interface's (`Function.andThen`), and its refusals; a local interface |
| `Defaults` | the order of `invokeDefault`'s refusals: `null`, no proxy, no default method (abstract, static, private, `Object`'s), not in the proxy class, the count, the conversions |
| `Converts` | each argument's conversion to a primitive or reference parameter, and the words of each refusal |
| `Members` | with `probes/META-INF`: members answered where the entry of a computed list declares them (`allPublicMethods`), refused where it does not |

## `native-image` (no file of its output kept: its refusals name the JDK's private members)

- No metadata, lists written as class literals: `getConstructors()` and
  `getConstructor(InvocationHandler.class)` answer; `getMethods()` lists `Object`'s six;
  `getMethod("open")` is `NoSuchMethodException`; `invokeDefault` fails
  (`InternalError`), and an entry naming a private method of the JDK's proxy class makes it
  run.
- An entry `{"type": {"proxy": [..]}, "allPublicMethods": true}` makes `getMethods()` and
  `getMethod` answer the proxy class's methods as a JDK's.

## Where the subset answers differently (all four backends alike)

- Members answer only where an entry declares members or the program reaches
  `getProxyClass`; otherwise refused (`UnsupportedOperationException`, as a library's class
  no entry declares), where `native-image` answers the constructor.
- `equals`, `hashCode`, `toString` listed as `Object`'s; the private members a proxy class
  declares are the subset's.
- `Converts`: a value that is no box given for a primitive parameter is refused without the
  modules a JDK names after it. A `null` for one: no message (a JDK's is its helpful
  `NullPointerException` text where that is on).
- `Own`: a local interface's list is refused (`UnsupportedOperationException`).
- `Own`: `getMethod("nothing")` is refused under `Serializable` (`.todo/o22`).
