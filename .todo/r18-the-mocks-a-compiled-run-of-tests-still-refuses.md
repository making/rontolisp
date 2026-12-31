# The mocks a compiled run of tests still refuses, and the answers of a mock unlike a JDK's

Difficulty: Medium

The classes of Mockito's mocks are written where the program is compiled (`.kb/java-frontend.md`, "Mocks"). Of what
Mockito 5.24.0 mocks on JDK 25 (measured, 2026-12-31) these are an `UnsupportedOperationException` naming the type where
the test runs:

- **a library class with a `native` method of an object** (`ClassLoader`, `Scanner`, `DateTimeFormatter` and its
  builder, `Field`, `Method`, `Constructor`, `MethodHandle`): a call of one is what the compiler writes in its place and
  asks no override. A static one is asked already: its calls go to a method of the class written
  (`JavaLowering.asking`). A call on an object can go the same way, to a static method that tests whether the object is
  a mock; `$real` then has to call the native itself, which `super.` refuses.
- **`mockConstruction` of an inner class**, whose constructor takes the instance around it.
- **a local or an anonymous class**, which no source text names: the generated source would need a name for it.
- **an enum**, and `withSettings().extraInterfaces(..)`.
- **`mockStatic` and `mockConstruction` of a class with no source in the library** (`JavaClass.intrinsic`: `String`,
  `StringBuilder`, the boxes).
- a type no call names where the program is compiled (`mock(type)` of a `Class<?>` the program computes): stays refused.

And two answers differ:

- `getClass()` of a mock of a concrete class is `X$MockitoMock$0`, a JDK's is `X`.
- The `Wanted` line of a class's mock, and of a mock of static methods, is the `verify`'s; a JDK's is the first line of
  the mocked method.

## Plan

1. `getClass()`, then the natives of an object, then inner classes: each is met in tests more often than the rest.
2. The others only as a project's test asks for them.

Each against a JDK on the four backends, in the `tests:` case `mockito-s-mocks-do-in-a-compiled-run-what-they-do-under-a-jdk`;
the refusal it had there and in `doc/{en,ja}/java/testing.md` goes. A program without mocks stays byte-identical.
