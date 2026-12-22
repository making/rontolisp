# o76: the probes

What each rule of the item was decided by. JDK 25.0.5.1 (Oracle GraalVM 25.0.5.1+4.1), node
24.22.3, wasmtime 51.0.0; run 2026-12-22. Written here; nothing is copied or translated
from a JDK or its tests.

## `class-literal/`: the class object of a class a JVM loads and cannot link

`geo.Adapter` stores a value as an interface taken away (`org.marks.Trust`), `geo.Guard`
catches a class taken away, `geo.Watch` extends `Guard`, `geo.Under` extends a class taken
away. Compiled whole, then run with `org/marks/` left off the class path:

```bash
javac -d all $(find src -name '*.java') && mkdir run && cp -r all/app all/geo run/
(cd run && java -cp . app.Main)
```

`jdk.out` is what JDK 25 printed. The specification's part: loading a class links nothing
(JVMS 5.4), a class literal resolves its class (JVMS 5.4.3.1, `ldc` in 6.5), and a constant
variable is inlined where it is read (JLS 13.1), line 7's `kept`.

| line | asked | JDK 25 |
| --- | --- | --- |
| 1-2 | the literal's names, modifiers, package, `isAssignableFrom`, `isInstance`, superclass, interfaces | answered |
| 3 | the class under it: `isAssignableFrom`, its superclass the same object | answered |
| 4 | `Class.forName(name, false, loader)` | the literal's object; `false` (a `LinkageError`) where the superclass is gone, `false` for a name nobody has |
| 5 | `Class.forName(name)` | `NoClassDefFoundError` |
| 6 | `getDeclaredMethods`, `getDeclaredFields`, `getDeclaredConstructors`, `getMethod`, a lookup on the literal | `NoClassDefFoundError`; `getAnnotations` answers |
| 7 | a static call, `new` | `NoClassDefFoundError`; a constant is its value |
| 8 | the literal after the failures | answered; `newInstance` and the literal of a class whose superclass is gone throw |
| 9 | `instanceof`, casts, `cast`, the array type, an array of it, `getEnclosingClass` | answered; `getDeclaredClasses` throws |

The subset answers lines 1 to 6 and 8 so on the four backends. It differs at line 7's
constant (it throws) and at line 9's array and class loader, as before the item.

`others/Main.java` (the program's file, in the place of `src/app/Main.java`) asks the same
literal its generic supertypes, type parameters, annotations, package and kinds: `jdk.out`
there, which the subset prints too. The class has no type parameter; of a generic one the
subset answers none.

## `lambda-shapes/`: three shapes of a lambda the lowering's rule does not see

A method reference whose own method returns a class taken away, a captured variable of
such a class, a type argument inferred as one. `jdk.out`: `NoClassDefFoundError:
org/marks/Gone` where each is made. `interp.out`: each is made. `lib/` is the library
(`--java-source-path`), `provided/` what javac alone reads.

## `framing/`: how a request body is framed

`Framing.java` sends five bodies to an origin that echoes what it was sent (`relay/origin.py`;
the address in `main` is the origin's): `ofString`, `ofByteArray`, `ofInputStream`,
`fromPublisher(p)`, `fromPublisher(p, 3)`.

| | |
| --- | --- |
| JDK 25 | a length, a length, chunked, chunked, a length |
| the interpreter, `-o Framing.class`, `--native` | a length for each |
| `--component` under `wasmtime run -S http=y` | chunked for each |

## `relay/`: `examples/java/spring-boot-rest-client` beside a JDK

`relay-probe.sh KIND TARGET [REQUEST...]` starts `origin.py` and the program -- `jdk` the
jar, `serve` the component under `wasmtime serve`, `worker` the directory `target/worker`
under node through `worker-host.mjs` -- each on a free port, and prints each request's
answer. `jdk.txt`, `component.txt` and `worker.txt` are the eight requests' answers: the
statuses, content types and bodies are the same; what the origin saw of a body sent on
differs as `framing/` says (the component chunks), and node's `fetch` adds `Accept: */*`.
