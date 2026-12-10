# `Class.getMethod(name)` with no types, naming no method, refused under an unheld JDK interface

Difficulty: Medium

Measured 2026-12-10 (JDK 25.0.5.1 against the interpreter): a program class implementing
`java.io.Serializable`, asked `getMethod("nothing")`, throws
`UnsupportedOperationException: getDeclaredMethod("nothing") of java.io.Serializable, whose
members the program does not keep, ..` where a JDK throws `NoSuchMethodException`. A proxy
class whose members are answered meets it too (`Proxy` implements `Serializable`). The walk
of `Class.publicMethod` asks `declaredMethod0` of every interface above; a JDK interface the
program does not hold refuses. `getMethod(name, types..)` and `getMethods()` answer (the
gathered table). Decide whether the walk may take the JDK table's row of an interface
(`Serializable` declares nothing) without describing it, and what that costs; four backends.
