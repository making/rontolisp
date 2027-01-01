# Deviations

The subset is partial by design. Where a program that the subset accepts behaves
differently from the language specification is listed here, and it is the same on every
backend but for the [threads](#threads) of a `.wasm` and some halves of a surrogate pair it
writes (with the strings, below).

## What differs

**A string's elements are code points.** `length`, `charAt` and `substring` count Unicode
code points where the language counts UTF-16 units, so they differ for a character outside
the Basic Multilingual Plane. `hashCode` is the specified number. `toCharArray` and `chars()`
answer the UTF-16 units, and where text is made of them -- `new String(char[])`, a
concatenation, the `toString` of a `StringBuilder` they were appended to -- a high surrogate
followed by a low one is the one character the two spell, so the text is the one the units
came from. A `StringBuilder` holds a unit appended alone as it came: its `length` and
`charAt` count the two halves of a pair appended one by one as two, and its `codePointAt`
and `codePointBefore` read two such halves side by side as the one character. `toUpperCase` and
`toLowerCase` change one character into one: `"ß".toUpperCase()` is `ß`, where a JDK answers
`SS`. A surrogate with no partner is `?` in UTF-8 and on the standard output, and the two
halves of a pair printed one after the other are the character they spell, as under a JDK.
Whether a program can meet one is read off its source: where its only halves are cast from a
number it computes, or only appended to a `StringBuilder`, a surrogate with no partner is its
three bytes in `getBytes`, and on wasm on the standard output too.
`Character.getNumericValue` of a character that is a number
and no digit (`'Ⅷ'`, `'²'`, `'½'`) is -1, where a JDK answers 8, 2 and -2.

```java
void main() {
    String s = "a𝄞b";
    IO.println(s.length() + " " + s.indexOf("b") + " " + s.hashCode());
}
```

```
3 2 57834039
```

A JDK prints `4 3 57834039`.

**`==` of two boxes compares their values.** A box is its value, so two boxes of one value
are one object. The language promises that of the values from -128 to 127 and allows it of
every other.

```java
void main() {
    Integer a = 1000, b = 1000;
    Long big = 1000L;
    Object boxed = big;
    IO.println((a == b) + " " + boxed.equals(a) + " " + (boxed instanceof Long));
}
```

```
true false true
```

A JDK prints `false false true`.

**A type argument is checked only in a program that can break it.** The language checks a value
read through a type argument where it is used. A value of another class gets there only through
an operation a compiler warns of as unchecked, its warning silenced or not, or through an array
of a generic type assigned to an `Object[]`. When the program's own source has one, rontolisp
checks what that source reads through a type argument where a JDK does, and throws
`ClassCastException`; but it does not tell two arrays of references apart (a `String[]` and an
`Integer[]`). An operation on an object made with no argument or on an array made empty
(`(T[]) new Object[n]`) puts no value there, and does not count.

The source of a library, a Java file a Lisp program loads and a program with no such operation
of its own are trusted: a value of another class that a library let through is used as it is.
An operation the value cannot serve, as `length()` of an `Integer` or a call of it as a lambda,
throws `ClassCastException` all the same. So does a call of a lambda that takes another number
of arguments, but once the arguments are evaluated, where a JDK throws before them; one that
takes as many is called. A value read as a `boolean` is a `NullPointerException`, and a `.wasm`
module may stop with a trap. In a module
[whose start-up ran where the program was compiled](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)
a method given such a value may stop with an error instead.

A cast to a type variable tests its bound, a cast to a parameterized type its class. A method
taking a narrower type than the one a call names tests its argument as a JDK's bridge method
does: `((Comparable) 1).compareTo("a")` throws `ClassCastException`. In a program whose type
arguments are not checked it does so only when the call can go to more than one class.

**A store into an array is not checked.** A value stored through an array type above the
array's own (`Object[] a = new String[1]; a[0] = 1;`) is stored, where the language throws
`ArrayStoreException`. So is a reference `Array.set` stores into an array of references, where
a JDK throws `IllegalArgumentException` (`array element type mismatch`).

**The class of an array of `long`, of `short` or of references is the one a widening
recorded.** In a program that casts or tests (`instanceof`) a value to such an array type,
or asks the class (`getClass()`) of a value whose type leaves it open (an `Object`, a
`Number[]`; a `String[]` is of no other class), the class is recorded where the array's type
is widened: assigned to `Object`, `Cloneable`, `Serializable` or an array type above its own,
or passed where a type parameter stands. In any other program, `toString()` of such an array
read as an `Object` names `Object[]` for an array of `long` or of references and `char[]` for
an array of `short`.

```java
void main() {
    Object names = new String[] {"a"};
    String text = names.toString();
    IO.println(text.substring(0, text.indexOf('@')));
}
```

```
[Ljava.lang.Object;
```

A JDK prints `[Ljava.lang.String;`.

**A class is initialized at its first use only where a program can tell.** The language
initializes a class when it is first used, and so does rontolisp for a class whose static
initialization prints, throws, writes a static field of another class, or reads from
another class anything but a `final` field holding a value nothing can change. Every other
class is initialized before `main`: nothing it does can be told from an initialization at
first use. An interface of a library on the source path is not initialized with a class
implementing it where nothing the program reaches reads a static field or calls a static
method of that interface: its initializers do not run. In the code of such a library `new`
initializes the class after the constructor's arguments are evaluated, where a JDK does so
before them.

```java
class Config {
    static int level = 1;
}

class Table {
    static final int[] SQUARES = new int[4];

    static {
        for (int i = 0; i < SQUARES.length; i++) {
            SQUARES[i] = i * i;
        }
    }
}

class Report {
    static final int LEVEL = Config.level;

    static {
        IO.println("Report is initialized");
    }
}

void main() {
    IO.println("main starts");
    Config.level = 3;
    IO.println(Table.SQUARES[3] + " " + Report.LEVEL);
}
```

```
main starts
Report is initialized
9 3
```

An exception thrown out of a static initialization, there or in what it calls, ends it as the
language says: the exception is the cause of an `ExceptionInInitializerError`, an `Error`
passes as it is, and every later use of the class throws `NoClassDefFoundError`, whose cause
names what ended the initialization. An error the run time raises there, such as an index
outside an array, does the same, with one difference in a program that has no `catch` clause
taking such an error and starts no thread: where a `finally` that ends abruptly, by a
`return` or an exception, takes the error's place, the `NoClassDefFoundError` of a later use
of the class names no cause. Inside an initialization that runs before `main`, an error of
the run time is raised before `main` starts, as itself. A class with no static initializer
of its own keeps no state of its own: once the initialization of a class or an interface
above it failed, a later use of it throws that one's `NoClassDefFoundError`, where a JDK's
names the class used.

```java
class Table {
    static final int[] CELLS = new int[2];

    static {
        IO.println("filling");
        CELLS[2] = 1;
    }
}

int size() {
    try {
        return Table.CELLS.length;
    } finally {
        return -1;
    }
}

void main() {
    IO.println(size());
    IO.println(Table.CELLS.length);
}
```

```console
$ rontolisp Cells.java
filling
-1
Exception in thread "main" java.lang.NoClassDefFoundError: Could not initialize class Cells$Table
  at Cells.java:20 in Cells.main()
```

A JDK's report goes on with `Caused by: java.lang.ExceptionInInitializerError: Exception
java.lang.ArrayIndexOutOfBoundsException: Index 2 out of bounds for length 2 [in thread
"main"]`.

**Two messages of the run time's exceptions differ.** An error of the run time is the
exception the language names, and a `catch` takes it as that class: a member, an element or
the length read through `null`, a `null` box read as its primitive and a `switch` over
`null` are a `NullPointerException`, a division by zero an `ArithmeticException`, an index
outside an array, a string or a `StringBuilder` an `ArrayIndexOutOfBoundsException` or a
`StringIndexOutOfBoundsException`, a negative array length a `NegativeArraySizeException`,
a mismatched `String.format` an `IllegalFormatException`. The messages are a JDK's, but
two. A `NullPointerException` the run time raises has none, where a JDK's describes the
expression that was `null` by names that depend on how the class was compiled. A
`ClassCastException`'s message names the two classes and leaves out what a JDK adds of
their modules and class loaders; that of a lambda, whose class a JDK names as it runs, and of
a value used where a type argument is trusted (above) has none. A stack overflow is no `StackOverflowError` a program can catch.

**An uncaught exception is reported without a stack trace.** Standard error gets what a JDK
writes but the frames: `Exception in thread "main"` and the exception's `toString()`, then
the exceptions it suppressed and its causes, and the program exits with the status 1. One
line stands for the frames, after the causes: the file and the line of the statement the
exception was raised in, and the method that statement is written in. The file is named
by its simple name, as a JDK stack trace names a class's source file. The interpreter and
a JVM output write it; a `.wasm` output writes it when compiled with
[`--report-locations`](../compiling/wasm.md#uncaught-condition-locations---report-locations).
`printStackTrace()` writes the same lines but that one, to standard error or to the
`PrintStream` or `PrintWriter` it is given. The lines are written once all of them are made,
so what a `toString()` called for them writes comes before them; a JDK writes each line as
soon as it is made. An exception keeps no frames:
`getStackTrace()` answers an empty array, after `setStackTrace` too, and so does a
thread's. In a run of tests ([Testing a Java program](testing.md)) it answers one frame,
the test's own where the exception was made; in a run that reads AssertJ from its sources,
a thread's `getStackTrace()` answers six frames of `Thread.getStackTrace`, and where it
makes soft assertions a failure AssertJ decorates answers the frames `setStackTrace`
kept. A `StackWalker` walks one frame, the `main`
the program was launched by, on the thread running it and once it is called: the name of
the class declaring it, the method's name and, to a walker made with
`RETAIN_CLASS_REFERENCE`, that class; it names no file, line or bytecode index. Any other
thread, a run of tests and a program no `main` launches walk no frame; a run with
[mocks](testing.md#mockito) walks the code that called the walker and the test's own frame,
or, where no code of the test runs, a frame of the run.
A library finds the class a program started at so (Spring Boot's `SpringApplication`).

```java
public class Uncaught {
    static void check(int balance, int amount) {
        if (amount > balance) {
            throw new IllegalStateException("insufficient funds: " + (amount - balance));
        }
    }

    static void withdraw(int balance, int amount) {
        try {
            check(balance, amount);
        } catch (IllegalStateException e) {
            throw new RuntimeException("withdrawal refused", e);
        }
    }

    public static void main(String[] args) {
        withdraw(70, 100);
    }
}
```

```console
$ rontolisp Uncaught.java
Exception in thread "main" java.lang.RuntimeException: withdrawal refused
Caused by: java.lang.IllegalStateException: insufficient funds: 30
  at Uncaught.java:12 in Uncaught.withdraw(int,int)
```

**Some errors a compiler reports are not reported**, and such a program runs. A
`protected` field is reached from every class under its class (one of a JDK class from
every class), where the language allows an instance field only through a reference of that
class's own type, and a `protected` constructor by `new` from a class under its class,
where the language allows only `super(..)`. A `case` label dominated by a pattern written
before it is no error, and its body never runs. Of the warnings a compiler prints, only the
[unchecked ones](index.md#unchecked-warnings) of a call, a conversion, a cast and a
variable arity parameter and the one of a `catch` clause nothing reaches are.

**An accessor that throws inside a record pattern** ends the match with its own exception,
where a JDK wraps it in a `MatchException`. A record pattern calls the accessors a record
declares once for each `case` it is tested in; a JDK calls some once for several cases that
begin alike.

**A record's `hashCode`** is computed from its components in order, `31 * h + hash`; the
language leaves the number unspecified. A `Locale`'s is a number of its own, as a JDK's
is.

**`hashCode` and `toString` of an object declaring neither** are an identity number of
rontolisp's own, `Name@` and that number in hexadecimal. A `HashMap` keyed by such objects,
enum constants included, walks them in another order than a JDK, whose own order changes
from run to run.

**The order of a `HashMap` differs from a JDK's in two cases.** More than eight keys whose
hash codes fall into one bucket of a table of 64 buckets or more are walked in the order
they were put. Keys of a `Float` with few digits get there from 25 keys on (`0.0`, `0.5`, `1.0` ..: their
hash codes differ in the high bits only), keys of a `Double` with few digits from 64, and so
do the keys of a class whose `hashCode` has few values; strings and integers do not. `Set.of` and `Map.of` have
one fixed order, where a JDK picks another at every start.

**No reference is cleared by the collector.** A `WeakReference`, a `SoftReference` and a
`PhantomReference` keep their object until the program calls `clear()` or `enqueue()`, a
reference is put on its `ReferenceQueue` by `enqueue()` alone, a `WeakHashMap` keeps a key until
it is removed, and a `Cleaner`'s action runs where `clean()` is called, on every target. The
specification lets a collector keep what it could reclaim: a JDK started with a collector that
reclaims nothing (`-XX:+UseEpsilonGC`) answers the same. A program that reads a reference after
`System.gc()`, or a map's size after its keys were dropped, sees them kept where a JDK's default
collector has cleared them, and a cache keyed by objects the program drops grows with every key.
The null key of a `WeakHashMap` is walked first, where a JDK's place for it changes from run to
run.

**A library's comparator may be asked about other pairs than a JDK's.** Where a comparator in the
program's own source prints, counts or stores, or answers no order (`a > b ? 1 : -1`,
`(int) (a - b)`), every sort, `TreeMap` and `TreeSet` asks about a JDK's pairs, and a sort refuses
what a JDK's refuses (`Comparison method violates its general contract!`); a function the program
gives `Comparator.comparing` or one of its kin is such a comparator, written in place or held in a
variable first. In any other program a
sort of 32 elements or more is a merge sort of rontolisp's own, 5 to 13 KB of wasm smaller, and the
`size()` of a view of a range (`subMap`, `headMap`, `tailMap`, `subSet` ..) asks about its bounds at
each call: the order is a JDK's, the pairs are not. That shows where the comparator that counts is a
library's, and in the order `a - b` leaves where it overflows.

**A map's views are made at each call.** `keySet()`, `values()`, `entrySet()` and
`descendingMap()` answer a new view, where a JDK's map answers the same object every time:
`m.values().equals(m.values())` is `false`.

**A few answers of the unmodifiable collections differ.** A list of `List.of` of one or two
elements refuses an index outside it with `ArrayIndexOutOfBoundsException: Index 2 out of
bounds for length 2`, a JDK's with `IndexOutOfBoundsException: Index: 2 Size: 2`. The views of
a map of `Map.of` refuse even a change that changes nothing. The iterators of
`Collections.unmodifiableSet`, of `unmodifiableCollection` and of the views of `unmodifiableMap`
refuse a removal with the message `remove`, a JDK's with none. `List.of()`, `Set.of()` and
`Map.of()` answer one object each, as a JDK's do; `List.of` of an empty array, `Map.ofEntries()`,
`copyOf` of an empty collection and the list `toList()` or `toUnmodifiableList()` makes of an
empty stream are a new object at each call. An iterator of a list of `AbstractList`'s past its
end throws `NoSuchElementException` with no cause, where a JDK's has the list's
`IndexOutOfBoundsException` as its cause.

**A part of a list (`subList`) and an iterator of a list refuse a change made behind them**,
as a JDK's do, through the count `AbstractList.modCount` which `ArrayList`, `LinkedList` and
`Vector` keep and a class of the program under `AbstractList` keeps up if it wants them to.
A part of a list that was changed some other way refuses its members with
`ConcurrentModificationException`, and so does an iterator of a list after a change made
behind it. A part of a `LinkedList` or of a program's list differs from a JDK's in a few
answers: a changed part refuses `subList` where a JDK's makes one, the iterator of such a
part throws `ConcurrentModificationException` for a `next()` past the end where a JDK's
throws `NoSuchElementException`, and that of a `LinkedList`'s part `IllegalStateException`
for a `remove()` before `next()` where a JDK's throws `ConcurrentModificationException`.
The class of a part is `java.util.AbstractList$SubList`, where a JDK's part of an
`ArrayList` is `java.util.ArrayList$SubList`. A part of a `CopyOnWriteArrayList` compares
the array it was made over, as a JDK's does, and its iterator walks the array there was.

**A function that changes the collection it is given to is not always refused where a JDK
refuses it.** `forEach` and `replaceAll` of a `HashMap` or `LinkedHashMap` throw
`ConcurrentModificationException` at the next entry, a JDK's after the last. `compute`,
`computeIfAbsent`, `computeIfPresent` and `merge` of a `Hashtable` and the iterators of an
`IdentityHashMap` do not notice such a change. `addAll` of a `ConcurrentLinkedQueue`, a
`ConcurrentLinkedDeque` or a linked blocking queue adds the elements before a `null` it
refuses, where a JDK's adds none.

**The functions of `Math` are those of `StrictMath`**, so a result is the same on every
backend and processor. A JDK's `Math.sin`, `Math.exp` and the like may differ from it in
the last digit.

**A NaN has no payload.** Every NaN is one value: `floatToRawIntBits` and
`doubleToRawLongBits` give the bits `floatToIntBits` and `doubleToLongBits` give, and
`intBitsToFloat` and `longBitsToDouble` of any NaN's bits give that NaN.

**Regular expressions count characters, not UTF-16 units.** `java.util.regex` and the
`String` members that take a pattern run on an engine written for this project from the
`Pattern` documentation; a match's `start` and `end` count the characters of the input, as
`length` and `charAt` do here. Where a JDK's `find` steps between the halves of a surrogate
pair the matches differ. A character class or a property under `CANON_EQ` and `\N{name}`
are an error when the pattern is compiled. `Pattern` has `compile`, `matches`, `quote`,
`matcher`, `split`, `pattern`, `flags`, `asPredicate`, `asMatchPredicate`, `namedGroups` and
the flag constants; `Matcher` has `find`, `lookingAt`, `matches`, `group`, `start`, `end`,
`groupCount`, `hasMatch`, `reset`, `region`, `regionStart`, `regionEnd`, the anchoring and
transparent bounds, `hitEnd`, `requireEnd`, `replaceAll` and `replaceFirst` of a text or a
function, `appendReplacement`, `appendTail`, `toMatchResult`, `usePattern`, `namedGroups`
and `quoteReplacement`; `results` and `splitAsStream`. After `lookingAt` or
`matches` in a region with transparent bounds, a JDK's `start()` is 0 when a look-behind
read before the region; here it is the region's start. `replaceAll` and `replaceFirst` of a
text leave the matcher reset, where a JDK's leave it where their last search ended. After
`usePattern`, `toMatchResult()` answers a result none of whose groups took part, where a
JDK's throws.

**A `Scanner`'s match after a number is the token alone.** `match()` after `nextInt` ..
`nextBigDecimal`, and after their `hasNext`, has no group; a JDK's has the groups of its own
pattern of a number. The positions of `match()` and of `toString()` count from the start of
what the scanner holds: all of a `String`'s text, where a JDK's count from its buffer past the
first 1024 characters. A `Readable` is handed an empty `CharBuffer` of 1024 characters at each
read; a JDK hands it the scanner's buffer, positioned after what the scanner still holds.
Each read past the first asks for 1024 characters, where a JDK's asks for what its buffer
has room for: a `Scanner` of a `File` whose bytes stop being text past its first 1024
characters gives the tokens before another read than a JDK's does.

**A format refuses what a JDK refuses, a few in other words.** It reads the whole control
before it writes anything, as a JDK does. The compiler writes a format conversion by
conversion where its control is a constant, constants joined to `int`s
(`"%" + width + "d"`) or to values whose text the program gives no `%`
(`"  ".repeat(depth) + "%s"`), or one of a few constants: a choice between them, or those the whole
program gives a parameter, a field, a local or a method's answer. So the format of a method
or a constructor that hands on the control and the arguments it is given
(`log(String control, Object... args)`) is written so if every call in the program gives it
constants. Of any other an `IllegalFormatConversionException` names an
object of a class of the program, an array and a lambda as `an object`, where a JDK names the
class. A print of a format (`printf` and `format` of a `PrintStream` or a `PrintWriter`)
refused at an argument has written nothing, where a JDK has written the text before that
argument; `System.out.printf` and `System.err.printf` have written it where the compiler
writes the format conversion by conversion. A `Formatter`
has appended that text, as a JDK's has. A format written conversion by conversion names the
class of an argument declared of a `final` class and `an object` for another. The
`getArgumentClass()` of the exception a format raises is `null`. Where a constant control is
not written so, the `MissingFormatArgumentException` can name
its specifier as the control writes it, where a JDK writes the flags in an order of its own
and an index after them. A width counts the
code points of the text, where a JDK counts UTF-16 units. A converted argument is appended as
one text with its padding, where a JDK appends each character of the padding by itself. `%tZ` and `%tc` of a `long` or a `Date`
name the zone as `Date.toString()` does. A `Calendar` that only a library the program uses formats, as
an `Object`, is an `IllegalFormatConversionException`. The default locale is `Locale.US` until the program
sets another, and it is the locale of the `Formatter` a `Formattable` given to
`String.format` without a locale writes itself into
([any other locale](#a-locale-of-any-language)).

**A `MessageFormat` has the format types `number`, `choice`, `date` and `time` alone.** A
pattern naming another (`{0,list}`, `{0,dtf_date}` and the `java.time` forms) or the styles
`compact_short` and `compact_long` is refused by name when it is read, with an
`UnsupportedOperationException`, and so are `parse` and `parseObject`. A pattern of a type
is read where the program can give one: a pattern a call of the program gives
`MessageFormat`, or `Logger.log` or `logp` with parameters, and any message once the
program gives a `LogRecord` parameters; one no such call gives (a JUnit test's name, one
given by reflection) is refused the same way. So is `date` or `time` in a pattern computed
where the program runs, unless the program passes a `Date` on as an object somewhere (an
argument of a message, an element of an `Object[]` or a collection). A `Date` that only
reflection passes on is written as its `toString` by an argument of no type, where a JDK
writes its date and time. A pattern `applyPattern` refuses leaves the format as it was; a
JDK's keeps a mix of the two.

**A `Double` of 2^63 or more is written by the shortest digits that read back as it**, by
`DecimalFormat`, `NumberFormat` and a `MessageFormat`, where a JDK sometimes writes others:
`1e23` is `100,000,000,000,000,000,000,000`, a JDK's `99,999,999,999,999,990,000,000`.

**A `DecimalFormat` reads leniently only.** `setStrict(true)` is kept, and a `parse` of a
strict format is refused by name. `getCurrency`, `setCurrency`,
`NumberFormat.getCompactNumberInstance` and `formatToCharacterIterator` are not there.
`DecimalFormatSymbols.setInternationalCurrencySymbol` of a code of three capital letters
other than `USD`, `GBP`, `CAD` and `XXX` is refused by name, where a JDK sets the
currency it names. `getAvailableLocales` answers the five locales the library writes.
`DecimalFormatSymbols.hashCode` is a number of rontolisp's own: a JDK's follows the
identity of the `Currency` the symbols hold, and changes from run to run.

**A `BigInteger`'s primes are decided by one test.** `isProbablePrime` and
`nextProbablePrime` use the Baillie-PSW test, which no composite number is known to pass,
whatever the certainty above zero. A JDK tests with random bases, and at a low certainty
it may call a composite number prime (`25` at certainty 1); here it is not.
`BigInteger.probablePrime` and the constructor taking a certainty and a `Random` search
by rontolisp's own rule: numbers of the bit length from the `Random`'s bytes, odd and with
the highest bit set, until one passes the test. As in a JDK, the number has the bit length,
is prime, and a `Random` of the same seed gives the same number. Which number it is
differs from a JDK's, and so do the calls the `Random` receives (`nextBytes` only); the
certainty changes nothing, where a JDK's at zero or below may return a composite number.
A bit length below 2, or of 2^30 or more, is refused in a JDK's words. A `null` `Random`
is refused with words naming `nextBytes`, where a JDK names `nextInt` below 95 bits.

**A program holds the regions of the tz database it names.** Every program knows the zones
whose offset never changes: an offset (`+09:00`, `Z`), `UTC`, `GMT` or `UT` alone or with an
offset (`UTC+09:00`), and the fixed zones of the tz database (`Etc/GMT+5`, `Etc/UTC`,
`Zulu`). A region whose offset changes, such as `Europe/Paris`, is compiled into the program
with its rules, and only where the program names it. `ZoneId.of("Europe/Paris")`, the name
a constant, brings that one region, and so do `ZoneId.of("ECT", ZoneId.SHORT_IDS)` and
`ZoneRulesProvider.getRules("Europe/Paris", false)`. A parameter of a static or a private
method that the method never assigns and that is passed to `ZoneId.of` brings the regions of
the constants every call of the method passes it (`zone("Europe/Paris")` of
`static ZoneId zone(String id) { return ZoneId.of(id); }` brings Paris). `ZoneId.of` of any
other name computed where the program runs (a call through a method reference among them),
`ZoneId.of` with a map of aliases other than `SHORT_IDS`, and `getAvailableZoneIds()` bring
all of them. `ZonedDateTime.parse` written in the program's
own files or in a library of its source path brings the regions a constant text names
(`"2026-07-01T10:15+02:00[Europe/Paris]"` brings Paris) and all of them for a text computed
where the program runs. A region the program does not hold is unknown
to it: `ZoneId.of` throws a `ZoneRulesException`, and `ZonedDateTime.parse` refuses a text
that names it in its brackets. One call of `ZoneId.getAvailableZoneIds()` anywhere in a
program makes it hold them all. The first region costs a `.wasm` about 57 KB, each further
one a few hundred bytes, all of them about 48 KB more. The rules are the tz database's as
rontolisp was built with them, not the host's: a later change of the database reaches a
program when a later rontolisp compiles it. `ZoneRulesProvider` is the provider of those
rules alone: `registerProvider` and a provider's own methods are not there.

`ZoneId.systemDefault()` in a program that holds a region is the zone the host names where
the program knows it: the one the environment variable `TZ` names (a leading colon
dropped), or where `TZ` is unset or empty the one the link `/etc/localtime` leads to, which
a `.wasm` reads where the host grants it `/etc`. Otherwise it is a `ZoneOffset`, the offset
the host's zone has when it is called: `LocalDate.now()` is the host's date, and a date in
another season is then read at today's offset. A `.wasm` learns the host's offset as
[`decode-universal-time`](../guides/clock-and-random.md) does, and answers UTC where it
cannot.

A module compiled `--no-wasi` has no host that could name a zone: it reads no environment
and no file, and no glue hands it one. Its default zone is `GMT`, as a JDK's is where the
host names none. `ZoneId.systemDefault()`, `TimeZone.getDefault()` and the zone a `Date`
writes are all `GMT`, and the program holds no region for them. A program that wants another
zone sets it in its source, which holds that region alone:
`TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))`.

**A `java.util.Date` names its zone by the offset.** `toString` writes `UTC` where the host
is at UTC (`GMT` in a `--no-wasi` module) and `GMT+09:00` elsewhere, where a JDK writes the
zone's abbreviation (`JST`, `EST`). Before a region's first rule the offset is the host's local mean time
(`GMT-04:56` in New York before 1883), where a JDK reads the region's first standard
offset. The members deprecated since JDK 1.1 (`getYear`, `getHours`) are refused by
name.

**A formatter writes the words of the root locale and the English ones.** The months,
the days, the eras, the quarters, the halves and the periods of a day, the localized forms
(`ofLocalizedDate` and its kind), the patterns of a requested template (`ofLocalizedPattern`
and its kind) and the names of zones in words are those a JDK writes for the root locale,
`ENGLISH`, `US`, `UK` and `CANADA` ([any other locale](#a-locale-of-any-language)); a week
starts on Monday and its first holds four days of the year in `UK`, on Sunday and one day in
the others (`WeekFields.of`; [a week is its region's](#a-locale-of-any-language));
`ofPattern` without a locale, the localized forms, `ofLocalizedPattern` and the ISO forms
take the default locale, and `localizedBy` takes its locale and the ISO calendar, as none of these locales
names another calendar, a zone or other digits. A zone's name in words, like its id, is
read among the zones the program has (above): a name a JDK reads as a region the program
does not hold is read as the region it holds that writes the name, or not at all. A JDK
that has written a zone's names for `ENGLISH` writes some of that zone's names for `UK`
and `CANADA` as `ENGLISH` has them from then on (`Abidjan Daylight Time` where it wrote
`Abidjan Daylight Saving Time` for `CANADA`); the names here are the ones it writes before
that. A name a JDK writes as an offset (`GMT-05:00`) is the offset the zone has where the JDK
runs; here it is the one the tz database rontolisp was built with gives, as the rules are, so a
change of a zone's offsets that comes after the build reaches the names with a later build.
The `DecimalStyle` of each of these locales is the standard one, and
`DecimalStyle.getAvailableLocales()` holds the five. In the text
of a formatter, `parseDefaulting` shows as `Default(field,value)`, `appendChronologyId` as
`ChronologyId` and `appendChronologyText` as `ChronologyText(style)`, where a JDK shows the
identity of an object. The fields that are no `ChronoField` -- of weeks, quarters, Julian days or
the program's own -- are resolved in the order they were read, where a JDK's order changes
from run to run: it shows only where a text gives a day of the week twice (by its name and
by its number in the locale's week), or two such fields make two dates or two times. A
formatter of ISO's calendar that finds no zone in a value names the calendar where it is not
the value's own; in a program that never asks a value for its calendar
(`TemporalQueries.chronology()`), a value of the program's own counts as ISO's where it has a
year or a month, where a JDK asks it.

**`java.time` has the ISO calendar alone.** `Chronology.of` knows no other calendar and
`getAvailableChronologies()` holds ISO's alone. A
calendar of the program's own extends `AbstractChronology` and has its dates, date-times,
zoned date-times and periods as a JDK's does, and a formatter of `withChronology` writes and
reads in it, its weeks and Julian days included. `appendChronologyId` and
`appendChronologyText` write a calendar's id, as a JDK writes those of ISO's and of a
program's own in every locale, and read ISO's alone, where a JDK reads each calendar it has. A
calendar whose type is one of the five others a JDK has words for (`buddhist`, `japanese`,
`roc`, `islamic-umalqura` and its kin) writes and reads its eras as numbers. A text giving an
instant and a zone beside a date or a time is read as the instant's date and time, where a JDK
refuses another one. The message of a text whose fields make no value lists them in one order
(`{Year=2020, MonthOfYear=13}`), and of several fields of a time with no hour out of range
the same one is refused first; a JDK's order changes from run to run. A `ValueRange`, a
`ZoneRules`, a `ZoneOffsetTransition` and a `ZoneOffsetTransitionRule` have hash codes of
their own, and `IsoChronology` and `InstantSource.system()` hash as objects, as a JDK's do by
the identity of a class or an object.

**`Normalizer` reads the Unicode data of JDK 25.** A character whose data a later JDK's
Unicode adds or changes is normalized as JDK 25 does it. `normalize` of a text already in
the form answers that string itself, where a JDK sometimes answers an equal copy.

**Two older classes are the newer ones.** A `StringBuffer` is a `StringBuilder` and
`getClass().getName()` says so, so a `compareTo` through a raw `Comparable` of the one with the
other answers, where a JDK throws `ClassCastException`; a `Vector` is an `ArrayList` to
`instanceof`. An index outside a `Vector` is refused with an `ArrayIndexOutOfBoundsException` in
each member's words, as a JDK does; a negative index words what a JDK words by its array's
capacity (`Index -1 out of bounds for length 10`) with the size, since the list keeps no
capacity.

**The standard streams are the host's.** Their bytes are read and written as they are, and a
printed character is its UTF-8. A read of several bytes from `System.in` waits for the first
and takes what is at hand after it; a `.wasm` cannot ask its host what is at hand and reads
to the next line feed. `System.out` and `System.err` stay open after `close()`, and what
`main` leaves uncaught is written to the host's standard error whatever `System.setErr` was
given. A closed `System.in` is at its end, so a `Scanner` made over it again has no token, as
under a JDK, whose read throws `IOException` there.

**A `GZIPInputStream` always looks for a further member.** It reads on behind a member until
the stream beneath ends or fails, or gives bytes that are no member's header, and reads
`cat a.gz b.gz` whole on every target. A JDK asks the stream's `available()`, and where that is
0 it drops a further member of which it holds fewer than 19 bytes; it does not wait for a stream
that stays open behind a member and sends nothing, as a socket's may. The constructor reads
a whole buffer, and `inf` counts the headers, the trailers and all members. In both
decompressing streams a wrong checksum is refused at every read, where a JDK's second read of a
zlib stream says that the input ended.

**A `PrintStream` writes without calling its own other members.** A class of the program that extends
it and overrides `print(String)` sees the calls of `print(String)`, where a JDK's `println`,
`append` and `printf` call it as well. A stack trace is one `println` of its whole text, where
a JDK calls it for every line.

**Six charsets.** `UTF-8`, which is the default, `ISO-8859-1`, `US-ASCII`, `UTF-16`,
`UTF-16BE` and `UTF-16LE`; any other name is an `UnsupportedEncodingException` or an
`UnsupportedCharsetException`. Bytes that are no UTF-8 or no UTF-16 decode to U+FFFD, as
many as a JDK 25 writes. After its first print, `charset()` of a `PrintStream` in `UTF-16`
answers another object of the same name.

**An annotation is read as a JDK reads it.** An annotation of a type declared with
`@Retention(RetentionPolicy.RUNTIME)`, written on a class, a field, a method, a constructor,
a parameter, a record component, an enum constant or a package (its `package-info.java` in
the program's source tree) of the program or of a library on the source path, is answered by
`getAnnotation`, `getAnnotations`, `getDeclaredAnnotations`, `getAnnotationsByType` and the
rest where its type's `@Target` names that kind of declaration or there is none. Repeated
annotations of a `@Repeatable` type are one annotation of its container, and a class carries
the annotations of an `@Inherited` type a class above it carries, ahead of its own. A class
of the JDK and its members carry what a JDK 25's do (`@FunctionalInterface` on `Runnable`,
`@Deprecated(since="9")` on `new Integer(int)`, the JDK's own `@jdk.internal.ValueBased`).
An element answers what is written or the type's default, an array a new one each time;
`equals` and `hashCode` are the ones `Annotation` specifies, and `toString` writes a JDK's
text, the elements with a default first and in a JDK's order -- two of those that share a
bucket of its hash map are in the order declared, where a JDK's is its VM's. Each lookup
answers a new object, where a JDK answers one object each time. In a program whose own code
reads no annotation and lists none -- one whose library reads annotations for its own use,
as a Servlet container finds its servlets -- `equals` and `hashCode` of an annotation are an
object's and `toString` is refused where the program runs. An annotation where its type's
`@Target` does not let it stand is refused with javac's words.

**A declaration's generic types are the ones it writes.** `getGenericSuperclass`,
`getGenericInterfaces`, `getTypeParameters`, `getGenericReturnType`,
`getGenericParameterTypes`, `getGenericExceptionTypes`, `getGenericType` and
`toGenericString` answer, of a class of the program, of a library's class reachability
metadata declares and of a class of the JDK (as a JDK 25's: its own, and its members' where
it answers its members), the types the declaration names; of any other class of a library,
its own type parameters, superclass and interfaces, as `native-image` answers them with no
metadata. `Class.toGenericString()` leaves out the words `sealed` and `non-sealed`, which
`isSealed()` answers. A class of the subset's own under a JDK's package that is no public class of the
JDK's (a `List.of(..)`'s, the `values()` of a map) and the class of an interface's lambdas name
no generic type: `getGenericSuperclass` and `getGenericInterfaces` answer the classes
`getSuperclass` and `getInterfaces` do, and `getTypeParameters` none, where a JDK answers what
its own class there declares. `Class`, `Constructor` and `TypeVariable`, which a JDK declares
with a type parameter, answer theirs where reachability metadata names them or the call's class
object tells them (`Class.class.getTypeParameters()`), and are refused
where the program runs otherwise (`UnsupportedOperationException`). The types are a `ParameterizedType`, a `TypeVariable`, a `WildcardType` or a
`GenericArrayType`, written, equal and hashed as a JDK's, else the class object. A
constructor of an inner class or of an enum whose generic signature javac keeps leaves out
the parameters the compiler adds, as a JDK's does. The types are objects of the subset's own
classes, a new one each lookup. `getRecordComponents()` answers a record's components with
their types, signatures, accessors and annotations. A parameter (`getParameters()`) has the
name javac keeps without `-parameters` -- a record's canonical constructor's, else `arg` and
its place -- and the modifiers javac records of an inner class's instance around it, of an
enum's name and ordinal and of the parameter of an enum's `valueOf`, and, where javac records
those, whether each other one is `final`; under `--java-parameters`, the name and modifiers
javac's `-parameters` keeps ([Parameter names](index.md#parameter-names---java-parameters)),
of a library's class for the members its metadata declares alone.

**A type annotation is read as a JDK reads it.** `getAnnotatedType`,
`getAnnotatedReturnType`, `getAnnotatedParameterTypes`, `getAnnotatedExceptionTypes`,
`getAnnotatedReceiverType`, `getAnnotatedSuperclass`, `getAnnotatedInterfaces` and
`getAnnotatedBounds` answer the use of each type a declaration names, with the annotations
of runtime retention whose `@Target` names `TYPE_USE` written in it (JLS 9.7.4): an
`AnnotatedParameterizedType`, `AnnotatedTypeVariable`, `AnnotatedWildcardType`,
`AnnotatedArrayType` or `AnnotatedType` of the type its generic type is, with the uses of its
arguments, bounds, component and the type around a member type; written and equal as a JDK's,
a new object each time. A type variable carries the annotations written on its declaration. A
class of the JDK has none written. A member type of a generic class named through the raw
class (`Outer.Inner` in `Outer<T>`) is a JDK's raw class and the subset's parameterized type,
as its generic type is.

**A program finds a class by a computed name only where an index lists it or reachability
metadata declares it.** No class file is there to look in, on any target. `Class.forName` of
a name computed where the program runs finds the classes an index of annotated classes lists
and those GraalVM reachability metadata declares
([Reflection from reachability metadata](index.md#reflection-from-reachability-metadata)), and
is a `ClassNotFoundException` for any other, as under GraalVM's `native-image`; of a constant
name it finds the class the name names, and so does a constant name a static or private
method hands on unchanged to `Class.forName`. The index is a resource a program asks its class loader for by a constant
name, `META-INF/annotations/<the binary name of an annotation type>`: beside any file of
that name, rontolisp answers one listing the classes of the program's source tree and one
for each root of the source path, a binary name a line -- every class there that carries
the annotation, read while the program is compiled, a file the program does not name
included. That is how a library finds annotated classes with the code it runs under a
JDK, where it reads the class path ([A Servlet application](servlet.md#annotations)).
A system property the subset does not have (`java.class.path`) is `null`, and what a
library does under `if (System.getProperty(..) != null)` is not compiled.
`System.getProperties()` holds the properties `getProperty` answers, one object at every
call. A program that calls `System.setProperty` or `clearProperty` reads every property from
that object, as a JDK does (`getProperty`, `Boolean.getBoolean`, `Integer.getInteger`,
`Long.getLong`), and no key it may set is answered where it is compiled: the keys it sets by
constants, or every key where it sets one by a name it computes. In a program calling
neither, a property set through that object is not one `getProperty` answers, where a JDK's
`getProperty` reads the object. `user.dir` read by a constant keeps its answer whatever the
program sets: the host's working directory. `System.console()` is `null` on every target, as a
JDK's is where the standard input is no terminal. `System.getProperties()` does not hold
`org.graalvm.nativeimage.imagecode`.

**A class object says what a class is, and answers the members of the program's classes and
of the JDK's.** A `Class` answers its names, its modifiers, the class above it, the interfaces it
declares, whether a value is an instance, a cast, an enum's constants and its members. The members
a class of the program declares (`getDeclaredMethods`, `getDeclaredFields`,
`getDeclaredConstructors`) are the ones its source declares and the ones the language declares with
them (an enum's `values` and `valueOf` and its constructor taking the constant's name and ordinal
first, a record's accessors, `toString`, `hashCode` and `equals` and its canonical constructor, a
default constructor, an inner class's constructor taking the instance around it first), each with
the types, modifiers and text a JDK answers. A JDK's order is its own, and its arrays also hold the
members its compiler adds (a lambda's body, a bridge, an enum's `$values`); where a JDK lists a
bridge of a class of the program `getMethods` lists the method it stands for, and a local or an
anonymous class's constructor lists no local it reads. A lookup by name and types, a call
(`invoke`, `newInstance`) and a field's `get`, `set` and typed reads and writes are a JDK's:
dispatched, each argument unboxed and widened to its parameter, the answer boxed, refused with a
JDK's exceptions and words -- the object `null` or of another class, the count or a type of the
arguments, a final field, the class calling a member it may not use while the program did not ask
`setAccessible(true)`, a protected member of another package included (the class calling has to be
under the member's class, and the object under the class calling; a protected constructor never).
A name is a value the program computes, so every member of each class of the program whose class
object it has is in the compiled program, called only where a call can reach it: a call giving
arguments where one in the program does.
A class of the JDK answers its public and protected members, as a JDK 25's reflection lists them
(names, types, modifiers, exceptions, bridges, `getMethods`, `getFields`, the class's
modifiers), where the program holds its class object -- a class literal, the class of a value
(`getClass()`), a class found by its name -- or reads it above one (`getSuperclass`,
`getInterfaces`). Its private and package members are not there, as no program may use them, and its
members are listed in the order of their names. An interface the program reaches only through
`getInterfaces` answers none of its members by a name (`getDeclaredMethod(name)`,
`getDeclaredField(name)` of a name it declares are refused where the program runs,
`UnsupportedOperationException`), as the program holds no class object of it itself: a template
engine's walk over the interfaces of a value's class finds no default method there (jmustache's
`{{stream}}` of a list). A name it declares no method or field of is `NoSuchMethodException` or
`NoSuchFieldException`, so `getMethod(name)` and `getField(name)` walk past it (`Serializable`). The program keeps the members of no
other class: not of a class object it holds only as the type of a member reflection found, nor
of `Class` and the classes of `java.lang.reflect`, save one that reachability metadata names (an
entry of the type alone has one answer its members, as `native-image` answers a type it
registers) or that a call asks by a class object whose type tells it (`Method.class.getMethods()`,
where a variable of type `Class<?>` does not),
nor of a class of a library on the source path that no reachability metadata declares, nor of a
class of the subset's own under a JDK's package (a `List.of(..)`'s), nor of a class of the program
that no code of the program names except as an annotation element's class literal (the annotation
answers its class object). Such a class answers as
`native-image` answers a type no metadata registers, where a JDK lists and finds its members. It
declares none: `getDeclaredMethods`, `getDeclaredFields`, `getDeclaredConstructors` and
`getDeclaredClasses` are empty, and a lookup by a name and types is `NoSuchMethodException` or
`NoSuchFieldException`. Its public methods (`getMethods`, `getMethod`) are those of the classes
above it that answer theirs, `Object`'s among them, and its public fields (`getFields`,
`getField`) those of the classes and interfaces above it. A method it overrides is so the one of
the class above, whose call runs the override, where `native-image` answers none of that name.
`getMethods` and a lookup of a method that takes parameters leave out the methods of the
interfaces it declares, where `native-image` answers a default method of an interface it
registers; a lookup of a method of no parameter finds one. A lookup
the compiler can tell a JDK answers from the class itself is refused where the program runs
(`UnsupportedOperationException`) rather than answered wrongly: a method of no parameter by a
constant name the class declares, a member of a class of the JDK by a name it declares, and the
public methods of `Module` where neither metadata nor the call's class object tells it, as four of
them are `AnnotatedElement`'s (a `NullPointerException` in a program whose own source asks no
`Class<?>` for its public methods). A class of the subset's own under a JDK's package answers the modifiers and the annotations its
declaration in the subset writes, not a JDK's: a `List.of(..)`'s is `static` with no
annotation, a JDK's `static final` with one. In a
program asking no more of a method than its name and its class, `getDeclaredMethods` of a
library's class answers its methods by name; `getDeclaredConstructor()` answers a library's
class's constructor of no parameter. A library's class the metadata declares answers its members as a class of the program
does, and runs those the metadata declares; using any other is refused where the program runs
(`UnsupportedOperationException`: it runs only by reflection), as `native-image` refuses it. An
entry's `typeReached` condition counts where the program reaches its class anywhere, where
`native-image` asks it when the program runs. A member of a class of the
JDK runs by reflection where the compiled program holds what it runs: a method the program calls,
an instance method whose every body a call of it can run is in the program, a constructor the
program makes with, a constant, a static field of a class the program initializes, an instance
field. `String.format` and `formatted` run so only where the program also formats by a control
the compiler cannot tell. A lookup naming a member by constants
(`String.class.getMethod("length")`) puts it in the program, as GraalVM's native image keeps what
such a lookup names, and so does an entry of reachability metadata naming it. A method the compiler
answers in place of the library's (`Class.getModule`, `ClassLoader.getResource`, `Scanner.skip(String)`,
`Field.get`) runs only so, also where the program calls it. Any other use is
refused where
the program runs (`UnsupportedOperationException`: it runs only by reflection), as is a member the
subset's library lacks; `equals`, `hashCode` and `toString` of `Object`, and `name`, `ordinal` and
`compareTo` of `Enum`, run wherever they are found. So jmustache finds `{{length}}` of a `String`,
`{{size}}` of a list and `{{name}}` of an enum constant as a JDK does, and a template naming a member
the program calls nowhere (`{{blank}}`) fails with jmustache's own exception. `setAccessible(true)`
of a member of a class of the JDK that is not public, or of a class that is not, is an
`InaccessibleObjectException` in a JDK's words (the identity of the unnamed module is the subset's
own number); `trySetAccessible()` answers `false`. Refused where the program runs as well: calling
`getClass` through a `Method`, `newInstance` of a local or an anonymous class, and in a program
asking no more of a method than its name and its class, any other member of one
`getDeclaredMethods` answers. A final field set by reflection is read again where the program reads
it, also where it is a constant, which a JDK's compiler writes into each read. `getInterfaces()` of
a JDK class answers those of the subset's class that the program has. The classes above a JDK class
are the subset's: `StringBuilder.class.getSuperclass()` is `Object`, where a JDK has a class of its
own between the two, and `isAssignableFrom` knows the interfaces the subset's classes declare (a
`String` is a `Comparable` and a `CharSequence`). `o.getClass().isArray()` answers whether `o` is
an array, for a lambda too. The lambdas of an interface have one class, where a JDK makes a class
for each lambda expression: named `Name$$Lambda` after the interface's binary name (an
intersection's after its first interface), final and synthetic, under `Object`, implementing the
interface (each of an intersection), of the program's class loader, with no canonical name,
annotation, type parameter or member class. `getClass()` read as a value answers it of a lambda
typed by its interface or one above it, and of one typed `Object` where the program can tell the
lambda's interface (an `instanceof`, a cast or a default method of it) and has the interface's
class object (`Name.class`, or reflection reaching it); a name read off it
(`o.getClass().getName()`) answers of those lambdas. Of any other lambda `getClass()` is a
run-time error. A lambda's class declares no member, as any class whose members the program
does not keep, where a JDK lists the lambda's method and a constructor.
`synchronized (Name.class)` holds the monitor the `static synchronized` methods of the class hold,
which is not the monitor of the class object held in a variable.

**A class's member classes are listed with the last declared first**
(`getDeclaredClasses`), as a JDK lists them for a class whose code names none of them; a
JDK lists those its code names first, in the order its compiler met them. A class of the
JDK lists none: asking is refused where the program runs.
`ModuleFinder.ofSystem()` finds `java.base` alone, the module every class of the JDK is in
here.

**A proxy class is written when the program is compiled**, one for a list of interfaces: a
list a `Proxy.newProxyInstance` call writes as class literals, one reachability metadata
declares ([Reflection from reachability metadata](index.md#reflection-from-reachability-metadata)),
or the list of one annotation interface of runtime retention that a file of the program or
of its libraries writes an annotation of, where a call computes its list.
Any other list is refused where the program runs (`UnsupportedOperationException` naming the
entry to declare), after what a JDK refuses of a list: a class that is no interface, a
sealed interface, an interface twice. A list holding a local interface is refused too
(`UnsupportedOperationException`): no source can name the interface. The
loader is not asked, so no list is refused for an interface the loader does not see. A proxy
class has one method for a signature, which hands the handler the `Method` of the foremost
interface of the list that has the signature, as the API specification says, and returns the
most specific of the return types declared for it. Where interfaces declare a signature with
different return types (`Object v()` in `P`, `String v()` in a `Q` extending it), a call
through the wider one returns a handler's answer of the wider type under a JDK and is a
`ClassCastException` here, and of the list `P, Q` a JDK hands the handler `P.v` through `P`
and `Q.v` through `Q`, where both are handed `P.v` here. Where an interface declares a
method over a generic one's (`put(String)` over `put(T)`), a call through the generic
interface hands the handler the compiler's bridge method under a JDK (`put(Object)`) and the
method written here. Of several signatures no class can have (none of the return types
declared for one is assignable to all the others), the refusal names the first met, where a
JDK's choice follows no order the specification gives. A proxy class answers its name
(`jdk.proxy1.$Proxy<n>`, or `$Proxy<n>` in the package of an interface that is not public;
the number is the subset's own), its interfaces, its superclass and its modifiers. Its own
members (the constructor taking the handler, the methods) are answered by reflection where the
entry declaring its list declares members (`"allPublicMethods": true`, as `native-image` asks)
or the program calls `Proxy.getProxyClass`, and are otherwise refused as those of a library's
class no entry declares; `native-image` answers the constructor alone there. Where they are
answered, `equals`, `hashCode` and `toString` are listed as `Object`'s, where a JDK's proxy
class declares them, and the private members a proxy class declares are not a JDK's.
`Proxy.getProxyClass` answers the class `newProxyInstance` makes of the list, of the same
lists and with the same refusals. `InvocationHandler.invokeDefault` runs a default method of
the interfaces on the proxy and refuses what a JDK refuses, in its words, but for the modules
a JDK names after a class that is no box given for a primitive parameter, and the message of
a `null` given for one (none here). An annotation the program reads is
an object of a class of its own, where a JDK's is an instance of a proxy class:
`Proxy.isProxyClass` of its class is `false` and `Proxy.getInvocationHandler` of it throws
an `IllegalArgumentException`. Its class declares no constructor reflection answers, where a
JDK's proxy class declares one taking an `InvocationHandler`: `getDeclaredConstructor()`
throws a `NoSuchMethodException` as a JDK's does. Its class is in no class and is no member class,
as a JDK's proxy class is not: `getEnclosingClass()` and `getDeclaringClass()` are `null`,
`isMemberClass()` is `false`, and its modifiers hold no `static`. The proxy class of an annotation interface's list that no
call writes and no entry declares hands its handler a `Method` it looks up at each call,
equal to the one of the call before and not the same object, where a JDK's hands the same
one; its own members are not answered by reflection, `Proxy.getProxyClass` called or not.
`native-image` has that class of an annotation an element it keeps carries and of the
JDK's own annotations; here every annotation interface a file writes has it, and one of
the JDK's that no file writes has none.

**A class read from its class file** ([Using a third-party library](index.md#using-a-third-party-library))
is the class its instructions say, written as source, and what source cannot say is said
otherwise. A static field it writes outside its static initializer (CGLIB's do) is not
`final`, where a JDK's reflection answers `final`. A bridge method to a narrower return type
is no member: the method it stands for is the class's one method of its parameters. Its
parameters are named `arg0`, `arg1` and on, as reflection names those of a class file that
keeps no names. Its generic signatures and annotations are not read: its members are erased.
A call of a method no class above declares is the `NoSuchMethodError` a JVM throws where it
runs the call. A class file whose code holds a loop, `invokedynamic` (a lambda or a string
concatenation of javac's), a monitor, a subroutine or ranges of handlers that overlap, that has
a synchronized or native method, or that declares an interface, an enum, a record or a nested
class, is not read: the class is one no root has, refused where the
program's own code names it and a `NoClassDefFoundError` where a library's code naming it
runs, the warning saying what the class file holds.

**A method handle is a member the class objects answer, used as its type says.** A lookup
(`MethodHandles.lookup()`, with the access of the class calling it, or `publicLookup()`) finds a
method by its name, parameter types and return type in the class, the classes above it and its
interfaces, and a constructor by its parameter types, among the members reflection answers
(above), and decides there whether its class may use it. `invokeExact` and `invoke` have the type
a compiler gives the call: the static types of the arguments (`Void` for `null`), `void` for a
statement, a cast's type, else `Object`. `invokeExact` refuses a handle of another type; `invoke`
converts each argument and the result as `asType` does, and a handle of a variable arity puts the
arguments past its fixed ones into an array. The refusals are a JDK's, in its words, but for a
`NullPointerException` the JDK words after its own code. A member of a class of the JDK runs where
it would by reflection, and a lookup naming it by constants (a class literal, a name and
`MethodType.methodType` of class literals) puts it in the program. Two method types of the same
types are equal, not one object, which the specification allows.

**A resource is found when the program is compiled.** The bytes the program reads are
those of the file at the compile. A name computed when the program runs finds no source
file (`.java`), no class file and no file or directory whose name starts with a dot, where
the launcher finds them;
a program whose loaders may find more than it carries is refused when it is compiled
([Resources](index.md#resources)). Where the program's own reachability metadata declares
resources, such a name finds only what it declares, as `native-image` finds it, where the
launcher finds any file; a constant name still finds its file, where `native-image` finds
only a class literal's and finds it by a computed name too. The names a directory's stream reads are in the order of
their characters, where the launcher sorts them as the host's default locale does. The stream is a
`ByteArrayInputStream`. A JDK class finds no resource, not even the JDK's own, and the
platform loader none. A resource's URL is a native image's, `resource:/` and the
resource's path (`resource:/app/data.txt`), where the launcher's is `file:` or `jar:file:`
and where the file is on the machine: the output names no directory of the machine that
compiled it. It reads the bytes compiled into the output; any other `URL` has nothing to
read: `openStream` throws a `FileNotFoundException`, a URL made again from a resource's text
included, which a native image reads. A library's file is named in a message by its path
below its directory of the source path, or after its jar's file name
(`geo-sources.jar!/geo/Table.java`), not by where it is on the machine. A service a
`Class<?>` names is one whose class the program has. A bundle class `ResourceBundle.getBundle`
finds by a constant base name is a class of its own file or a member of it.
A `Control`'s time to live keeps a bundle for good unless it is `TTL_DONT_CACHE`:
`needsReload` is never asked. `Properties.loadFromXML` refuses a document with the words a
JDK's `InvalidPropertiesFormatException` has, but with no cause. The line of the date
`Properties.store` writes is a `java.util.Date`'s text (above).

**Every class has one protection domain, with no code source.**
`Class.getProtectionDomain()` answers the same domain for every class: no code source, no
class loader, no principal. A JDK answers so for a class of its own, and gives a class of
the program a domain whose code source is the directory or the archive it was loaded from,
which no target has; `native-image` names its executable there. `CodeSource` is the type
alone: no value is of it. A JDK's constructors of a domain and its permissions are not
there.

**A stream runs in order on the thread that asks for its result.** `parallel()` and
`parallelStream()` are kept (`isParallel()` answers `true`) and change nothing else: the
elements go through one at a time in the source's order, and a collector's `combiner` and
the third argument of `collect` and `reduce` are never called. A stream made inside
`flatMap` is closed once its last element is taken or the stream stops asking (`findFirst`,
`limit`, a match, `takeWhile`), as under a JDK; it is not closed where a later stage throws,
where a JDK closes it. `iterator()` and `Stream.concat` take the elements of such a stream
one at a time, where a JDK takes all of them before it hands on the first.
`Collectors.joining` refuses a `null` delimiter, prefix or suffix where it is called; a JDK's
does where the collector is used, with a message. `toUnmodifiableMap` refuses a `null`
function without the name a JDK's message gives it. `mapping`, `filtering` and `flatMapping`
of a collector of the program's own class whose `characteristics()` answers `null` refuse
it, where a JDK's hand the `null` on. A spliterator of the
subset's classes never splits: `trySplit` answers `null`. A collection changed while its
spliterator is read throws `ConcurrentModificationException` before the next element, where a
JDK hands that element on first.

**`mapMulti` and a gatherer hold what they give for one element until the later stages
ask for it.** The function of `mapMulti` runs to its end for an element before a later
stage sees the first of what it gave; under a JDK the later stages see each one as it is
given, including those past a `limit`. A gatherer's `push` answers `true`, and
`isRejecting()` `false`, until the stream has stopped asking; under a JDK they turn once
the later stages have enough, in the middle of an element. So a gatherer that pushes
until `push` answers `false` never returns here. The elements a stream hands on are the
same. `Gatherers.mapConcurrent` hands a result on when as many mappings as its limit are
under way or the stream ends; a JDK may hand on a finished one sooner.

**A stream that is sorted already is sorted again.** `sorted()` of a stream in its
elements' own order (`IntStream.range`, a `TreeSet`'s) takes every element before it hands
on the first, and `distinct()` of a set's stream asks each element its hash code; under a
JDK both hand on what they are given. A program that asks a stream for its `spliterator()`
gets a JDK's `sorted()` and `distinct()`, and a spliterator that reports what a JDK's does,
but that the one of `String.lines()` and `Files.lines` estimates `Long.MAX_VALUE` elements,
and that `IMMUTABLE` is not reported of `chars()`, `codePoints()` and a builder's stream of
fewer than two elements. The stream of a library's collection takes the elements of its
iterator, though the collection has a `spliterator()` of its own; a collection of the program's
own source is asked for it.

**What a program asks of its host has fixed answers.** `Runtime.availableProcessors()` is
1; `totalMemory()` and `freeMemory()` are 268435456 and `maxMemory()` is `Long.MAX_VALUE`,
since a `.wasm` is not told the memory its objects take. `System.getProperty` answers
`line.separator`, `file.separator`, `path.separator` and the encodings (`file.encoding`,
`native.encoding`, `stdin.encoding`, `stdout.encoding`, `stderr.encoding`, each `UTF-8`),
`java.version` and `java.specification.version` (`25`, the
release the subset's API follows); `user.dir` named by a constant is the working directory
([Files](#files)); `org.graalvm.nativeimage.imagecode` named by a constant is `runtime`, as in
an image GraalVM's `native-image` built, where a JDK has none: a program is compiled ahead of
time and reads no class file, as such an image, and a library asking it takes the way it takes
in one (Spring runs from its AOT engine's output, wraps no generic type in a proxy and
generates no class where it runs); any other key is `null`, `java.io.tmpdir` too. A program
that calls `System.setProperty` or `clearProperty` on that key reads what it gave from then
on, as in an image (GraalVM's `native-image` answers its initial value `runtime` to
`setProperty`, then the new one). A `static final` `boolean` or `String` field set from
constants, from that key, from other such fields and from static methods computing one of
them alone (Spring's `NativeDetector.inNativeImage`, `AotDetector`'s, CGLIB's) is decided
where the program is compiled, as Spring's native-image support computes those fields where
the image is built: what a condition on it does not take is not compiled, and it holds its
value even where its class's initialization reads it before assigning it, where a JDK reads
`false` or `null`. Where the program sets or clears that key (by its name, or by a name the
program's own source computes), no field a property decides is decided where the program is
compiled: the field is assigned when its class is initialized, as under a JDK.
`System.gc()` does nothing.
`System.getenv(name)` answers the host's variable -- a `.wasm` has those its host hands it
(`wasmtime run --env NAME=value`). `getenv()` is every variable, read once: one map,
unmodifiable, refusing a null and a name of another type as a JDK does. Its class is the one
`Collections.unmodifiableMap` answers, of `java.util` as a JDK's, but
`java.util.ImmutableCollections$MapN` where a JDK's is `java.util.Collections$UnmodifiableMap`;
the words of its exceptions are its own.

**Assertions are never enabled.** An `assert` statement is checked where the program is
compiled and evaluates neither of its expressions, as under a JDK started without `-ea`.

## A locale of any language

**A locale of any language is made, and writes as the root or an English locale does, or
is refused.** `Locale.forLanguageTag`, `Locale.of`, the constructors and the builder make a
locale of any language, script, country, variant and extensions, as a JDK does. What a
locale writes -- the numbers and words of `String.format`, `printf` and `Formatter`, a
`java.time` formatter's words and patterns, `DecimalStyle.of`, a field's or a calendar's
name, the numbers a `Scanner` reads and a `MessageFormat` writes, the symbols and patterns
of a `NumberFormat` and of a `DateFormat` -- is the root's for
`ROOT` and for a language a JDK has no data of (`xx`, `tlh`), the English ones' for
`ENGLISH`, `US`, `UK` and `CANADA`. Any other locale (`fr`, `en-AU`, one with a script, a
variant or a Unicode keyword such as `-u-nu-arab`) is refused by name, with an
`UnsupportedOperationException`, where the program would need that locale's own data:
`String.format(Locale.FRANCE, "%s", s)` and `DateTimeFormatter.ofPattern("uuuu-MM-dd",
Locale.FRANCE)` write, `String.format(Locale.FRANCE, "%,d", n)` and
`ofPattern("MMMM", Locale.FRANCE)` are refused. The conversions of a format that need it
are `%d`, `%e`, `%f`, `%g` and `%t`, and in Turkish, Azerbaijani and Lithuanian the
upper-case ones. `Locale.getAvailableLocales()` answers the five whose texts the library
writes, `ROOT`, `ENGLISH`, `US`, `UK` and `CANADA`. The default locale is `US` whatever the
host's is; after `Locale.setDefault` every member taking none is the member taking the one
set, and is refused where that one is.

**A week is its region's** (`WeekFields.of`, a formatter's week letters): the country's,
or the one a `-u-rg-` keyword names, its first day the one a `-u-fw-` keyword names; a
locale with no country starts on Sunday with a day, as under a JDK. **`toUpperCase` and
`toLowerCase` of a locale** change letters as the root does but in Turkish and
Azerbaijani (`I` and `ı`, `İ` and `i`) and Lithuanian (`i` keeps its dot under an accent);
where that needs a letter's combining class -- a dot above after other marks -- it is
refused. **`ResourceBundle`** looks a bundle up through the candidates of any locale, as
the default `Control` lists them. `Chronology.ofLocale` and `localizedBy` take ISO's
calendar; a calendar a `-u-ca-` keyword names (`japanese`), digits (`-u-nu-`), a region
(`-u-rg-`) or a zone (`-u-tz-`) is refused. `DecimalStyle.getAvailableLocales()` holds the
five locales.

## Files

**A file is the host's, and a `.wasm` has the directories its host preopens.** A relative
path is resolved against the working directory, which a `.wasm` takes to be its first
preopen: where that one is named relatively (`wasmtime run --dir .`), `getAbsolutePath`,
`getCanonicalPath`, `toAbsolutePath` and `toRealPath` answer a relative path, `toURI` and
`toUri` a URI of `file:` and that path, and `System.getProperty("user.dir")` null. A
temporary file is made in `/tmp` where no directory is given, which a `.wasm` reaches only
where its host preopens it. A `.wasm` follows, reads and makes no link whose target is an
absolute path: there such a link leads nowhere (`exists` is false, its attributes an
`AccessDeniedException`), and `readSymbolicLink` of it, `createSymbolicLink` of an absolute
target and `copy` of such a link with `NOFOLLOW_LINKS` are an `AccessDeniedException`.
A `.wasm` makes no hard link to or at a path outside its preopens: `createLink` is a
`FileSystemException` with `Operation not permitted`.

**What a file is, its size and its times are the host's `stat`, on every target, and a
`.wasm` has a part of it.** WASI's `stat` holds no time a file was made, so there
`creationTime` is the time of last writing, a JDK's answer on a file system that keeps
none. A `.wasm` writes no time before 1970: such a time is written as
`1970-01-01T00:00:00Z`, and on Preview 1 read as it too. `fileKey()` is the host's
device and inode, equal for two names of one file, and so is what `isSameFile` compares;
on a `.wasm` its numbers are those the WASI host gives, which tell files apart without
being the inode (wasmtime: a hash of the file's identity). The attributes named in a text are those of the `basic` view and, on the
interpreter and the JVM, of the `posix`, `unix` and `owner` views; a JDK on a Unix host has
`dos` and `user` too, which are an `UnsupportedOperationException` here (`View 'dos' not
available`) and which `supportedFileAttributeViews` does not name. `getFileAttributeView`
answers the basic view, the posix and the owner views where those are there, and null for
any other.

**Permission bits, owners and the space of a disk are the host's on the interpreter and the
JVM, and a `.wasm` has none of them.** There what may be done with a path is the host's
`access(2)`, the bits are read, written, given to a file made and to a copy (less the
umask, as a JDK makes one), a temporary file is `rw-------` and a temporary directory
`rwx------`, an owner and a group are named as the host's user database names them, and the
space is the partition's. WASI has no permission bits, no owners, no `access` and no
`statvfs`, so a `.wasm` answers as a JDK does on a file system with no POSIX view, or where
it cannot tell: `getOwner`, `setOwner` and `readAttributes` of `PosixFileAttributes` are an
`UnsupportedOperationException`, the `posix`, `unix` and `owner` views are not available by
name, `getFileAttributeView` answers null for them, `supportedFileAttributeViews` names
`basic` alone, `getPosixFilePermissions` and
`setPosixFilePermissions` are an `UnsupportedOperationException`, a `posix:permissions`
attribute to make a file with is refused (`'posix:permissions' not supported as initial
attribute`), a file and a copy have the host's bits, `canExecute` and `isExecutable` are
false, `canWrite` and `isWritable` of a directory false, `canRead` and `canWrite` of a file
whether it opens, the setters (`setReadable` ..) false, and `getTotalSpace`,
`getFreeSpace` and `getUsableSpace` 0.

**Some members do otherwise, and some are not there.** A shorter
`RandomAccessFile.setLength` writes the bytes it keeps again. `StandardOpenOption.SYNC`,
`DSYNC` and `SPARSE` change nothing. Every `Path` is of one class of the subset's own (what
`getClass()` answers), and so is the one `FileSystem`. A glob whose bracket expression is
empty (`[]`, `[!]`) is refused with words of the subset's own. Not there, refused by name:
`Path.register`; `FileSystem.getUserPrincipalLookupService`, the
`dos` and `user` views (`DosFileAttributes`, `UserDefinedFileAttributeView` ..);
`FileDescriptor` and the channels.
`FileSystems.newFileSystem` of a file finds no provider (`ProviderNotFoundException`): an
archive is not read as a file system.

**In the browser a program that reaches a file, or asks for `user.dir`, is refused before
it runs**: the page has no file system. One that only computes paths runs.

## Buffers

**A buffer's class is the subset's.** `getClass().getName()` of a buffer is the class it is
made by (`java.nio.ByteBuffer`, `java.nio.IntBuffer`), and of a view of a byte buffer one of
the subset's own (`java.nio.ByteBufferAsIntBuffer`), where a JDK names each kind
(`java.nio.HeapByteBuffer`, `java.nio.DirectByteBuffer`, `java.nio.ByteBufferAsIntBufferB`).
`toString()` names the kind as a JDK's does. A direct buffer is an array, which it does not
hand out. A charset's coder is of a class of the subset's own as well
(`java.nio.charset.StandardCharsetEncoder`).

**The native order is little-endian on every target.** `ByteOrder.nativeOrder()`, and the
`order()` of a buffer that is no view of a byte buffer, is `LITTLE_ENDIAN`, as a wasm module's
memory is; a JDK on a big-endian machine answers `BIG_ENDIAN`.

**A `CharBuffer` wraps a text as it is.** A `CharSequence` that is no `String` is read
through `charAt`, so a character outside the Basic Multilingual Plane is one element of it,
where a JDK's is two.

**`Charset.encode` writes the bytes `getBytes` writes**, the three of a surrogate with no
partner too where `getBytes` does ([What differs](#what-differs)). A `CharsetEncoder` counts it
malformed and writes its replacement, `?`, as a JDK's does.

**A direct buffer starts at an address every unit size divides.** `alignmentOffset` and
`alignedSlice` of a direct buffer answer as if it did, so they answer a JDK's for a unit of up
to 16 bytes; for a larger unit a JDK's answer depends on where the buffer was allocated. A heap
buffer answers for a unit of one byte only and refuses a larger one, as a JDK's does.

**Not there**, refused by name: the channels.

## Threads

**On the interpreter a virtual thread keeps the host's stack.** A thread a program starts
-- `new Thread`, a pool's, a `CompletableFuture`'s -- is a platform thread of the
program's stack size (`--stack`, 16 MiB by default), so a recursion a JDK's thread holds
runs as in a JDK. A virtual thread (`Thread.ofVirtual`, `startVirtualThread`) cannot be
given a stack size: it held 1,266 calls of an ordinary recursive method where a JDK's
virtual thread held 18,047 (measured 2027-01-01). An overflow a thread leaves uncaught
writes `Exception in thread "<name>" java.lang.StackOverflowError` on standard error (no
frames) and ends that thread alone; a future's `get` throws an `ExecutionException` whose
cause is a `StackOverflowError`, and an `exceptionally` or an uncaught handler sees that
exception.

**The threads of a `.wasm` take turns.** A `.wasm` has one stack, so a thread there runs
until it waits -- in `wait`, `join` or `sleep`, at `yield`, at a monitor another thread
holds -- and a thread that can go on runs then. A started thread first runs when the thread
that started it waits. Every such execution is one the language allows, which promises no
thread a turn. Four kinds of program show it.

- A loop that never waits keeps its turn. The turn is given up once in about a thousand
  rounds by a loop that reads what another thread writes the way the language shares it: a
  `volatile` field, an atomic, a `synchronized` method or block, the interrupt. A loop its
  own progress ends -- over an iterator it takes the elements of, over indexes it raises
  below a bound -- and one whose test and exits read only locals it computes keep the turn
  whatever their body calls; so do a loop that reads a plain field instead, one that asks
  an object through an interface inside its body
  (`while (true) { if (future.isDone()) break; }`), one whose only such read is in making
  the exception a `throw` throws (an `SQLException`'s constructor reads `DriverManager`'s log
  writer), and one turning while its thread holds a monitor. These let no other thread run until they end. `Thread.yield()` or a `sleep` in
  the loop gives the turn.
- Threads that all wait for one another end the program with a message on standard error
  and the status 1, where a JDK waits for ever: two threads each holding the monitor the
  other enters, a pool that is never shut down, a `Timer` that is never cancelled. A
  program serving under `wasmtime serve` is not ended so: a request there may be waiting
  for what the next one brings ([The HTTP server](#the-http-server)).
- A `toString()` or a `hashCode()` that `String.format` or `printf` asks for, and the
  `toString()` of an exception being reported, cannot wait. One that has to -- it is
  `synchronized` and a sleeping thread holds its monitor -- ends the program the same way.
- A Java file with no `main` that a Common Lisp program loads is refused when it starts a
  thread or a server.

**Under `--optimize=closed` no thread leaves a function in its middle.** A thread the
program starts runs, to its end, where the thread running waits -- in `join`, `wait`,
`sleep`, a lock, `yield` -- or ends, the one started first first; a request runs on the
host's call with the threads it starts until its response has ended
([No Thread Switch Inside a Function](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)).
Every such execution is one the language allows. A pool's thread with nothing to do -- a
worker with no task, a scheduled pool's or a `Timer`'s thread with nothing due -- is not
left waiting there: it stays the same thread, its locals and state kept, and goes on where
a task, a shutdown, an interrupt or its time wakes it, so a pool runs as a JDK's does, the
one `CompletableFuture`'s `...Async` methods and `HttpClient.sendAsync` run on included. A
thread that would wait for one below it, which cannot go on before it has ended, ends the
program with a message on standard error and the status 1, where a JDK goes on: two
threads handing work back and forth, a task waiting for what the thread that handed it
over does next. At the end of `main` a pool's thread that is no daemon keeps the program
until its keep-alive time is up; one with none, of a pool never shut down, ends it so,
where a JDK waits for ever. A loop that only another thread ends, and that neither waits
nor yields, never ends. `main` of a served component that waits after `start()` for what a
request brings stops the instance so as it starts: let `main` return.

**Under `--optimize=closed` a `--no-wasi` module's start-up has run where the program was
compiled.** Its static initializers and `main` ran there, and the module begins from the
objects they left
([The Start-Up Run Where the Program Is Compiled](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)):
a time they read is the compilation's, where a JDK reads it as each process starts. A
start-up that asks its host for anything else -- entropy, a file, a socket -- runs where
the module starts, as under the other levels. A component's has so run where it asks its
host for nothing, the time included, or where the build asks for the run: then an
environment variable, an argument and a file it asked for are not there, whatever the host
has. `String.intern()` answers a string constant
only where code the module can still run uses it or an object the start-up left holds it:
a string made of the text of any other interns to itself, as in a native image, where a
JDK answers the constant.

**In a browser a program that starts threads runs as a `.wasm`.** **Run** on these pages
and the playground run a program on the interpreter, which in a browser has one stack and
cannot leave a thread waiting on it. A whole program that can start a thread is therefore
compiled in the page to a Preview 1 `.wasm` and run by the browser: its threads take turns
as above, and it has what a Preview 1 module has; its HTTP requests
([The HTTP client](#the-http-client)) and its local time zone are the browser's. A buffer at
the playground's REPL stays on the interpreter and starts no thread: `start()` is refused
there with a message, and the playground's **Run source** runs the program whole.

**What is shared without a monitor or `volatile` is the host's.** On the interpreter and
the JVM a field two threads read and write with neither may be read stale, as the language
allows. `volatile`, `synchronized`, `Thread.start` and `join` order what they order in the
language.

**A pool is not in every respect a JDK's.** A task put into `getQueue()` by the program
waits for the next `execute`. A scheduled pool keeps its tasks in a table of its own, so
its `getQueue()` is empty. `CompletableFuture.defaultExecutor()` answers the pool the
stages run on, which is not the object `ForkJoinPool.commonPool()` answers. A
`LongAccumulator` and a `DoubleAccumulator` hold one value, where a JDK folds the values
of each thread apart and so asks for a function with the identity given. A `ForkJoinPool`
starts a thread whenever none is free for a task: its parallelism is a number it answers,
2 for `new ForkJoinPool()` and 1 for the common pool. An exception a task threw is thrown
again as it is; a JDK throws a copy holding it when another thread ran the task.

**A `ConcurrentHashMap` keeps the order a JDK 25 walks it in**, but for a table of 64
chains or more in which nine keys share one chain.

**A `ConcurrentSkipListMap`'s iterator reads the key above the last one it gave.** It gives
the entry it read ahead even when that was removed since, and never refuses a change; a key
put after such a removal between the two is given here, where a JDK's iterator may pass it
by. A function given to `compute`, `merge` and their kind runs once, under the map's monitor.

**An iterator of `ConcurrentLinkedQueue`, `ConcurrentLinkedDeque` and the blocking queues walks
the elements there were when it was made.** Its `remove` takes the element it gave out of the
queue; where the queue changed meanwhile and holds that element more than once, it takes the
first equal one (walking back, the last), where a JDK's takes the one it gave.

**A thread notified in `wait` may still be `WAITING`.** `getState` answers `BLOCKED` for a
thread waiting to enter a monitor another thread holds; one that was notified and waits
to take its monitor again may answer `WAITING` or `TIMED_WAITING` until it has it.

**A field updater is made of class literals and a constant name.**
`AtomicIntegerFieldUpdater.newUpdater(Node.class, "next")` is read where it is written, so
the classes are class literals, with or without casts around them
(`(Class<Node>) Node.class`), and the name a constant: any other call is refused by name
when the program is compiled. What a JDK finds wrong with the field -- no such field, one
the class calling it may not reach, another type, not `volatile`, `static` -- is its
exception where the call runs. Two boxes of one value are one object to a swap of a box's
field, as they are to `==` ([What differs](#what-differs)).

**A thread's number is rontolisp's own.** `threadId()` and the number in `toString()` count
the threads of the program from 1.

**A shutdown hook that calls `System.exit` ends the program.** It writes a line on standard
error and ends with the status 1, where a JDK's hook waits there for ever and the program with
it. The hooks are started in the order they were added, which a JDK does not promise.

## The HTTP client

**A request is sent by the transport of the target**
([`rontolisp:fetch`](../guides/http-fetch.md)), so what belongs to a connection is the
transport's and has no member: a proxy, an authenticator, an `SSLContext`, WebSocket. `version(..)` is kept and answered, and no transport reads it; a
reply's `version()` is `HTTP_1_1` whatever was spoken. A request with no `User-Agent` of
its own carries rontolisp's.

**A time limit is the transport's, in milliseconds.** `timeout` and `connectTimeout` are
[`rontolisp:fetch`](../reference/functions/rontolisp-fetch.md)'s `:first-byte-timeout` and
`:connect-timeout`: a part of a millisecond counts as one, and the body of a reply is not
timed. In a component the limit of `timeout` is counted once for the connection and
once more for the start of the reply. On a `--no-wasi` reactor whose host fetches
(`--host-fetch`) a client's `connectTimeout` is kept and answered, and has no effect: the host
makes the connection under its own limits.
The `timeout()` of an `HttpRequest` of a program's own class is an
`UnsupportedOperationException` where the request is sent, in a program that gives no
builder a time limit.

**A request is sent as `GET`, `HEAD`, `POST`, `PUT`, `DELETE`, `OPTIONS` or `PATCH`.** Any
other method a builder took (`TRACE`, `get`) and `expectContinue(true)` are an
`UnsupportedOperationException` where the request is sent.

**A body is read whole.** `send` returns, and the future of `sendAsync` completes, once
the whole reply is in: the stream `BodyHandlers.ofInputStream()` answers reads a body
already there. `BodyPublishers.ofInputStream` is read to its end before the request is
sent, and so is the publisher of `BodyPublishers.fromPublisher`: it is asked for all its
items at once (`request(Long.MAX_VALUE)`) where a JDK asks for one at a time. How a body is
framed is the transport's, whatever made it: the interpreter, the JVM backend, a `--native`
executable and a component under `wasmtime` send every body with its length, and so does the
`fetch` of node and of a Worker for a module compiled `--host-fetch`; a JDK sends a length
for a string, an array and a publisher given one, and chunks for a stream and a publisher
given none. A component sends a `DELETE` without a body chunked and empty. A `BodyHandler` is
a function choosing among the subscribers of `BodySubscribers`, and a body is published by
`BodyPublishers`; a `BodySubscriber` or a `BodyPublisher` of a program's own class is an
`UnsupportedOperationException` where it is used. `BodyHandlers.ofString()`
reads the charset a reply's `Content-Type` names when it is UTF-8, ISO-8859-1 or US-ASCII,
and UTF-8 otherwise; `ofString(charset)` reads any.

**A failure is an `IOException` with the transport's words**, a refused connection a
`ConnectException` on every backend; a JDK has more classes (`UnknownHostException`,
`SSLHandshakeException`).

**`sendAsync` completes its future on a thread of the common pool**, or of the client's
`executor`. In a `.wasm` the [threads take turns](#threads). In a component and a
`--native` executable a thread waiting for a reply leaves the others their turns, as one
waiting in `sleep` does, so a `main` may ask the program's own server.

**In a browser a request is the browser's.** **Run** on these pages and the playground send
it as the page would: a site answers only what it lets the page ask (CORS), and the browser
follows every redirect whatever `followRedirects` says, undoes a `Content-Encoding` it knows
(gzip and the like) and sends a `User-Agent` of its own. A failure, a refused connection
included, is an `IOException` with the browser's words. A client's `connectTimeout` has no
effect. A request's `timeout` is kept where the playground runs a program on the interpreter
in a cross-origin isolated page; anywhere else a request with one is an `IOException`. A program that starts threads sends a request when it is made and waits there until
the whole reply is in: no other thread goes on meanwhile.

**Cookies** are the client's own: one given a cookie handler asks it before each request
it sends, a redirect's too, and hands it each reply, as a JDK's does. The store of a
`CookieManager` made with none sends the cookies of one path length in the order it kept
them, those whose domain matches the host first; a JDK may send them in another order, and
answers `getURIs` in an order of its own. A `Set-Cookie` field `put` cannot read is passed
over with nothing logged; a JDK logs it. `CookieHandler.setDefault` is kept and answered, and
nothing asks it, as a JDK's `HttpClient` does not. A handler's `get` answering `null` is an
`IOException` whose message is not a JDK's.

**A `URI`** is checked as a JDK checks one, with its messages, but for an address in
brackets, of which only the characters are checked. `hashCode` is not a JDK's number, and
`compareTo` orders by the text. The constructors of several parts, `normalize`,
`relativize` and `toASCIIString` are not there.

**A `URL`** is cut and refused as a JDK cuts one, with its messages, of the protocols a JDK
has a handler for, and `resource`, a native image's. `equals` compares the host's text,
where a JDK first asks for its address. `hashCode` is not a JDK's number. `URL.of`, the
constructor of a context and a text, and `getContent` are not there; `openConnection`
reads what `openStream` reads, its length a native image's (-1 for a directory).

## The HTTP server

**A server serves through the transport of the target**, the one a Clack application is
served through, so what belongs to a connection has no class or member: `HttpsServer` and
what configures it; the backlog is not read. A program serves through one server: binding a
second while one is bound is an `UnsupportedOperationException`.

**`SimpleFileServer` serves where the target has files**: the interpreter, the JVM and a
`--native` executable. Under `wasmtime serve` and in a `--no-wasi` reactor no directory is
there, so `createFileHandler` and `createFileServer` throw `IllegalArgumentException: Path
does not exist`. A file's type is the one a JDK 25 gives its extension, measured over every
extension of up to three letters and digits and those common registries name; any other
extension is `application/octet-stream`. A file is read whole before it is sent.
`getResponseHeaders()` holds the fields a handler set, never the `Date` and length fields a
JDK's exchange adds once its head is sent; the `VERBOSE` lines of `createOutputFilter` show
them as a JDK writes them, but for the `Connection` field of an HTTP/1.0 request.

**Under `wasmtime serve` the host owns the port and the program's life.** The address of
`create` is not bound (`--addr` is) and `getAddress()` answers it as given. The host starts
an instance of the program for the requests it likes: wasmtime 51 hands one instance up to
128 requests, 16 of them at once, and drops it after a second with none in hand, so a
static field lasts as long as its instance and no longer. An instance's start is `main` up
to its end, or up to where no thread of the program can go on; from then on the program
runs while the host has a request of that instance in hand. A request stays in hand after
its response while a thread of the program waits for a time or for a reply that request
was the one to ask the host for, so a task scheduled by a handler runs once its handler
has answered. An instance starts for a request, never before one: `main` runs as the
first request of the instance arrives, and a thread it puts to sleep goes on at its time,
that request kept in hand until then. After `stop` an instance answers 503 until the host
drops it. `wasi:http` tells a handler neither its peer nor its port: `getRemoteAddress()`
is `0.0.0.0:0`, and the port of `getLocalAddress()` is 80.

**On one stack a request is a thread taking turns with the program's others**
([Threads](#threads)): in a `--native` executable and a component a handler may wait for a
thread, and `main` may wait for ever after `start()`. A thread that never gives up its
turn keeps every request from being answered.

- A `--native` executable takes the next request at a thread's turn, and where no thread
  can go on: a handler that waits -- asleep, for a thread, for the reply to a request it
  sent -- lets it in, and a thread turning in a loop lets it in at its turn. With no
  thread left that can go on, the executable waits for the next request.
- Under `wasmtime serve` a handler that waits -- asleep, for a thread, for the reply to a
  request it sent, for what another request brings -- leaves its instance to the host,
  which hands that instance other requests meanwhile:

  ```console
  server.createContext("/held", exchange -> {
      RELEASED.await();                     // answered once /release has been asked
      exchange.sendResponseHeaders(204, -1);
  });
  server.createContext("/release", exchange -> {
      RELEASED.countDown();
      exchange.sendResponseHeaders(204, -1);
  });
  ```

  The request that ends another's wait has to reach the same instance, and which instance
  a request reaches is the host's choice: wasmtime 51 hands a request to an instance whose
  requests all wait, and may start another when several arrive at once. A request waiting
  for what never comes waits as long as the host lets it.

**Under `--optimize=closed` a component's instance runs one request at a time.** A handler
that waits holds its instance: a request the host hands it meanwhile is answered after, and
`/held` above is not answered -- no thread is left to end its wait, so the instance ends
with a message on the standard error, that request gets the host's `500` or a cut
connection, and the host starts another. So is one that waits for another thread with a
limit past thirty seconds from where the request began to run, or that waits again after
them. An exchange answered later, after its handler returned -- by a task of a pool, at a
task's time, by another request -- holds nothing meanwhile. A reply of
`java.net.http.HttpClient` and a socket's connect, accept and read are waited for holding
the instance, and what a request to the same instance would give ends it after thirty
seconds
([No Thread Switch Inside a Function](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)).

**A `--no-wasi` reactor is called for one request at a time, and no time passes within a
call, unless the build says `--host-timer`.** Its clock is the one its host sets before
each call. The call answers once the request's exchange is answered, and a handler may wait
for a thread of the program until then; a wait nothing can end within the call before the
exchange is answered -- a sleep, a time limit, what another request brings -- ends the
instance, as `System.exit` and an exception `main` leaves uncaught do: the host's call
fails, and the generated Worker answers `500` and starts the program anew for the next
request. An exchange no thread of the call answers, and that no thread waits for a time to
answer, is answered `500` at the end of the call. Under `--host-timer` the host waits for
the program, through JSPI: a wait for a time waits in the host's timer, and a request whose
threads cannot go on waits in the host, which calls the program for other requests
meanwhile -- so a request can wait for what another brings, and an exchange nothing answers
stays open, as a JDK's. The threads go on after the last answer, as a JDK's do: the host
calls the program again for what they have left, and the generated Worker hands that call
to `ctx.waitUntil`, so it lasts as long as the platform keeps the Worker. What the
program prints is discarded unless the build says `--host-output`, which makes it the
Worker's log, the report of what ended the instance included. The host's `Request` tells a handler neither its peer nor its
port, as `wasi:http`, and takes no `TRACE` request. Its `Headers` join the values of a
field with `, `: a response field set more than once goes out as one line (`Set-Cookie`
apart), and a request field sent more than once is one value to a handler, where every
other target keeps the values apart as a JDK does.

**A handler runs on the executor's thread, and an exchange outlives it as a JDK's does.**
With no executor the thread that takes the requests runs the handlers one at a time, named
`HTTP-Dispatcher` as a JDK's; else it hands the executor each request and goes on to the
next. An exchange its handler returns from unanswered is answered by whichever thread
answers it later -- another request's handler, a thread of the program's -- and holds no
thread meanwhile; one nothing answers stays open until the server stops.

**A body in chunks goes out as it is written on the interpreter, the JVM and under
`wasmtime serve`.** After `sendResponseHeaders(status, 0)` a chunk is on its way there when
its write returns; a `--native` executable and a `--no-wasi` reactor send the body whole,
with its length, once it ended. A body of a length told ahead is sent when all of it is
written. The transport frames a response: a `Content-Length` or `Transfer-Encoding` field
of the handler's is dropped.

**A request that fails is answered.** A handler, a filter or an authenticator that throws,
an exchange closed having sent no head, and a body shorter than its length closed are a 500
with no body, where a JDK closes the connection. An executor that refuses a request is a 500
too. An exception `main` leaves uncaught after `start()` ends the program.

**A handler that throws after `sendResponseHeaders(status, 0)` cuts its body short**, as
a JDK does: the connection closes with no last chunk, and under `wasmtime serve` with
nothing sent at all where the head had not left yet. A `--native` executable and a Worker
have sent nothing by then and answer the 500 of a failed application, `Internal Server
Error`. Those two and `wasmtime serve` print the exception on the standard error (a
Worker: its log), where a JDK prints nothing.

**`stop` waits its delay as a JDK's does**, until the requests in hand are answered or the
delay has passed, and for all of it when a handler calls it before answering its own; then
the exchanges still in hand are cut. A JDK's `stop` can also wait its whole delay once a
handler threw or a client closed its connection, and for a request of which only a part has
arrived; this one waits for none of them.

**The request is whole before the handler runs**: its body is read in. A write after the
end of a body in chunks is an `IOException` saying `stream closed`, where a JDK throws a
class of its own.

**A `--native` executable's server on every interface is one of four octets**, as its
sockets are ([Sockets](#sockets)): `getAddress()` answers `/0.0.0.0:8000`, where a JDK on a
host with IPv6 answers `/[0:0:0:0:0:0:0:0]:8000`.

## Sockets

**A socket is the target's own TCP socket.** `Socket` and `ServerSocket` reach the host's
network through the program's own sockets, on every target that has them:

| Target | Build | Sockets |
|---|---|---|
| Interpreter, JVM | `rontolisp App.java`, `-o App.class` | the JDK's |
| WASM component | `-o app.wasm --component`, run with `wasmtime run -S inherit-network=y` | `wasi:sockets`; a name is looked up with `-S allow-ip-name-lookup=y` |
| Native executable | `--native` | the executable's own |
| `--no-wasi` module, a Cloudflare Worker | `-o worker.wasm --no-wasi --host-sockets` | the host's `connect()`, through the glue `--emit-js-glue` writes |

A plain Preview 1 module has no network: the program's first socket throws a
`SocketException` naming `--component` and `--native`. In the browser the first socket
throws, and so does a `--no-wasi` module's built without `--host-sockets`, naming the flag.

**A `--no-wasi` module's sockets only connect, and end with their request.** Its host is
`connect()` of `cloudflare:sockets`, which has no listener: a `ServerSocket` and a `bind`
throw a `BindException`. A connect nothing takes is a `ConnectException` with the host's
words whatever the reason, a name not found included; where the host does not tell the
local end, `getLocalPort` is 0 and `getLocalAddress` the wildcard address. Under the
generated `worker()` a socket left open ends with the request that opened it, and its next
use throws `SocketException: Socket closed: the request that opened it has ended`. No
socket can be waited for while `main` runs: the instance ends there. Built with
`--host-timer` too, `main` can wait for one, and a socket it made ends with the first
request.

**A name is looked up where the socket connects, binds or listens** (see
[Names](#names) for `InetSocketAddress`), and an address made with `createUnresolved` is
refused there with an `UnknownHostException`, as a JDK refuses it.

**A connected socket's options are the host's.** `TCP_NODELAY`, `SO_KEEPALIVE`,
`SO_LINGER`, `SO_OOBINLINE` and `IP_TOS` (`setTcpNoDelay`, `setKeepAlive`, `setSoLinger`,
`setOOBInline`, `setTrafficClass`, or `setOption` with `StandardSocketOptions`) set before
the connect are given to the host's socket when it connects, and set after, at once; a
getter answers what was set. `sendUrgentData` sends its byte as the host's urgent data. A
component's host has only `SO_KEEPALIVE` of these: the others are kept and answered back
there, and `sendUrgentData` throws a `SocketException`. The time limit of `connect`, the
read deadline of `setSoTimeout`, a server socket's accept deadline and `shutdownInput` /
`shutdownOutput` are the host's on every target.

**Some options are only kept and answered back:** the buffer sizes (8192 and 65536 until
set, where a JDK answers the host's), `SO_REUSEADDR` and `SO_REUSEPORT`, and a server
socket's `IP_TOS`. A connection a server socket accepts has the server socket's
`SO_REUSEADDR` and receive buffer size. `setTrafficClass` drops the two low bits, as a
JDK on Linux answers. `supportedOptions()` holds the standard options a JDK's holds;
`jdk.net.ExtendedSocketOptions` and `IP_MULTICAST_IF` are not in the subset.

**A connect a time limit or a close ended goes on in a component's host** until the host's
own connect ends: `wasi:sockets` lends the socket to its connect, so the host's socket is
released then, where a JDK closes it at once.

**What has come is counted by the stream.** `available()` answers the bytes the stream has
taken from the host and not handed out, else those it can take with no wait, 8 KiB at most.

**What the host says is the host's.** A refused connection is a `ConnectException`, a
failed bind a `BindException`, a read, a connect or an accept past its time a
`SocketTimeoutException` and a name not found an `UnknownHostException`, with a JDK's
words, as are an address in use, one no interface has and a connection its peer reset; the
words of any other failure are the host's, and a component's are its error code in the
operating system's words. A component reads a connection its peer reset as the end of the
stream.

**A thread waits for a socket while the others go on**, on one stack too
([Threads](#threads)): in a `--native` executable and a component, a connect, an accept and
a read wait among the threads, each until its time limit. Where no thread can go on, a
`--native` executable waits in its host for the sockets its threads wait for and the time
one waits for, and for the next request of a server of `com.sun.net.httpserver` in the same
wait. Under `--optimize=closed` a component's thread waits for its socket where it is, the
threads it started running first: a connection to a database, made, written to and read by
one thread, runs as under a JDK, and two threads of the program that wait for each other
through a socket -- its own server and its client, a reader and the writer it reads for --
end the program with a message
([No Thread Switch Inside a Function](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)).

**A read takes what has come in one read of the host's**, as a JDK's does: reading a MiB
through an 8 KiB array takes about 40 ms in a `--native` executable and in a component and
0.2 s on the JVM, against a few milliseconds under a JDK.

**Not there**, refused by name: `getChannel`, a `Socket` of a `Proxy`, `SSLSocket` and
`javax.net.ssl`, `DatagramSocket`.

## Names

**An address has four octets or sixteen.** `InetAddress.getByName` reads an address
written in numbers as a JDK does -- four octets in one to four decimal numbers, sixteen in
the forms of RFC 4291, in brackets or not, with a scope by number -- and answers an
`Inet4Address` or an `Inet6Address`; sixteen octets that map an address of four are one of
four. A text C's `inet_aton` reads and a JDK does not (`0x7f.1`) is refused before any
lookup, as a JDK refuses it. A scope by an interface's name is refused with `no such
interface`: no interface is looked up, where a JDK takes the name of one of the host's.

**A name is asked of the host's resolver** on the interpreter, the JVM, a component and a
`--native` executable: `getByName` and `getAllByName` answer its addresses, those of four
octets first; `getHostName` and `getCanonicalHostName` the name an address has, else its
numbers; and `getLocalHost` the host's own name looked up. A component asks
`wasi:sockets/ip-name-lookup`, which wasmtime answers under `-S allow-ip-name-lookup=y`;
without it every name but `localhost` is an `UnknownHostException`. A component has no
reverse lookup, so an address's name is its numbers, and is told no name of its host, so
`getLocalHost` throws an `UnknownHostException`. A served component that opens no socket
looks no name up, so that it imports nothing of `wasi:sockets`, which `wasmtime serve`
grants only under `-S cli=y`. A plain Preview 1 module and a `--no-wasi` module have no
resolver: a name there is an `UnknownHostException`, and `getLocalHost` throws one. On
every target `localhost` is the loopback address where the resolver does not know it, as on
a JDK.

**The words of a name not found are the host's**: a JDK's on the interpreter and the JVM;
the C library's in a `--native` executable, on Linux those of a name of no address and of a
resolver that does not answer in glibc's words, as a JDK there reports them; and a
component's error code in glibc's words. A JDK 25 puts an object's name in front of
the host's name in the message of `getLocalHost`'s `UnknownHostException`; here a
`--native` executable's says the name and why.

**An `InetSocketAddress` of a name is unresolved** until a socket connects or binds with it
and the name is looked up there; a JDK looks the name up when the address is made. Only
`localhost` and an address in numbers have their address at once.

**A socket connects, binds and listens on an address of sixteen octets** on the
interpreter, the JVM, a component and a `--native` executable. A server socket on every
interface takes connections of sixteen octets only on the interpreter and the JVM: a
component's and a `--native` executable's binds every interface of four octets.

## Digests and keys

**The algorithms are every digest a JDK has**: `MessageDigest` of MD5, MD2, SHA-1, SHA-224,
SHA-256, SHA-384, SHA-512, SHA-512/224, SHA-512/256, SHA3-224, SHA3-256, SHA3-384, SHA3-512,
SHAKE128-256 and SHAKE256-512, `Mac` of the HMAC of each but MD2 and SHAKE,
`SecretKeyFactory` of PBKDF2 over the HMACs of SHA-1 and the SHA-2 family, under every name
and alias a JDK takes. A name a JDK has and the subset does not -- the PBE Macs, `SslMacMD5`
and `SslMacSHA1`, DES, DESede and the PBE factories -- is refused by name where a program
writes it; a name computed where the program runs gets the JDK's `NoSuchAlgorithmException`.

**A `SecureRandom` is the host's entropy under every name.** A seed is taken and adds
nothing, so no `SecureRandom` repeats another's draws, where a JDK's `SHA1PRNG` seeded before
its first draw repeats them.

**The classes are the subset's own.** A digest's class is one of the subset
(`rontolisp.internal.Sha256` where a JDK's is `java.security.MessageDigest$Delegate$CloneableDelegate`),
and so is a derived key's. `SecretKeySpec.hashCode` and a derived key's are numbers of the
subset's own, the same for equal keys. A `NullPointerException` met while a factory reads a
key of the program's own has no message.

**The providers are a JDK's, holding the subset's services.** `Security` lists the twelve
providers a JDK installs, under their names, version (`25`) and descriptions. `SUN` holds the
digests and the `SecureRandom`s, `SunJCE` the Macs and the PBKDF2 factories, each under the
names, aliases and attributes a JDK's provider gives it; the others hold none. A service's
class is the subset's (`rontolisp.internal.Sha256`, `java.security.SecureRandom`,
`javax.crypto.Mac`), and so is a DRBG's of parameters (`java.security.SecureRandom$Drbg`).
What `getInstance` makes follows the subset's own tables: an entry a program puts in or
removes from `SUN` changes what the provider answers, not what `getInstance` makes, where a
JDK follows it.

**A provider of the program's own** holds the entries it puts and answers the services they
name. `getInstance` of a service it holds answers the `NoSuchAlgorithmException` a JDK
answers for a class it cannot find: the subset makes no class from its name.

**A DRBG keeps its parameters and holds a draw or a reseed to them**: its strength (112,
128, 192 or 256 bits) and whether it resists prediction. Every draw is the host's entropy;
the personalization string and the additional input add nothing. Where a generator refuses
parameters at `getInstance`, the refusal names the subset's class `java.security.SecureRandom`
where a JDK names its own, and its cause is `IllegalArgumentException` for `SHA1PRNG` too,
where a JDK's is a `NoSuchMethodException`.

**Not there**, refused by name: `Security.addProvider`, `insertProviderAt`, `removeProvider`
and the security properties, `Provider.Service.newInstance`, `MacSpi`, `SecretKeyFactorySpi`
and `SecureRandomSpi`.

## Calendars and time zones

**The default zone is the host's, and a program asking for it holds every region.**
`TimeZone.getDefault`, `Calendar.getInstance()` and `new GregorianCalendar()` read the zone as
a JDK reads it on Linux: `TZ` less a leading colon, else the zone file the link
`/etc/localtime` names; a region or a three-letter id is itself, a custom id normalized, a
POSIX string (`JST-9`, `EST5EDT,M3.2.0,M11.1.0`) the custom id of its offset, any other name
`GMT`. The host names its zone where the program runs, so such a program holds every region of
the tz database, some 60 KB of a `.wasm` more than one region. A `.wasm` reads `TZ` where its
host passes it and the link where `/etc` is granted; else its zone is `GMT`. A module
compiled `--no-wasi` can read neither, so its zone is always `GMT` and it holds no region for
it. The
`user.timezone` property is not read (a program sets no system property). Differs: a `TZ` that
is a file's path, or that starts with `posix/`, is `GMT` (a JDK reads the file's offset now, or
the region after the prefix). `TimeZone.setDefault` sets the zone everything that takes the
default one reads from then on, `java.time` and the text of a `Date` too.

**Refused where no rule of a JDK's answers was found**, with `UnsupportedOperationException`:
the offsets of a region whose offset changes once `setRawOffset` gave it another raw offset (a
zone of one offset takes the new one); a region's offsets, and a `SimpleTimeZone`'s daylight
saving, in the last three years a `long` holds; a `SimpleTimeZone`'s daylight saving before
1600, at an instant and a change both within the raw offset's size plus the savings of one new
year, and with a time mode other than `WALL_TIME`, `STANDARD_TIME` and `UTC_TIME`;
`GregorianCalendar.roll` of `WEEK_OF_MONTH` before 1583, of `WEEK_OF_YEAR` before 1582 or of
a day in a week another year numbers, of `DAY_OF_WEEK` of a day of 1583 in a week begun in
1582, and of a time field to a time the clock skips, from after that change; a `DAY_OF_WEEK_IN_MONTH` below -306783378; a first day of
the week or a least count of days outside 1 to 7; `TimeZone.getOffset` of an era, a date and a
time of the zones `getTimeZone` and `SimpleTimeZone` make; `GregorianCalendar.getActualMaximum`
of `YEAR`, of a week field before the year 1 and of `WEEK_OF_MONTH` in 1582;
`Calendar.getInstance` of a locale a JDK gives another calendar (`th-TH`, one with a `-u-ca-`
keyword but `gregory`). Where the fields of an
instant are refused, the `get` or `set` that needs them throws; a calendar whose instant alone
is read goes on.

**A `SimpleTimeZone` answers as a zone asked for the first time.** A JDK's answer can depend
on what the same zone, or the zone a clone copied, was asked before (a schedule whose start
and end come in another order from one year to the next).

**A calendar's and a zone's `toString` is `Object`'s**, and their hash codes are numbers of
their own, equal for equal objects.

**`getTime()` computes every field.** After it `isSet` is `true` of each and `clear(int)`
leaves the others computed, where a JDK has computed the instant alone and still counts the
fields the program set as the ones set.

**A calendar that is not lenient refuses as a JDK's does**, in its words, but two cases
with an `UnsupportedOperationException`: a day of October 1582 named by a week of the month,
and a week date (`setWeekDate`) before the year 1. In any calendar `getWeekYear` and
`getWeeksInWeekYear` of a date before the year 1 are refused the same way: a JDK's week
years there follow no rule found.

**A `SimpleDateFormat` writes the name of a region (`z`) where the program's own source
gives the pattern.** `PDT`, `Pacific Daylight Time` and the `GMT-07:00` of a
`SimpleTimeZone` of a name of its own are written as a JDK writes them in a program whose
own source gives a pattern naming `z`, a style naming it or a pattern computed where the
program runs (a `MessageFormat`'s too), or that holds the names for another class (the `z`
of a `DateTimeFormatter`, the `%tZ` of a `Calendar`): the names are 11 KB of a module. In a
program where only a library it uses gives such a pattern, as Spring and Jackson do to read
RFC 1123's dates, `z` writes `UTC`, `GMT`, their names in full and the offset an id states
(`GMT+09:00`, `Etc/GMT+5`), and is refused with an `UnsupportedOperationException` for any
other zone. The letters `Z` and `X` write every zone's offset.

**A `SimpleDateFormat` reads the names of UTC and GMT alone.** A text is read where it is
`GMT` with or without an offset, an offset, `UTC`, or one of the two names in full; a
region's name (`PST`, `Japan Standard Time`, the British `Greenwich Mean Time` of London) is
not read, and the reading fails as for any other text. A JDK looks for a name among the
names of its default zone before the others (`UTC` is then read as `Etc/UTC` where that is
the default zone); here the default zone is not looked at.

**A `SimpleDateFormat`'s numbers are its own.** They are written and read as the format's
number format does as it is made (an integer format of no grouping, digits of any script
read), except that a number read is a minus sign and digits alone: a JDK's also reads
`NaN`, `∞` and an exponent there (`1E3` as 1000). `setNumberFormat` is refused by name, and
changes to the format `getNumberFormat` answers are not followed. The protected
`numberFormat` is set once the program calls `getNumberFormat` somewhere. The words are the
symbols': a calendar of the program's own is not asked for its `getDisplayName`.

**Not there in a date format**, refused by name: a week year (the letter `Y`) written of a
date before the year 1, `DateFormatSymbols.getZoneStrings` and `setZoneStrings`;
`DateFormat.Field` and `formatToCharacterIterator` are not there. `getAvailableLocales`
answers the five locales the library writes. `DateFormatSymbols.hashCode` is a number of
rontolisp's own.

**Not there**, refused by name: `getDisplayName` and `getDisplayNames`,
`setGregorianChange`, `GregorianCalendar.from`; `TimeZone.getAvailableIDs`,
`getDisplayName`; `Date`'s `parse`, `toLocaleString`, `toGMTString` and the constructor of
a text.

## JDBC

**The drivers are the program's.** `DriverManager` holds the drivers registered, in their
order, and at its first lookup (`getConnection` of a url, `getDriver`, `getDrivers`,
`drivers`) makes each driver the program's `META-INF/services/java.sql.Driver` names, as a
JDK does: a driver registers itself as its class is initialized, and the first that cannot
be made ends the making, unreported. The `jdbc.drivers` system property is not read
(`System.getProperty` knows no such key). No driver comes with the subset.

**A trace written to the log writer has no frames.** While `DriverManager` has a log writer,
a lookup writes the lines a JDK writes, and an `SQLException` writes its trace as it is
made; the trace is the lines a JDK writes but the `at` lines and `... n more`.

**Not there**, refused by name: `javax.sql.RowSet` and the `javax.sql.rowset` packages; of
`javax.naming`, `InitialContext`, `CompositeName`, `CompoundName`, the other packages and
`NamingException.appendRemainingComponent` (which makes a `CompositeName`).

## Logging

**Where a record was made is told by its call.** A JDK finds the class and the method that
called a logger on its stack. Here each call of a `Logger` method that makes or is handed a
record tells it its class and its method, named as a compiler names them (`<init>`,
`<clinit>`, `lambda$main$0`). Two differences follow. A call through a method reference
(`list.forEach(log::info)`) tells nothing, so `SimpleFormatter` writes the logger's name
where a JDK writes the frame that called the reference. A lambda's number counts the
lambdas, `super::` references (`Outer.super::` too) and array constructors (`String[]::new`)
before it; a compiler also counts the other method references it makes a method of (of a variable arity
method, of an inner class's constructor, an array's `clone`), so a lambda after one of
those has a number one lower. A call of SLF4J's logger, or of its fluent builder's `log`,
tells it the same way, and SLF4J's own classes tell nothing: a record names the frame that
called SLF4J, which its binding to `java.util.logging` finds on its stack under a JDK
([Logging](logging.md)). So does a call of Commons Logging's `Log` (`trace` to `fatal`), its
classes telling nothing; its `Jdk14Logger` hands `Logger.logp` the method it finds on its
stack, which here is the method that call told.

**The configuration is the default one, and the program changes it.** The root logger is at
`INFO` with a `ConsoleHandler` on the standard error, made when the root's handlers are first
asked for. No configuration file is read: no target has the `java.util.logging.config.file`
system property. `LogManager.getProperty` answers the default configuration's `handlers`,
`.level` and the `ConsoleHandler`'s `level` and `formatter`; `readConfiguration()` restores
that configuration. `SimpleFormatter` writes its default format. A build with
`--wasi-logging` makes the root's handler one a JDK does not have, which hands each record to
the host's log ([The host's log](logging.md#the-hosts-log)); `getProperty("handlers")` names
it.

**A configuration read finds its classes through reachability metadata.**
`LogManager.readConfiguration(InputStream)` does with each key what a JDK 25 does: a
logger's level (`<logger>.level`, `.level` for the root), `handlers` and
`<logger>.handlers`, `<logger>.useParentHandlers`, and the `level`, `filter`, `formatter`
and `encoding` a `ConsoleHandler` or a `StreamHandler` reads under its class's name.
`java.util.logging.ConsoleHandler`, `StreamHandler` and `SimpleFormatter` are made by their
names. Any other class a key names is one
[reachability metadata](index.md#reflection-from-reachability-metadata) registers with its
constructor of no parameter, as in a native image; without the entry it is a class not
found, where a JDK loads it: a handler's is told on the standard error, a formatter's and a
filter's leave the handler its default, as a JDK treats a name it does not find. The text
of the exception told with a handler that cannot be made is the subset's own. The `config`
key is not read. A build with `--wasi-logging` makes the host's handler where `handlers`
lists `java.util.logging.ConsoleHandler`, with the level the configuration gives the
console's.

**A logger is kept.** A JDK may collect a logger nothing holds, and the level set on it with
it; here a logger of a name lives as long as the program. `LogRecord.getLongThreadID` is the
thread's `threadId()`, a number of rontolisp's own ([Threads](#threads)).

**Not there**, refused by name: resource bundles (`Logger.getLogger(String, String)`,
`logrb`, `setResourceBundle`; a `Logger` subclass given a bundle's name throws
`UnsupportedOperationException`), `updateConfiguration`, `FileHandler`, `SocketHandler`,
`MemoryHandler`, `XMLFormatter`, `LoggingPermission`. A
message parameter with a format type is formatted by `MessageFormat`: `{0,number}`,
`{0,choice,...}`, `{0,date}` and `{0,time}` as a JDK formats them, a type `MessageFormat`
does not have yet (`{0,list}`) with an `UnsupportedOperationException`, which a handler
reports through its `ErrorManager`.

**Commons Logging finds `Jdk14Logger` only where reachability metadata declares it**
([Logging](logging.md#commons-logging)): without it, and without SLF4J beside it,
`LogFactory.getLog` throws `LogConfigurationException: No suitable Log implementation`,
where a JDK finds the class on its class path.

## JavaBeans

**No introspection or AWT.** `Introspector` has `decapitalize` and the cache flushes alone;
`getBeanInfo` and the search path of `BeanInfo` classes are not there, nor `PropertyEditorManager`
or `Beans`. A `PropertyDescriptor` is made of a bean class and its method names or of the
methods, as Spring's binding makes one. The members that take or answer AWT's classes are not
there: `PropertyEditor.paintValue` and `getCustomEditor`, `BeanInfo.getIcon`,
`SimpleBeanInfo.loadImage`. `EventSetDescriptor` is made of the methods or their descriptors
only, not by the names it would look the methods up by.

**An `IndexedPropertyDescriptor` asks its own getters in another order.** Where a class of the
program overrides `getIndexedReadMethod` and the other getters, the descriptor calls them as
its checks need, which is not the order nor the count of calls a JDK makes; what it answers is
the same.

## Currencies

**A `Currency` has no locale.** `getInstance(Locale)`, `getSymbol`, `getDisplayName` and
`availableCurrencies` are not there. A code is refused with a JDK's words, counted in UTF-16
units: a code holding a character beyond the BMP has a length other than a JDK's.

## What is refused

Each of these is an error naming the construct and its position. In a library on the source
path, a statement naming a JDK class or member the subset lacks is a warning instead, and
throws where it runs ([Using a third-party library](index.md#using-a-third-party-library)).

- Reflection: of `java.lang.invoke`, what [The JDK classes](classes.md) does not list (`VarHandle`, the
  combinators of `MethodHandles`, the handles of a field such as `findGetter`, `Lookup.in`).
- A `switch` over a `long`, a `float`, a `double` or a `boolean`.
- Of `java.util.concurrent`, what [The JDK classes](classes.md) does not list.
- Any JDK class or member [The JDK classes](classes.md) does not list: reflection, what
  [Files](#files) and [Calendars and time zones](#calendars-and-time-zones) name. Of `java.net`, everything but `URI`, `URL`, the
  addresses, [sockets](#sockets) and the [HTTP client](#the-http-client): `HttpURLConnection`,
  `DatagramSocket`, what [Sockets](#sockets) names.
