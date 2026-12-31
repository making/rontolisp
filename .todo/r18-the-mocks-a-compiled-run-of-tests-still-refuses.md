# The mocks a compiled run of tests still refuses, and the answers of a mock unlike a JDK's

Difficulty: Medium

The classes of Mockito's mocks are written where the program is compiled (`.kb/java-frontend.md`, "Mocks"). Of what
Mockito 5.24.0 mocks on JDK 25 (measured, 2026-12-31) these are still refused where the test runs, or answer unlike a
JDK. Plan 1 is done (2026-12-31, pinned in the `tests:` case below): `getClass()` of a concrete class's mock is the
mocked class; a class with `native` methods of an object (`Scanner`, `DateTimeFormatter` and its builder, `Field`,
`Method`, `Constructor`, `ClassLoader`) is mocked; `mockConstruction` of an inner class carries the instance around it
first, as a JDK's context does.

- **a local or an anonymous class**, which no source text names: the generated source would need a name for it.
- **an enum**, and `withSettings().extraInterfaces(..)`.
- **`mockStatic` and `mockConstruction` of a class with no source in the library** (`JavaClass.intrinsic`: `String`,
  `StringBuilder`, the boxes).
- a type no call names where the program is compiled (`mock(type)` of a `Class<?>` the program computes): stays refused.
- the construction of an inner class extending an inner class (`outer.super(..)`), refused where it runs.

And two answers differ:

- The `Wanted` line of a class's mock, and of a mock of static methods, is the `verify`'s; a JDK's is the first line of
  the mocked method.
- `mock(MethodHandle.class)`: JDK Mockito refuses it as a sealed abstract class (`Class.isSealed()` is true for it on
  JDK 25, probe 2026-12-31); here it is refused as a sealed abstract class by our `UnsupportedOperationException`,
  substituted in the case's `image`.

## Plan

2. The others only as a project's test asks for them.

Each against a JDK on the four backends, in the `tests:` case `mockito-s-mocks-do-in-a-compiled-run-what-they-do-under-a-jdk`;
the refusal it had there and in `doc/{en,ja}/java/testing.md` goes. A program without mocks stays byte-identical.
