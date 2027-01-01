# Clojure: host members the native binary holds no registration for

Difficulty: Medium

Each case of `clojure-spec.yaml` run by itself (694, 2027-01-02): 15 stop on the binary's interpreter
and pass on the jar. Each is a refusal naming the jar (`.kb/java-interop.md`, "What an image lacks is a
refusal the program catches"), so nothing is wrong, but most need only a registration:

| Cases | Refused | Example |
|---|---|---|
| 4 | `NullPointerException.getMessage`, which overrides the registered `Throwable.getMessage` | `(try (Double/valueOf nil) (catch NullPointerException e (.getMessage e)))` |
| 3 | rontolisp's own views: `put`/`putAll` of `RontoJavaMapView`, `isAssignableFrom` of `RontoJavaHandle` | `(.put {:a 1} :b 2)` |
| 2 | `Class.isArray`, `Class.getModifiers` (all of `clojure.reflect`) | `(.isArray String)` |
| 1 | `Map.put` of what `Collections/synchronizedMap` answers | `(.put (java.util.Collections/synchronizedMap (java.util.WeakHashMap.)) 1 2)` |
| 2 | the constructors of `BigInteger` and `DateTimeFormatterBuilder` | `(java.math.BigInteger. "12")` |
| 2 | `java.awt.Point` | `(java.awt.Point. 1 2)` |
| 1 | a subclass of `ThreadLocal`, which no registration gives | `(proxy [ThreadLocal] [] ...)` |

Also refused, in no case: `hasNext` of an `ArrayList`'s iterator and `getKey` of a `HashMap`'s entry
(`No matching method`: the run-time class is a private one the image holds no member of, the interface
declaring the member registered without its methods), `(str java.util.concurrent.TimeUnit/SECONDS)`,
`(System/getenv "HOME")`, and a decimal read back from an `ArrayList`.

Two rules would cover more than a list of names: call the registered declaration a member overrides
(`Throwable.getMessage` reaches the override), and register the methods of the interfaces a registered
class answers. `ClojureHostImageTypesTest` pins the list against the front end's tables
(`HOST_CALLABLE_CLASSES`, `HOST_STATIC_CLASSES`), so the tables grow, not the JSON alone. Measure the
binary's size and start before and after, and the playground's wasm, which reads the same file.

Done when the spec's cases run on the binary but for the ones named here as what an image cannot do,
with a test that says which.
