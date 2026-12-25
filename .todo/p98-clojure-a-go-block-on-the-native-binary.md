# Clojure: a go block on the native binary

Difficulty: High

The native binary refuses a program that requires `clojure.core.async` as it lowers, where
the jar runs it (`.kb/clojure-frontend.md`, "core.async and tools.analyzer.jvm (g87)").
Measured 2026-12-25 (Linux x86-64, GraalVM 25.0.5), after 7.0 s wall and 8.2 s CPU, the time to
the namespace's first go block:

```
.../core.async-1.6.681.jar!/clojure/core/async.clj:514:6: in macro `clojure.core.async/go`:
error reading field TYPE: java.lang.NoSuchFieldException: TYPE
```

That is `Void/TYPE` alone (the eight other `TYPE`s answer), but not the only thing: the
tracing agent (`-agentlib:native-image-agent`) over the one-line probe on the jar asks 303
types, 209 of them outside the image's metadata, most of them by name only. What the probe
then does with one, each tried on the binary by itself:

| Construct | The binary |
|---|---|
| `(ReentrantLock.)`, `Executors/newFixedThreadPool` | `No such class: java.util.concurrent.locks.ReentrantLock` |
| `(AtomicReferenceArray. 2)` | `No matching ctor found` |
| `(proxy [ThreadLocal] [] (initialValue [] 41))` | `java:subclass: java.lang.ThreadLocal has no method initialValue` |
| `(clojure.reflect/reflect String)` | the process ends in a `MissingReflectionRegistrationError` of `Class.isArray` |
| `(org.objectweb.asm.Type/getDescriptor String)`, asm 9.2 in `deps.edn` | `No such class: org.objectweb.asm.Type` |

Three kinds of blocker, the last two not a matter of registration:

1. Reflection on JDK types: `Void`, the members of `Class`, `Method`, `Field`, `Constructor`
   the shipped `clojure.reflect` calls, and the `java.util.concurrent` classes of
   `clojure.core.async.impl`. `ClojureHostImageTypesTest` pins the list to what the front end
   names, because each entry costs image size, the browser playground's too: weigh the bytes.
   The crash is worth its own fix whatever becomes of the rest: a member an image refuses is a
   refusal the program can catch.
2. A `proxy` of a class: an image defines no class at run time.
3. A class of a dependency's jar: an image loads none. The wasm targets read some from their
   class files ("Portable reading of a dependency's Java class").

Decide first whether the binary should run it at all, or say in one sentence, before it
lowers, that the program needs the jar.

Done when the one-line probe prints `1` on the binary, or the binary names the jar and
`doc/en/clojure` says so, with the crash of `clojure.reflect` gone either way.
