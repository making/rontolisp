# Mockito's mocks in a compiled run of tests

Difficulty: High

`@MockitoBean`, `@Mock` and `mock(X.class)` are refused by name, as Mockito makes the class of a mock where the test
runs (`.kb/java-frontend.md`, "Spring's tests in a run"). A `@WebMvcTest` whose service is a mock is a common Spring Boot
test, and runs only after its author writes a class and `@TestBean` in the mock's place.

Known (Mockito 5.24.0, 2026-12-31):

- Its sources compile with the program's, and a run of a test using it starts.
- What makes a mock is behind a public SPI, `org.mockito.plugins.MockMaker`: `createMock(MockCreationSettings,
  MockHandler)`, `getHandler(mock)`, `resetMock(..)`, `isTypeMockable(Class)`, chosen by the resource
  `mockito-extensions/org.mockito.plugins.MockMaker`. A call is told to `MockHandler.handle(Invocation)`, the invocation
  made by `InvocationFactory.createInvocation(target, settings, method, realMethod, arguments)`, public too.
- Spring's `@MockitoBean` calls Mockito from its own code (`MockitoBeanOverrideHandler`), with the type of the field.
- The soft assertions of a project's own AssertJ (`SoftProxies`) want the same thing, a class under one known when the
  program is compiled: where a run reads the project's AssertJ they throw `NoClassDefFoundError`, Byte Buddy being
  refused as Mockito is.

## Plan

1. Gather the types a run mocks when it is compiled: the fields under `@Mock`, `@Spy`, `@MockitoBean`,
   `@MockitoSpyBean` and what their elements name, the class literals given to `mock` and `spy`. One found only where the
   program runs stays an error naming the type.
2. Generate for each a class under it (or implementing it) whose overridable methods hand the call to the mock's
   handler, and an instance of which is made with no constructor run.
3. A `MockMaker` in the library that finds the generated class by the type, chosen with no file of the program's.
4. Refuse by name what no class under the type can do: a final class or method, a static method, a construction.
5. The shapes against a JDK on the four backends: `when(..).thenReturn(..)`, `given(..).willReturn(..)`, `verify`,
   argument matchers, captors, a strict stubs failure, `@MockitoBean` in `@WebMvcTest`; and a test that fails.

Mockito's behavior is decided by its Javadoc, `javap` and runs on a JDK: its source is given to the front end and not
opened. A program without mocks stays byte-identical.
