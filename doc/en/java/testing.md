# Testing a Java program

A program's tests pass on a JDK, and the program rontolisp compiles is not the JDK's: the
[subset](index.md) lowers the language itself and has its own classes, so a suite that is
green under surefire says nothing certain of the compiled program. `rontolisp test` runs
the same test sources on the program rontolisp makes:

```console
$ cat src/test/java/shop/CartTest.java
package shop;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CartTest {

    @Test
    void anEmptyCartCostsNothing() {
        assertThat(new Cart().total()).isZero();
    }

    @ParameterizedTest
    @CsvSource({ "tea, 2, 900", "cup, 1, 1200" })
    void aLineCostsItsPriceTimesItsCount(String item, int count, int total) {
        assertThat(new Cart().add(item, count).total()).isEqualTo(total);
    }

    @Test
    void anUnknownItemIsRefused() {
        assertThatThrownBy(() -> new Cart().add("spoon", 1)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("spoon");
    }

}
$ rontolisp test --java-source-path src/main/java \
    --java-source-dep org.junit.jupiter:junit-jupiter-params:6.0.3 src/test/java/shop/CartTest.java
Running shop.CartTest
Tests run: 4, Failures: 1, Errors: 0, Skipped: 0 <<< FAILURE! -- in shop.CartTest
shop.CartTest.aLineCostsItsPriceTimesItsCount[2] <<< FAILURE!

expected: 1200
 but was: 1000
	at shop.CartTest.aLineCostsItsPriceTimesItsCount(CartTest.java:20)

Results:

Tests run: 4, Failures: 1, Errors: 0, Skipped: 0
$ echo $?
1
```

The target is a test file, or several files of one source tree, run as one program, the
classes of the first file first, then the next's. The tests are found while the files are
compiled, as a compiled program has no class file to scan: every class of a file with a
test, and the `@Nested` classes in them. A further file is of the first file's tree, at the
path its package and class name spell:

```bash
rontolisp test --java-source-path src/main/java \
    --java-source-dep org.junit.jupiter:junit-jupiter-params:6.0.3 \
    src/test/java/shop/CartTest.java src/test/java/shop/stock/StockTest.java
```

A directory stands for the `.java` files below it, in the order of their paths, so
`rontolisp test ... src/test/java` runs every test of the tree. Which of its classes have
tests is found as for a file: a class with no test annotation of its own may inherit tests.
 The code under test is read from the
[source path](index.md#using-a-third-party-library) (`--java-source-path`,
`--java-source-dep`) and compiled with the tests, so a test calls the package-private
members of its package as it does under javac.

JUnit Jupiter is a dependency of the program, as it is of the project, and is compiled from
its sources like any library: `--java-source-dep
org.junit.jupiter:junit-jupiter-params:VERSION`, the version the project tests with,
brings its parameterized tests, its API and what they depend on (`junit-jupiter-api` is
enough for a file with no parameterized test). Its licence (EPL-2.0) is the program's
then, as for a run on a JDK ([Licenses](../compiling/licenses.md)). A run without it says
so:

```console
$ rontolisp test --java-source-path src/main/java src/test/java/shop/CartTest.java
error: src/test/java/shop/CartTest.java:12:5: the class org.junit.jupiter.api.Test is not on the source path: JUnit Jupiter is a dependency of the program, compiled from its sources (--java-source-dep org.junit.jupiter:junit-jupiter-params:VERSION)
```

The subset has a part of AssertJ of its own, under its names
([What there is of AssertJ](#what-there-is-of-assertj)), and a run uses it even where
AssertJ's sources jar is on the source path (as a Maven project's test dependencies put it).
Where the tests need more than that part, the run reads the project's own AssertJ from the
jar instead, as JUnit Jupiter is read, and opentest4j with it, and says in a note what was
missing. With no such jar, what is missing is refused.

With the project's own AssertJ every check is AssertJ's, and so is every message and the
class each failure throws. A run is then several times larger and slower to compile (ten
checks: a `.wasm` of 3.0 MB against 0.33 MB, a compile of 43 s against 8 s).
`--assertj-from-source-path` reads it at once:

```bash
rontolisp test --assertj-from-source-path --java-source-path src/main/java \
  --java-source-dep org.junit.jupiter:junit-jupiter-params:6.0.3 \
  --java-source-dep org.assertj:assertj-core:3.27.7 src/test/java/shop/CartTest.java
```

What differs from AssertJ on a JDK there: a throwable's `getStackTrace()` answers one
frame, the test's own where it was made, so the trace a message prints (that of the
exception `hasMessage` checks) has no frame; `Thread.currentThread().getStackTrace()`
answers frames of `Thread.getStackTrace` (six, the depth AssertJ's checks that read one
look at; a `SpliteratorAssert` message then names a `spliterator` where AssertJ's names
`spliterator characteristics`). Soft assertions work: the class under each assertion
class the program makes softly is written where the program is compiled, as AssertJ makes
it with Byte Buddy where it runs, so a program using them compiles slower and larger
still.

The status is **0** when every test passed, **1** when one failed, when what is compiled
is refused or when no test ran, and **2** for a wrong command line. A test that throws an
`AssertionError` is a failure and any other exception an error, as surefire counts them;
a run of a parameterized test is a test, named by its place among the runs. A test whose
assumption does not hold (`assumeTrue`, `abort`) is skipped; one in a `@BeforeAll` skips
every test of the class, each test and each `@Nested` class counted one, as surefire
counts them.

Under a failure's message the report names where its exception was made: the line of
surefire's trace that is the first of the test's own source tree, with the class by its
binary name, the method as javac names it (a lambda `lambda$aTest$0`, a constructor
`<init>`), and the file and line of the call that failed. A failure that an assertion class
of the program's makes with `failWithMessage` names the code that called the check, as
AssertJ leaves the frames of the assertion's own classes out of the trace. An error names it under the
exception and under each cause. An exception the run itself makes (an argument it cannot
convert, a test over its time) gets none, as surefire's trace of it has no frame of the
test's. The rest of the trace is not written. A test whose own code runs on several
threads at once may be given a line another of them ran.

## On the four backends

With no `-o` the tests run on the interpreter. With `-o` the run is compiled, and the
artifact has the same report and the same status:

```bash
T="rontolisp test --java-source-path src/main/java
   --java-source-dep org.junit.jupiter:junit-jupiter-params:6.0.3
   src/test/java/shop/CartTest.java"
$T                                                          # interpreter
$T -o CartTests.class && java CartTests                     # JVM
$T -o cart-tests.wasm && wasmtime run cart-tests.wasm       # WASM preview 1
$T -o cart-tests-comp.wasm --component && \
  wasmtime run cart-tests-comp.wasm                         # WASM component
```

A `@TempDir` is made in `/tmp`, which a `.wasm` reaches only where it is preopened:
`wasmtime run --dir /tmp cart-tests.wasm`.

A test may start a server and ask it: a `com.sun.net.httpserver.HttpServer` and
`java.net.http`, or what is built on them, such as a Spring Boot server on a random port. On
the interpreter and the JVM they talk over the machine's sockets. A `.wasm` has no port to
listen on, so its server is reached inside the program: a request to `localhost`,
`127.0.0.1` or `[::1]` at the port of a server the run started is handed to it, and nothing
outside the program can ask it. A component sends a request to any other address through
`wasi:http`, and needs `wasmtime run -S http=y` whether it does or not; a Preview 1 module has
no way to send one, which fails with an `IOException` saying so.

A `@Timeout` interrupts a test that waits on every backend. In a `.wasm` threads take
turns, so a test that never waits is not interrupted while it runs: it fails with the same
`TimeoutException` when it ends.

## A Maven project

The `test` goal of the [Maven plugin](../compiling/maven-plugin.md#junit-jupiter-tests-srctestjava)
runs a project's tests this way at `test`, after surefire, on the backends `<backends>`
names, and fails the build with the name of a failed test.

## JUnit Jupiter

| Annotation | What runs |
| --- | --- |
| `@Test` | A method of no parameter but a `@TempDir`, the `TestInfo`, under AssertJ's extension [soft assertions](#soft-assertions), and what an [extension](#extensions) resolves |
| `@RepeatedTest` | The method `value` times, each run given its `RepetitionInfo` and named by `name` (`{displayName}`, `{currentRepetition}`, `{totalRepetitions}`); once `failureThreshold` runs failed, the rest are skipped, an instance still made for each as JUnit does. A `value` that is not positive, a threshold out of range or a blank name is an error of the test |
| `@ParameterizedTest` | The method once for each row of its sources, then each argument that is `AutoCloseable` closed, the last first (not with `autoCloseArguments = false`): `@ValueSource` (one element, `classes` too), `@CsvSource` (every element; a quoted value may go on over lines, and a line of a `textBlock` starting with `commentCharacter` is a comment), `@CsvFileSource` (every element: `resources` found when the file is compiled, by the test's class, as a class literal's `getResourceAsStream` is; `files` read where the run runs), `@MethodSource` (static methods of the class named by string literals, or methods of its shared instance under `@TestInstance(PER_CLASS)`, or the one named as the test, or a static method of another class named `"pkg.Class#method"`: a `Stream`, an `Iterable`, an array, an `IntStream`, a `LongStream` or a `DoubleStream`, of `Arguments`, of arrays or of single arguments), `@FieldSource` (fields of the class named by string literals, or the one named as the test, static or of its shared instance under `@TestInstance(PER_CLASS)`, or a static field of another class named `"pkg.Class#field"`: an `Iterable`, an array, or a `Supplier` of a stream or of either), `@EnumSource` (`value`, `names`, `mode`, `from`, `to`), `@NullSource`, `@EmptySource`, `@NullAndEmptySource`, `@ArgumentsSource` (an `ArgumentsProvider` of the program's, made when its turn comes, given each annotation it consumes where it is an `AnnotationConsumer`, then asked for its rows with the test's `ExtensionContext` and, from JUnit 5.13, its `ParameterDeclarations`). A row of a method, a field or a provider runs before the next is asked for, so what the source prints, or throws after some rows, comes between their runs. An argument is converted as JUnit converts it: a text to a primitive type or its box (a number's underscores dropped), an enum, a type of the JDK's JUnit converts (`File`, `Path`, `URI`, `URL`, `UUID`, `BigDecimal`, `BigInteger`, `Charset`, `Locale` by its language tag, the `java.time` types), or a class with a static factory method or a constructor taking a `String`; a number widens to a primitive type, not to a box. What JUnit cannot convert is an error of the run, in JUnit's words. Each run is named as JUnit names it, which its `TestInfo` and that of what runs around it show: `name` (by default `[{index}] {argumentSetNameOrArgumentsWithNames}`) with its placeholders, a text quoted unless `quoteTextArguments = false`, a `Named` argument by its name, an argument set by its name, a CSV source's headers before the values where `useHeadersInDisplayName`; no argument is named by its parameter, as javac with no `-parameters` keeps none. A blank or invalid `name` is an error of the test |
| `@TestFactory` | The tests a method makes: a `DynamicNode`, an array of them, or a `Stream`, an `Iterable` or an `Iterator` declared of them. Each `DynamicTest` is a test, counted, named by its place (`prices[2]`; in a `DynamicContainer`, `prices[2][1]`) and reported with its display name; `@BeforeEach` and `@AfterEach` run once around the factory, not around each of its tests, and a stream is closed after them. What the factory or a container throws while its tests are made is an error of its own, the tests made before it having run |
| `@Timeout` | The time of a test, of a factory (not of the tests it makes) or of a method that runs around tests; on a class, of each test of the class and of its `@Nested` classes, inherited from a class above and from an interface. When the time is over the test's thread is interrupted once, so a wait ends with an `InterruptedException`, and the method fails with a `TimeoutException` whatever it then does or throws; a method that never waits runs to its end. A value that is not positive is an error. `value`, `unit`, and `threadMode` unless it is `SEPARATE_THREAD` |
| `@BeforeEach`, `@AfterEach` | Around each test, on its instance, given its `TestInfo`, and its `RepetitionInfo` where every test they run around is repeated: those of an interface and of a class above first before a test and last after it, those of the class around a `@Nested` class outside its own |
| `@BeforeAll`, `@AfterAll` | Static methods, or any method under `@TestInstance(PER_CLASS)`, given the class's `TestInfo`, around the tests of the class and of its `@Nested` classes. One that throws is an error of the class, whose tests then do not run |
| `@TestInstance` | `PER_CLASS`: one instance for all the tests of the class, made before its `@BeforeAll`; where it cannot be made, nothing of the class runs |
| `@TestMethodOrder`, `@Order` | The tests of the class in the order of `MethodOrderer.OrderAnnotation` (by `@Order`, a test without one `Order.DEFAULT`), `MethodName` or `DisplayName` (equal names by their parameters' types), `Random`, or a `MethodOrderer` of the program's, which is handed the tests with their methods, display names and annotations. `MethodOrderer.Default` is the order declared |
| `@TestClassOrder` | The `@Nested` classes of the class, and of those inside them, in the order of `ClassOrderer.OrderAnnotation`, `ClassName`, `DisplayName`, `Random`, or a `ClassOrderer` of the program's |
| `@Tag`, `@Tags` | The tags `TestInfo.getTags()` answers: the test's, then its class's (the class above's, each interface's, its own), then the class around's, trimmed, an invalid one left out. No run selects tests by tag |
| `@Nested` | The tests of an inner class, each on an instance made in an instance of the class around it |
| `@Disabled` | A test counted as skipped, or a class: each of its tests and `@Nested` classes |
| `@TempDir` | A field or a parameter of type `Path` or `File`, of a constructor too: a directory of its own in `/tmp` for each, a static field's and a shared instance's around the tests of its class, the others' around each test, deleted with what it holds after it; with `cleanup = NEVER` never, with `ON_SUCCESS` only where nothing of its test or class failed or was aborted. `factory`: JUnit's `TempDirFactory.Standard`, or a `TempDirFactory` of the program's: one made for each directory, given the field or the parameter (`AnnotatedElementContext`) and the `ExtensionContext` of the test or of the class, closed after its directory is deleted (or kept). One that throws or makes no directory is an error of the test, in JUnit's words, and is not closed |
| `@DisplayName` | Of a test: written after the test's name where it fails; of a test or a class: the `TestInfo`'s display name. Stripped as JUnit strips it, a line break shown as `<CR>` or `<LF>` and any other control character as U+FFFD |
| `@ExtendWith` | On a class, an interface, a test method or an annotation type: the program's and its libraries' [extensions](#extensions), and AssertJ's `SoftAssertionsExtension`, whose [soft assertions](#soft-assertions) each test of the class, of the classes under it and of its `@Nested` classes, or that test, is given |

A source written more than once gives its rows as JUnit gives them: the sources of one kind
together, where the first of them is written. A `Named` argument is its payload.

An annotation of JUnit's written on an annotation type of the program's (a composed
annotation) is found on what that type annotates, at any depth, as JUnit finds it: one
that is not repeatable is the one written on the declaration, else the first found through
the annotations written on it in the order written; the tags and the sources are all of
them in that order, the sources still kind by kind, a kind where it is first found. Through
an annotation type found before nothing more is found, and a repeated annotation of the
program's (in its container) hides from a `@Test` or a `@DisplayName` what is on it, as it
does under JUnit.

The `ExtensionContext` a provider or a factory is told answers as JUnit's does: the display
name and unique ID of the test, of the run of a template, or of the class, its class, method,
element, tags, lifecycle and instance, the classes around it, the contexts above it up to
the engine's; no configuration parameter and no execution exception. `getStore`,
`publishReportEntry`, `publishFile`, `publishDirectory`, `getExecutableInvoker` and
`getTestInstances` throw an `UnsupportedOperationException` naming the method, except in a
class whose [extensions](#extensions) run.

The assertions, the assumptions and the rest of JUnit Jupiter's API are JUnit's own,
compiled from its sources, so a failed assertion says what that version of JUnit says. Of
JUnit Jupiter 6.0.3, the subset refuses `assertTimeoutPreemptively` where a test calls it
(it reads a thread's stack).

A class inherits the tests of the classes of the program above it and of the interfaces it
implements (their default methods, and an interface's static `@BeforeAll` and `@AfterAll`);
a method overridden with no annotation is no test. `@TestInstance` and `@TestMethodOrder`
are found on the class, then on its interfaces, then on the classes above, and a `@Nested`
class takes the orderer of the class around it. With no orderer the tests of a class run in
the order declared, where JUnit runs them in an order of its own. An orderer of the
program's orders the tests of a class when the class runs, where JUnit orders every class
before the first test; a test it drops from the list still runs, after the others, and no
run has a configuration parameter, so a random order has no seed to repeat it with.

## Extensions

An extension that `@ExtendWith` names, the program's or a library's (Spring's
`SpringExtension`), is made and called where JUnit makes and calls it. Those of a class above
and of an interface are registered before the class's own, those of the class around before a
`@Nested` class's, a test method's last, and each type once.

| Interface | Called |
| --- | --- |
| `ExecutionCondition` | For the class, for each test and for each run of a template; where it disables, that is counted as skipped |
| `BeforeAllCallback`, `AfterAllCallback` | Around the `@BeforeAll` and `@AfterAll` methods |
| `TestInstancePreConstructCallback`, `TestInstancePostProcessor`, `TestInstancePreDestroyCallback` | Before and after an instance is made, and when it is done with |
| `ParameterResolver` | For each parameter of the constructor, of a test and of what runs around tests, but those a row of a parameterized test gives |
| `BeforeEachCallback`, `AfterEachCallback` | Around the `@BeforeEach` and `@AfterEach` methods |
| `BeforeTestExecutionCallback`, `AfterTestExecutionCallback` | Right around the test |
| `TestExecutionExceptionHandler`, `LifecycleMethodExecutionExceptionHandler` | With what a test, or a method running around tests, throws |
| `TestWatcher` | With how each test ended |

What still runs once one of them throws, the exception the test ends with and the messages of
the run's own exceptions are JUnit's. The `ExtensionContext` they are given has its stores,
which close what they hold when the test, the class or the run ends, the instances of the
test and the `ExecutableInvoker`; `publishReportEntry` writes nothing, `publishFile` and
`publishDirectory` throw an `UnsupportedOperationException`.

An extension is refused when the file is compiled where the run would not do all it does: one
that implements another interface of JUnit's (`InvocationInterceptor`, `TestInstanceFactory`,
`TestTemplateInvocationContextProvider`), one the run makes no instance of (an abstract or
inner class, one with no constructor of no parameter), one that a field registers
(`@RegisterExtension`), `@ExtendWith` on a field, on a parameter or on a method that is no
test, and a `TestReporter` parameter.

Where it differs from JUnit: the soft assertions of a class that has other extensions too are
checked right after the test, before every `AfterTestExecutionCallback`; an
`ExtensionContextException` has no cause; the warnings of a watcher that throws and of what a
store closes take one line each; where a resource kept for the whole run (in the root
context's store) cannot be closed, the run ends with that exception.

## Mockito

Mockito is a dependency of the program as JUnit Jupiter is, compiled from its sources: with
`--java-source-dep org.mockito:mockito-junit-jupiter:VERSION` (`mockito-core` is enough for a
file without `MockitoExtension`) stubbing, verification, argument matchers, captors, strict
stubs and every message are those of that version.

```console
$ cat src/test/java/shop/CheckoutTest.java
package shop;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class CheckoutTest {

    @Mock
    Prices prices;

    @InjectMocks
    Checkout checkout;

    @Test
    void theTotalIsMadeOfThePrices() {
        given(this.prices.of("tea")).willReturn(450);
        assertThat(this.checkout.total("tea", 2)).isEqualTo(900);
        verify(this.prices).of("cup");
    }

}
$ rontolisp test --java-source-path src/main/java \
    --java-source-dep org.junit.jupiter:junit-jupiter-params:6.0.3 \
    --java-source-dep org.mockito:mockito-junit-jupiter:5.24.0 src/test/java/shop/CheckoutTest.java
Running shop.CheckoutTest
Tests run: 1, Failures: 1, Errors: 0, Skipped: 0 <<< FAILURE! -- in shop.CheckoutTest
shop.CheckoutTest.theTotalIsMadeOfThePrices <<< FAILURE!

Wanted but not invoked:
prices.of("cup");
-> at shop.CheckoutTest.theTotalIsMadeOfThePrices(CheckoutTest.java:26)

However, there was exactly 1 interaction with this mock:
prices.of("tea");
-> at shop.Checkout.total(Checkout.java:12)


	at shop.CheckoutTest.theTotalIsMadeOfThePrices(CheckoutTest.java:26)

Results:

Tests run: 1, Failures: 1, Errors: 0, Skipped: 0
```

On a JDK Mockito makes the class of a mock while the tests run, which a compiled program
cannot. The class of each mock is written when the tests are compiled instead, for every type
a mock is asked of there: that of a field or a parameter under `@Mock`, `@Spy`,
`@MockitoBean` or `@MockitoSpyBean`, one such an annotation names (`types = Repo.class`), the
one `mock(Repo.class)` or `spy(Repo.class)` names, in a method that hands its own
`Class<T>` parameter on too, the one `mock()` is assigned to, and the class of each object
given to `spy`. `mockStatic` and `mockConstruction` name theirs in the same ways, a field
`@Mock MockedStatic<Prices>` by its type argument. Nothing has to be written for it.

| | |
| --- | --- |
| Mocked | An interface, an abstract or a concrete class, one of the JDK's too, a `final` class or method, a record; one with `native` methods, whose calls on a mock Mockito's handler answers (`Scanner`, `DateTimeFormatter` and its builder, `Field`, `Method`, `Constructor`, `ClassLoader`); the static methods of a class or an interface (`mockStatic`); the objects a class's constructors make (`mockConstruction`), an inner class's too, with the instance around them first among its context's arguments and constructor parameters as a JDK's |
| Refused where the test runs, by an `UnsupportedOperationException` naming it | A mock with `extraInterfaces`, of an enum, of a local or an anonymous class, or of a type only the running test knows; the static methods of a local class, the construction of a local one, and both of `String`, `StringBuilder`, `Math` and the boxes; a sealed interface or abstract class, which Mockito refuses on a JDK too (`MethodHandle` is one there) |

Where it differs from a JDK:

- `getClass()` of a mock of a concrete class (made by `mock`, `spy` or a constructor, copied, or
  made by `mockConstruction`) is the mocked class, of a spy the class of the object, as under a
  JDK. Of a mock of an interface or an abstract class it is the class written for the mock
  (`Repo$MockitoMock$0`), where a JDK names the one it makes with a changing suffix.
- Where `verify` fails on a mock of a class or of its static methods, the line `-> at` below
  `Wanted but not invoked:` or `Never wanted here:` is that of the `verify`, as of a mock of an
  interface. A JDK writes the first line of the mocked class's own method there.
- A static method of the JDK's that runs for real while its class is mocked may call other
  methods of the class than a JDK's does: there `ZonedDateTime.parse` answers by the mocked
  `ZonedDateTime.from`.

## Spring Boot tests

A Spring Boot application's tests run as they are written, Spring's TestContext framework
compiled from its sources jars with the application's:

| Test | |
| --- | --- |
| `@SpringBootTest(webEnvironment = RANDOM_PORT)` | The server asked by `RestTestClient` (`@AutoConfigureRestTestClient`) or `TestRestTemplate`; on WebAssembly inside the program ([above](#on-the-four-backends)) |
| `@SpringBootTest`, its mock environment | `MockMvc` (`@AutoConfigureMockMvc`), `jsonPath` and `content().json(..)` among its matchers, `MockMvcTester`, and `RestTestClient` |
| `@SpringBootTest(webEnvironment = NONE)` | The beans |
| `@WebMvcTest` | The controllers alone, as in the mock environment |
| `@JsonTest`, `@RestClientTest` | `JacksonTester`; a `MockRestServiceServer` in the place of the server a client asks |
| `@SpringJUnitConfig` | A context of Spring's alone |
| `@TestBean` | A bean of the context replaced by one the test makes |
| `@MockitoBean`, `@MockitoSpyBean` | A bean of the context replaced by a mock, or by a spy of it ([Mockito](#mockito)) |

`@Nested` classes, `@Autowired` constructors, `@LocalServerPort`, `@TestConfiguration`, `@Import`,
`@ActiveProfiles`, `@TestPropertySource`, `@DynamicPropertySource`, `@DirtiesContext`,
`@RecordApplicationEvents` and `OutputCaptureExtension` do what they do on a JDK.
`MockMvcTester` needs more of AssertJ than the subset has, so a run with it reads the
project's own.

A compiled program scans no class path and makes no class, so the contexts are the ones
Spring's AOT engine generates from the test classes, as for the tests of a native image. The
Maven plugin's [`test`](../compiling/maven-plugin.md#junit-jupiter-tests-srctestjava) goal runs
the engine itself. On the command line, `process-test-aot` of `spring-boot-maven-plugin` runs it,
and `target/test-classes` and the sources it generated (`target/spring-aot/test/sources`) come
first on the source path. It does not declare the proxy that `@RecordApplicationEvents` gives a
test as its `ApplicationEvents`, as the plugin's goal does: a `RuntimeHintsRegistrar` of the
program's has to.

[`examples/java/spring-boot-test`](https://github.com/making/rontolisp/tree/develop/examples/java/spring-boot-test)
is a project with such tests. A run compiles Spring with the application. By the rontolisp native
binary, which the plugin's goal uses where it can ([Tests](../compiling/maven-plugin.md#tests)),
that takes about two minutes on the interpreter, and about three minutes and 3 GB of memory for a
component, which then runs in half a minute. A JVM takes 4 GB, and up to twice the time on a machine
of few processors.

## What there is of AssertJ

`org.assertj.core.api.Assertions` has `assertThat` of the kinds below, `assertThatThrownBy`,
`assertThatCode`, `assertThatExceptionOfType` (with `assertThatIllegalArgumentException`,
`assertThatIllegalStateException`, `assertThatNullPointerException`,
`assertThatIOException`), `assertThatNoException`, `catchThrowable`, `fail`, `entry`,
`tuple`, the offsets `within`, `offset`, `withPrecision` and `byLessThan` (of a `double`,
`float`, `int` and `long`), and the factories of `InstanceOfAssertFactories` that
`asInstanceOf` takes (one for each kind below, `type`, `list`, `iterable`, `map`, `optional`,
`throwable`, `array`, `comparable`, `future`, `completableFuture`).

| `assertThat` of | Checks |
| --- | --- |
| any value | `isEqualTo` (two arrays by their elements), `isNotEqualTo`, `isNull`, `isNotNull`, `isSameAs`, `isNotSameAs`, `isInstanceOf`, `isNotInstanceOf`, `isExactlyInstanceOf`, `isInstanceOfSatisfying`, `isIn`, `isNotIn` (of values or an `Iterable`), `hasToString`, `doesNotHaveToString`, `matches`, `satisfies` (every group of requirements is run and their failures are thrown together), `asInstanceOf`, and `as`, `describedAs`, `withFailMessage`, `overridingErrorMessage` |
| an object | `extracting` with a function or by the names of properties or fields (several make a list), `hasFieldOrProperty`, `hasFieldOrPropertyWithValue`, `usingRecursiveComparison` (also of a `Map`, an `Iterable`, an array of objects, an `Optional`) and on it `isEqualTo`, `isNotEqualTo`, `ignoringFields`, `comparingOnlyFields`, `ignoringActualNullFields`, `ignoringExpectedNullFields`, `ignoringCollectionOrder`, `withStrictTypeChecking` |
| a `Comparable` of the program's (an enum too) | `isGreaterThan`, `isGreaterThanOrEqualTo`, `isLessThan`, `isLessThanOrEqualTo`, `isBetween`, `isStrictlyBetween`, `isEqualByComparingTo`, `isNotEqualByComparingTo` |
| a `String` or another `CharSequence` | `isEmpty`, `isNotEmpty`, `isNullOrEmpty`, `isBlank`, `isNotBlank`, `hasSize` and its four comparisons, `contains`, `doesNotContain`, `containsIgnoringCase`, `containsSubsequence`, `startsWith`, `doesNotStartWith`, `endsWith`, `doesNotEndWith`, `isEqualToIgnoringCase`, `matches`, `doesNotMatch` |
| an `int`, `long`, `float`, `double` or its box | `isZero`, `isNotZero`, `isOne`, `isPositive`, `isNegative`, `isNotNegative`, `isNotPositive`, `isGreaterThan`, `isGreaterThanOrEqualTo`, `isLessThan`, `isLessThanOrEqualTo`, `isBetween`, `isStrictlyBetween`, `isEqualByComparingTo`, `isCloseTo`, `isNotCloseTo`; of a `double` and a `float` `isEqualTo` with an offset; of a `double` `isNaN`, `isNotNaN` |
| a `char`, a `boolean` | `isGreaterThan`, `isLessThan`; `isTrue`, `isFalse` |
| an `Iterable`, a `List`, a `Stream` | `isEmpty`, `isNotEmpty`, `isNullOrEmpty`, `hasSize` and its four comparisons, `contains`, `containsAll`, `doesNotContain`, `containsExactly`, `containsExactlyElementsOf`, `containsExactlyInAnyOrder`, `containsExactlyInAnyOrderElementsOf`, `containsOnly`, `containsSequence`, `containsSubsequence`, `anyMatch`, `allMatch`, `noneMatch`, `allSatisfy`, `anySatisfy`, `extracting` (by names, a `Tuple` an element), `map`, `filteredOn` with a predicate or a name and a value, `first`, `last`, `element`, `singleElement` |
| an array of objects, of `byte`, `int`, `long`, `char` or `double` | `isEmpty`, `isNotEmpty`, `isNullOrEmpty`, `hasSize`, `contains`, `doesNotContain`, `containsExactly`, `containsExactlyInAnyOrder`; of objects `containsOnly`, of a primitive type `startsWith` |
| a `Map` | `isEmpty`, `isNotEmpty`, `isNullOrEmpty`, `hasSize`, `containsKey`, `containsKeys`, `doesNotContainKey`, `doesNotContainKeys`, `containsValue`, `doesNotContainValue`, `containsEntry`, `doesNotContainEntry`, `contains`, `containsAllEntriesOf`, `containsOnly`, `containsOnlyKeys`, `containsExactly` |
| an `Optional` | `isPresent`, `isNotEmpty`, `isEmpty`, `isNotPresent`, `contains`, `hasValue`, `hasValueSatisfying`, `get` |
| a `Class` | `isInterface`, `isNotInterface`, `isAnnotation`, `isNotAnnotation`, `isRecord`, `isNotRecord`, `isAbstract`, `isFinal`, `isNotFinal`, `isPublic`, `isProtected`, `isPrivate`, `isPackagePrivate`, `isStatic`, `isNotStatic`, `isAssignableFrom`, `isAssignableTo`, `hasSuperclass`, `hasNoSuperclass`, `isPrimitive`, `isNotPrimitive`, `hasPackage` |
| a `Path` | `exists`, `doesNotExist`, `isRegularFile`, `isDirectory`, `isAbsolute`, `isRelative`, `hasFileName`, `hasExtension`, `hasNoExtension`, `hasContent`, `hasBinaryContent`, `hasSize`, `isEmptyFile`, `isNotEmptyFile`, `isEmptyDirectory`, `isNotEmptyDirectory`, `content`, `binaryContent`, and those of a `Comparable` |
| a `File` | `exists`, `doesNotExist`, `isFile`, `isDirectory`, `isAbsolute`, `isRelative`, `canRead`, `hasName`, `hasFileName`, `hasParent`, `hasNoParent`, `hasExtension`, `hasNoExtension`, `hasContent`, `hasBinaryContent`, `hasSize`, `isEmpty`, `isNotEmpty`, `isEmptyDirectory`, `isNotEmptyDirectory`, `content`, `binaryContent` |
| a `LocalDate`, `LocalDateTime`, `LocalTime`, `Instant` | `isBefore`, `isBeforeOrEqualTo`, `isAfter`, `isAfterOrEqualTo`, `isBetween`, `isStrictlyBetween`, and `isEqualTo`, `isNotEqualTo`, `isIn`, `isNotIn` of the text the class parses; their fields (`hasYear`, `hasMonth`, `hasMonthValue`, `hasDayOfMonth`, `hasHour`, `hasMinute`, `hasSecond`, `hasNano`) |
| a `Duration` | `isZero`, `isPositive`, `isNegative`, `hasNanos`, `hasMillis`, `hasSeconds`, `hasMinutes`, `hasHours`, `hasDays`, `isCloseTo`, and those of a `Comparable` |
| a `Future`, a `CompletableFuture` | `isDone`, `isNotDone`, `isCancelled`, `isNotCancelled`, `succeedsWithin`; of a `CompletableFuture` `isCompleted`, `isNotCompleted`, `isCompletedWithValue`, `isCompletedWithValueMatching`, `isCompletedExceptionally`, `isNotCompletedExceptionally`, `hasFailed` |
| a `Throwable` | `hasMessage`, `hasMessageContaining`, `hasMessageNotContaining`, `hasMessageStartingWith`, `hasMessageEndingWith`, `hasMessageMatching`, `hasNoCause`, `hasCauseInstanceOf`, `hasRootCauseInstanceOf`, `hasRootCauseMessage`, `cause`, `rootCause`, `doesNotThrowAnyException`, and after `isThrownBy` the same under `withMessage` .. `withRootCauseInstanceOf`, `havingCause`, `havingRootCause` |

A failed check says what AssertJ says, and throws the class AssertJ throws beside JUnit
(`AssertionFailedError` where two values are compared, `AssertionError` otherwise). Where
AssertJ adds the frames of a stack trace or the name of a JDK's own class, the message has
none.

A property is read as AssertJ reads it: by its getter (`getName`, else `isName`), else by a
field of the class or of a class above it. The recursive comparison walks the fields of the
program's classes; a JDK's type is compared with `equals` (a `double` and a `float` within
AssertJ's precisions), a collection, an array, a map and an `Optional` by what they hold. A
class of a library whose members the program does not keep is refused where it is compared
field by field.

## Soft assertions

`SoftAssertions`, `AutoCloseableSoftAssertions`, `SoftAssertions.assertSoftly`, their `then..`
twins `BDDSoftAssertions`, `AutoCloseableBDDSoftAssertions` and `BDDSoftAssertions.thenSoftly`,
and `SoftAssertionsProvider.assertSoftly(Class, ..)` collect the failures of their assertions where `Assertions` throws the first:

```console
$ cat src/test/java/shop/TotalsTest.java
package shop;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class TotalsTest {

    @Test
    void everyCheckRuns() {
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(1200 + 2 * 450).isEqualTo(2000);
        softly.assertThat("cup").startsWith("t").endsWith("p").hasSize(4);
        softly.assertAll();
    }

}
$ rontolisp test --java-source-dep org.junit.jupiter:junit-jupiter-api:6.0.3 src/test/java/shop/TotalsTest.java
Running shop.TotalsTest
Tests run: 1, Failures: 1, Errors: 0, Skipped: 0 <<< FAILURE! -- in shop.TotalsTest
shop.TotalsTest.everyCheckRuns <<< FAILURE!

Multiple Failures (3 failures)
-- failure 1 --
expected: 2000
 but was: 2100
at TotalsTest.everyCheckRuns(TotalsTest.java:11)
-- failure 2 --
Expecting actual:
  "cup"
to start with:
  "t"
at TotalsTest.everyCheckRuns(TotalsTest.java:12)
-- failure 3 --
Expected size: 4 but was: 3 in:
"cup"
at TotalsTest.everyCheckRuns(TotalsTest.java:12)
	at shop.TotalsTest.everyCheckRuns(TotalsTest.java:13)

Results:

Tests run: 1, Failures: 1, Errors: 0, Skipped: 0
```

A provider has `assertThat` of the kinds above, `assertThatThrownBy`, `assertThatCode`,
`assertThatObject`, `assertThatExceptionOfType` and its named kinds, `fail`,
`shouldHaveThrown`, `failBecauseExceptionWasNotThrown`, `check`, `assertAlso`,
`collectAssertionError`, `errorsCollected`, `assertionErrorsCollected`, `wasSuccess`,
`succeeded`, `setAfterAssertionErrorCollected`, `addAfterAssertionErrorCollected`,
`setDelegate`, `getDelegate`, `proxy` and `assertAll`, which throws AssertJ's
`AssertJMultipleFailuresError` (a `MultipleFailuresError`) of what was collected. As under
AssertJ:

- A check that fails hands its failure to the provider and the chain goes on. A check that
  another check calls is part of it, whether the assertion class is AssertJ's or the
  program's.
- `softly.proxy(PersonAssert.class, Person.class, person)` makes an assertion class of the
  program's soft, by its constructor taking the value. Its methods that are neither `private`
  nor `final` are checks; one that fails answers the assertion itself where its return type
  takes it, else `null`, `0` or `false`.
- An assertion that another one answers (`extracting`, `asInstanceOf`, `first`, `cause`,
  `usingRecursiveComparison`, ..) is soft too and described as the first is. One that a
  method of the program's assertion class answers is not.
- An exception that is no `AssertionError` is thrown as it is.
- The message of each failure collected ends with a line naming where it was made
  (`at TotalsTest.everyCheckRuns(TotalsTest.java:11)`: the class by its binary name without
  its package, the file named after the class), in place of a line break the message ends
  with. `errorsCollected` answers a copy of each failure with that line, a new one each
  time, with its cause; what `setAfterAssertionErrorCollected` is told has none. The
  failures of a group of requirements (`satisfies`) end so in its message too.

`@ExtendWith(SoftAssertionsExtension.class)` on a test class gives each of its tests its
soft assertions: a parameter of a test method whose type is a provider's class
(`SoftAssertions`, `AutoCloseableSoftAssertions`, `BDDSoftAssertions`,
`AutoCloseableBDDSoftAssertions`, a class of the program's under one) and
the instance fields of `@InjectSoftAssertions`, all handing their failures to one collector
of the test. On a test method it gives that test alone its parameters and the fields of its
class. What was collected is thrown where the test ends without throwing, before
`@AfterEach`.

Where the subset's part of AssertJ answers, it differs from AssertJ:

- That line names the innermost frame of the test's own source tree; AssertJ's names the
  first frame outside AssertJ and the JDK, which is the main code's where the main code
  called the check. Only an `AssertionError` and an `AssertionFailedError` get the line;
  AssertJ gives it, by a copy, to a class of the program's with a public constructor of a
  message and a cause too. A failure with no message gets none, where AssertJ's
  `errorsCollected` throws a `NullPointerException`. A program run outside `rontolisp test`
  writes no line.
- A method answering another assertion that fails (`asInstanceOf` of a value of another
  type, `cause` of a throwable with none, `extracting` of `null`) throws its failure. So
  does AssertJ's for most; its `extracting`, `map` and `Optional`'s `get` collect the
  failure and then throw another exception. `first`, `last`, `element` and `singleElement`
  collect it and answer `null`, as AssertJ's do.
- A soft assertion made by one thread is checked by that thread: the checks of two threads
  at once are not told apart.

With the program's own AssertJ (`--assertj-from-source-path`, or a run that needs more
than the subset's part), soft assertions are AssertJ's own and failures read as AssertJ's
do; only the limit on two threads at once remains.

## What is not there

An annotation of JUnit's that a run does not run, an element of one that it does not read
and a class or a check of AssertJ that the subset lacks where the source path has no AssertJ
are refused by name when the file is compiled, never skipped:

```console
$ rontolisp test --java-source-dep org.junit.jupiter:junit-jupiter-api:6.0.3 \
    src/test/java/shop/PrinterTest.java
error: src/test/java/shop/PrinterTest.java:13:5: the annotation org.junit.jupiter.api.condition.EnabledOnOs is not supported by the experimental Java subset yet
```

Among them: the conditions (`@EnabledOnOs`, `@EnabledIf`), `@TestTemplate`, the
[extensions](#extensions) a run does not call, soft
assertions given to what runs around tests or to a constructor, a
`static` or `final` field of `@InjectSoftAssertions`, a
`@Timeout` in a thread of its own (`threadMode = SEPARATE_THREAD`), an `ArgumentsProvider`
or a `TempDirFactory` the run makes no instance of
(an abstract or inner class, one with no constructor of no parameter), an
`AnnotationConsumer` whose annotation type it does not name, a format type in a parameterized test's `name` (`{0,number}`), a text given to a `Class` parameter, a
parameter of a `@Test` or a `@TestFactory` method that is no `@TempDir`, `TestInfo` or soft
assertions of the extension's in a class with no other extension, a
`@TestFactory` method declared to return what names no `DynamicNode` (`Object`, a raw
`Stream`), a parameter of a
parameterized test whose type is JUnit's (`ArgumentsAccessor`) or that a row gives after one
JUnit gives, a `RepetitionInfo` given around a test that is not repeated;
of AssertJ, the checks the table above does not name (`hasParent` of a
`Path`, the recursive comparison's own comparators and introspection strategy, the checks
of its own of a `ZonedDateTime`, a `URI` or a `BigDecimal`, which are a `Comparable`'s). A
test class has one constructor, whose parameters may be the `TestInfo`, `@TempDir`
directories and what an extension resolves, and a `static` class in a test class is run only as a file's own class is. A
message of JUnit's that holds an annotation's text (a CSV that cannot be read, an unknown
`encoding`) writes its elements in the order declared, where a JDK writes them in an order
of its own.

`rontolisp format` refuses a `.java` file: it re-indents S-expressions.
