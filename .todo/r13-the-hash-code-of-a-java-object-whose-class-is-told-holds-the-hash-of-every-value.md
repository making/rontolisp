# The hash code of a Java object whose class is told holds the hash of every value

Difficulty: Medium

`p.hashCode()` through an interface, `Objects.hashCode(p)` and `Objects.hash(x, s)` are `%hash`, whose last arm
`%java-hash-code` holds every value's: 7.5 KB at `size`. Only a program with no hash map loses it: a map holds `%hash` for
its keys, and every listed Java program that holds `%hash` has one (`hello-servlet`, `hello-session`, `examples/java/shop`,
`http`, `logging`; 2026-12-31).

Measured 2026-12-31 at `--optimize=size`, raw / gzip -9 B, one hash code printed:

| Program | Size |
| --- | --- |
| a record's own `hashCode()` | 4,184 / 2,427 |
| a record holding a record | 4,561 / 2,639 |
| `hashCode()` through an interface of two records | 12,007 / 6,096 |
| `Objects.hashCode(p)` of a record | 11,667 / 5,918 |
| `Objects.hash(x, s)` of an `int` and a `String` | 11,347 / 5,825 |

`equals` needs nothing, and the text of such an object is done (`.kb/java-frontend.md`, "The text of an object whose type
tells its classes"): the pieces below are its.

## Plan

1. `hashCode()` through a type that tells its classes (`JavaLowering.told`) is `toldCall`, `Object`'s own arm
   `%java-identity-hash`, while nothing else of the program holds `%hash`; a body lowered before something does is lowered
   again, as `toldStrings` has it.
2. `Objects.hashCode` and `Objects.hash` by their arguments' static types (`JavaEmitter.Context.spread`), the library's
   bodies where one tells nothing or `%hash` is held.
3. No program may grow (spring-di at `size`, the Java Workers).
