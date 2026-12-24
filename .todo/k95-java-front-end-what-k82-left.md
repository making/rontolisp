# k95. Java front end: what k82 left (the streams, the members met, the collections)

Difficulty: High

**Important -- licence and naming: read `.kb/java-frontend-provenance.md` before writing
anything.** The library is Java source embedded in every compiled program.

State after k82 (2026-11-21, `.kb/java-frontend.md`, "The copies of `copyOf` and the halves
of a surrogate pair"): `List.copyOf`, `Set.copyOf` and `Map.copyOf` answer a collection of
their own kind as it is, the two halves of a surrogate pair are the one character they
spell wherever text is made on every backend (`.kb/characters-code-points.md`, "The two
halves of a surrogate pair meeting"), and `chars()` answers the UTF-16 units. What follows
is what j98, k03, k05, k12, k26, k47, k55, k60, k71 and k82 left, most valuable first. The
classes j71 left are `.todo/k85` .. `k91`. 2026-11-29: the heap's small function of k82's
profile found and its wasm part fixed (the heap bullet, rewritten); where an `int` field's
bytes go measured. 2026-12-03: `Duration.dividedBy`, the relative index of a format,
`usePattern`, `namedGroups` and the three empty collections' fields made; a format's flags
and a double's conversions taken out of every formatting program (-21 % of wasm); on wasm a
declared variable that is a general vector's subscript read raw (the heap -9.6 % of fuel);
the rest as it was (`.kb/java-frontend.md`, "What k82 left"; `members/`, `sizes/` and
`fuel/` of the k95 artefacts). 2026-12-06: a format's control refused as a JDK refuses it,
whole before anything is written, with no check in a program whose constant controls a
JDK takes; `%c` of a byte, a short and a number that is no code point; `%#0Nx`; the
boxes' `TYPE`, `Locale`'s extension keys, `translateEscapes`' high surrogate
(`.kb/java-frontend.md`, "A format's control refused as a JDK refuses it"; `fmt/` of the
k95 artefacts). 2026-12-24, done (`.kb/java-frontend.md`; the directory of the k95 artefacts in
brackets): a JDK's pairs asked of a comparator by a sort of fewer than 32 elements (`sort/`) and
by `TreeMap` and `TreeSet` (`tree/`); the empty collections one object each, a null asked of a
`Set.of` or a `Map.of` refused, the words of a refused removal (`imm/`); type arguments found
from what a call is given to (`infer/`); a collector's marks and its finisher (`coll/`); the
halves of a pair written alone (`half/`); an enum leaving an interface's method to its
constants, a constant named in full as a label over a type above its enum, `sealed` and
`static` where the language implies them, `Collections.disjoint` and `copy`,
`BinaryOperator.minBy` and `maxBy`, `binarySearch` and `fill` of a range (`idiom/`: 62 programs
of everyday idioms answer as a JDK). 2026-12-24, the second round, all but the last in a program
that can tell alone, a question answered while the program is lowered: a sort of 32 elements or
more and a range of a `TreeMap` ask a comparator about a JDK's pairs (`sort/told.py`); a stream's
spliterator reports what a JDK's does, and `sorted()` and `distinct()` hand on what is so already
(`marks/`); `Locale.setDefault`, `TimeZone.setDefault`, `System.setOut`, `setErr` and `setIn`
(`defaults/`); the members listed as lacking (`members/`, `calendar/`). 2026-12-24, the third
round: a comparator made of a function held in a variable, a field or a parameter asks about a
JDK's pairs (`sort/held.py`); a collector asks one of the program's own for its members in a JDK's
order, and a null in a function's place is met where the collector is used (`coll/Coll2.java`,
`Coll4.java`); a null text is refused by the members of `String` and `StringBuilder` that take one,
at -63 B raw in rest-controller's Worker (`null/`); a block lambda's `return` is typed as an
expression lambda's value; the boxes' constructors, `CharSequence.compare`, the checks of `long`
indices, `Map.Entry.copyOf`, `Vector.setSize` and `copyInto`, a UUID's fields of time,
`TimeUnit.of`, `toChronoUnit` and `convert(Duration)`, the parses of a part of a sequence,
`compress` and `expand`, `asLifoQueue`, a reader's lines, a builder's `codePointAt` and
`codePointBefore`; `IO.println` of a `char[]` (`members/Mem2.java` .. `Mem4.java`, `Cmp.java`,
`Cp.java`).

**How a member's answer is learned**: a Java program printing a transcript, run under a
JDK and under the four backends and compared -- a grid where the cases can be listed, a
seeded generator where they cannot. The JDK
leg of `JavaSpecE2eTest` compiles the corpus with javac: a case's `main` may declare no
checked exception, and a line that differs from a JDK by decision can be in no case.

## The collections

- **What is left of the collections nothing changes** (`deviations.md`): `List.of` of one or two
  refuses an index with the array's words (+632 B default, +264 `size` in every
  `List.of(..).get` program, 2026-12-23); `Map.of`'s views refuse a change that changes
  nothing (`AbstractMap`'s views were 500 B), and its entries answer a null asked for in a map
  of none or of two and more (`imm/OneEntry.java`: 10 of 77 lines); `List.of` of an empty array
  and `copyOf` of an empty collection are new objects; an `AbstractList` iterator past its
  end has no cause (a `catch`: +7.1 KB default, +3.5 `size` in a program walking such a list);
  a map's views are new at each call, so `m.values().equals(m.values())` is `false` (a field a
  view in every `HashMap` is some 275 B each).
- **A comparator that tells its pairs and is not seen to** (`JavaComparisons`,
  `deviations.md`): a library's (its counting would put the sort's 12.8 KB in every program of the
  library), the order `a - b` leaves where it overflows. A function held in a variable is told
  by its interface since 2026-12-24, not by what the variable was given: a program handing
  `Comparator.comparing` a variable pays the sort where ANY function it writes for that
  interface stores (following the variable would spare it).
- **A library's collection with a `spliterator()` of its own** is streamed by its iterator
  (`deviations.md`): asking it was +1.3 KB in the smallest Spring Worker, +7.7 in `spring-di`.
- **A bridge's cast is made in a dispatcher's arms only**: a call going straight to its one
  body and a lambda take a value of another class unchecked (`deviations.md`). A dispatcher
  made for the one body was 2.6 KB in a program putting into an `EnumMap` through `Map`.
- **A `ConcurrentSkipListMap`'s iterator reads the key above the one it gave**, where a
  JDK's follows a removed node's link (`deviations.md`): the tree would keep a removed
  node's successor, and the skip list reaches the tree only through public members.
- **A heap level and a comparison cost boxed `int`s and four calls**. `Heap.java`
  (`bench/` of the k95 artefacts) was 1.44 s on wasm, 1.74 to 1.93 s on the JVM, 0.49 s under
  a JDK (2026-11-29); `Comparable.compareTo` over an `Object[]` 36 ns on wasm, 20 on the JVM, 9
  under a JDK. 2026-12-03, by fuel (`HeapFuel.java`, 20,000 adds and polls): 146.4 -> 132.3 M
  since `child` of `PriorityQueue.down` is an exact local and a general vector is read by a
  raw subscript (`.kb/wasm-unboxed-locals.md`, "The exact flavour"). What a level still pays:
  the parameter `k` boxed (2 raw uses against 2 subscripts; with it exact 124.4 M, measured)
  and the `size` slot unboxed at every read; `order`, `Comparable%is`, the dispatcher and
  `%java-compare` a comparison. The JVM backend's 3.7 times is its own (`Cmp.java` there is
  2.3 to 3.2 times a JDK's): not looked at. Leads, each measured by fuel: a declared
  parameter a loop assigns as an exact local, or a count of uses that weighs a loop's (a
  subscript counted raw for every binding made an `ArrayList`'s iterator 7 % slower: `at` of
  `next()`, bound to a slot's box and read three times in a row; an assigned box counted as
  a boxed use undid a bound read raw in a loop); a general vector's element stored into a
  declared slot (`x = a[i]`) without the fused site that bails at once.

## The streams (each runs; `doc/*/java/deviations.md` states them)

- **`mapMulti` and a gatherer hold what they give for one element**: a `push` answers `true`
  in the middle of an element where a JDK's answers `false` (a gatherer looping until
  `false` does not return), a `peek` after `mapMulti` sees an element's outputs after the
  function returned. Stages that are pushed into would give a JDK's answers and are the
  library a second time (k12 rejected them for `iterator()` and a lazy `flatMap`); the same
  question as fusing a chain the lowering sees whole, below.
- A stream inside `flatMap` is not closed where a later stage throws (a `try` / `finally` in
  every operation that ends a stream puts the exception machinery, 47 KB of wasm, in every
  stream program); `iterator()` and `Stream.concat` take it an element at a time, where a
  JDK takes it whole.
- `parallel()` only sets a flag. Running a pipeline's source in halves on the common pool
  needs the stages to split, which a closure answering the next element does not; a JDK's
  parallel `sorted().skip(n).count()` runs its stages where a sequential one does not, the
  one line of the count grid that differs. `trySplit` answers `null` everywhere (a JDK's
  `Random.ints()`, `AbstractIntSpliterator` and `PriorityQueue`'s split).
- What is left of the collectors (2026-12-24; `coll/Nulls.java`: 2 of 201 lines,
  `coll/Coll4.java`: 4 of 69): `mapping`, `filtering` and `flatMapping` of a collector whose
  `characteristics()` is null refuse it where a JDK's hand the null on (the marks are an `int`);
  `joining` refuses a null where it is called and with no message (asked in its supplier: +10 B in
  rest-controller's Worker, a JDK's three messages more); `toUnmodifiableMap` refuses without a
  JDK's `keyMapper` .. (+160 B there). **`Map.merge` does not refuse a null function or a null
  value** where the key is absent (a JDK: `NullPointerException`; met through `toMap`, which
  asks itself now): a test in each `merge` of the library, not measured.
- `unordered()` of a source in no order is a new stream here and the stream itself under a
  JDK; the spliterator of `String.lines()` and `Files.lines` estimates `Long.MAX_VALUE`, a JDK's
  the characters left plus one; `IMMUTABLE` is not reported of `chars()`, `codePoints()` and a
  builder's stream of fewer than two (`marks/`: 3 of 1,927, 11 of 105 lines, and 50 of 3,000
  chains after a `limit(0)` or half a `concat`).

## What a program pays

- **A stage costs a closure call**: 33 ns an element on wasm and 16 to 40 on the JVM against
  0.4 to 6 under a JDK (`bench/` of the k12 artefacts: an `int[]` summed by a loop 16.0 ns on
  wasm, by `Arrays.stream(a).sum()` 56.0, with one `map` 88.5, three 156.4). The library's part
  is one `funcall`, a slot read and a cell a stage; the rest is what a `funcall` of a lambda
  costs on the two compiled backends (j70: 20,000,000 calls 1.35 s on wasm), and the plain
  loop's own 16 ns over an `int[]` there. Leads: where the wasm time of a closure call goes;
  stages fused where the lowering sees the whole chain.
- **An `int` field changed in place is 221 B of wasm** (k26: `origin.marks &= MASK` in a method
  that also calls one other; a boolean stored instead 97 B, and 108 B more in `_dispatch_1`);
  it is why a stream keeps its marks only where they are asked for. Where they go (`field/` of
  the k95 artefacts, 357 B over a constant store): a slot is an `eqref`, so the read unboxes
  both tiers (an i31 or a 32-bit struct, with a trap) and the store boxes with a range test and
  `_int_new`; a program printing the field takes `_print_i64` (158 B) for a value no longer
  known. Lead: a slot of a declared `int` held unboxed in the instance -- a backend
  representation, every class.
- **A second iterator class dispatches every walk** (k55): iterating a
  `ConcurrentLinkedQueue` is 63,954 -> 66,243 B of wasm since its iterator removes from the
  queue (`java.util.concurrent.Copied`), most of it the dispatchers of `hasNext` and `next`
  the program's loop takes once two iterator classes are made.
- **A library class's member types are read with the class**: `Collection` names `Stream`,
  so a program of one list reads 97 files of the library where it read 46 (1.89 -> 1.95 s on
  the interpreter). `JavaClasses.qualified` declares a class's members at once; members
  declared when first looked for would read only what a program names. k12 made the one
  visible effect go away (an intrinsic class counts in a dispatcher only where `held`), not
  the reading. Since k26 `Stream` names `Gatherer` and `Random` the three number streams;
  since k55 `List` names `SequencedCollection`.
- **A program that formats and makes a `BigInteger` pays 8.1 KB for the format of one**
  whatever it formats (184,122 -> 192,233 B): the arguments are an `Object[]`, so the
  lowering cannot see that none is such a number. A call whose arguments are written in
  place could be asked for their static types.
- **An iterator costs 16 -> 50 to 65 ns an element on wasm and 6 -> 16 ns on the JVM** against
  the counter over an adjustable vector it replaced; `add` 11 -> 46 ns on wasm. The same shapes
  written by hand in Lisp cost the same, so the cost is the backends' on structure slots and
  the `int` mask, not the library's. Measured again 2026-11-29 (`bench/Walk.java` of the k95
  artefacts): an `ArrayList`'s iterator 46 to 57 ns on wasm against 5 under a JDK, a for-each
  over an `Integer[]` 13 (19 before the fix of the heap bullet) against 3. `next()` reads four
  slots and writes two, each slot an `eqref` of the instance's slot array (the field bullet
  above).
- **A program adding to a list and reading it is 3.7 -> 25.6 KB of wasm**; one printing a list
  44 -> 57 KB, one over a `HashMap` 38 -> 58 KB. `%string`, `%equals` and `%hash` take any
  value, so they hold every arm (a double's text, the identity table) whatever the program
  stores. A type flow over what a program puts into its collections would drop them.
- **The halves of a surrogate pair joined where text is made cost 611 to 688 B of wasm** in
  every Java program that concatenates (k82: `_string_concat` +261, `_str_cat` +249,
  `_charvec_to_str` +101; a module of another language pays nothing): the seam's test and
  the pair's four bytes in each.
- **A line of Java source in the library is some 200 B of wasm**: what a class every program
  of a kind reaches may hold is small. **A slot of a class every program of a kind makes is
  some 275 B** (j98: one more field in `Throwable`), which is why `getStackTrace()` keeps
  nothing and the mark of UTF-16 is a swapped charset, not a flag of the reader, the writer
  and the `PrintStream`.
- **A program with an HTTP request and no time limit pays 2.3 KB for the time limits** (k05:
  470,546 -> 472,868 B as a component). What a time limit itself brings (17 KB) is only in a
  program that gives a builder one.
- **A `Character` test is 29 KB of wasm** (12,538 -> 42,124 B for a program counting letters)
  and 0.68 -> 0.99 s for 10,500,000 calls. A table of one test is some 5 KB (`.todo/269`'s
  sketch, the Scheme front end's `SchemeCharacters`); `.todo/269` done on the host would make
  `isLetter` and `isDigit` the host's again.
- **A program that parses an int pays 1.5 KB for Unicode's digits** (k71: `SzParse` 58,309 ->
  59,847; YAVI's examples 1.8 KB): a quoted list of 75 zeros (670 B) and its scan (590 B, most
  of it generic arithmetic). Leads: the scan with the integer operations its declared types
  prove; the list only where a program reads text it did not write.
- **A program that throws or catches at all is ~47 KB of wasm** since j88; what is left is the
  pipeline's print seam, `.todo/k17`'s lead.
- **A `BufferedReader` over `System.in` is 0.17 s over `IO.readln` in 200,000 lines on wasm**
  (1.06 against 0.89 s): the rest is the reader's own test and the `indexOf` of a `\r`.
- **Regions and the two flags cost a program with a pattern 6 to 7 KB of wasm** (416,483 ->
  423,744 B); where they are was not found.
- **A program that formats is 122 KB of wasm** (one `String.format("%d items", n)`: 154,336
  -> 122,295 B on 2026-12-03, with `%.2f` beside it 131,798; 122,535 since `%c`'s code point
  is refused, 2026-12-06; `sizes/` of the k95 artefacts): the flags' scans and a double's
  digits went. A program of a control computed where it runs pays 4.6 KB for the check of a
  control (`%java-format-checked-one` 2.3 KB, `-steps` 1.2 KB): what is left is the exceptions' run time
  (`.todo/k17`), `%string` with every arm (`%java-float-string`, 5.6 KB, for an argument
  that may be a `Double`), `%java-format-to` (5.3 KB) and the printer.
- **A scan written in line is 0.5 to 2.2 KB of wasm a call site** (`position` 474 B, `find`
  558, `parse-integer` 2,186, a `position` 2.8 KB of JVM class; `sizes/scans.lisp`):
  `.todo/n77`. `java.lisp` keeps five (`indexOf` of a character and its kin, where a
  call would allocate or lose the bound).
- **A stream adds 4 to 30 KB of wasm** (k12, `sizes/`; after k26: 61,792, 143,986, 168,271 and
  61,493 B for the four size programs; a stage of `flatMap` 1.1 KB more).

## The members met and left

- **The half of a surrogate pair a program is not told to hold** (`deviations.md`;
  `half/Half.java`): one cast from a computed number (`(char) n`: in every other program), one
  only appended to a builder, one a dependency makes is its three bytes in `getBytes`, and on
  wasm on the standard output. Asking every program is a scan of each write (+1,275 B default,
  +493 `size`). A string read back to front by `charAt` gives code points.
- **Type arguments not found** (`infer/`, 3 of 205 lines): a `List<Object>` wanted of
  `filtering`, `mapping` or `partitioningBy` over `toList()` (`toList()` learns the `Object` only
  through the outer collector's `R`).
- **`getNumericValue` of a number that is no digit** (`'Ⅷ'`, `'²'`, `'½'`) is -1 where a JDK
  answers 8, 2 and -2: 1,159 code points in some 520 runs (`NumericValues.java` of the k71
  probes), 4 KB as text, which would be in every program calling `getNumericValue` -- and
  programs call it for ASCII digits. A form of the table a program pays for only where it
  can meet such a character is the lead; the digits' list costs 1.5 KB (k71).
- **`"ß".toUpperCase()` is `ß`**; a JDK answers `SS` (the host's upcase is one character to
  one). Measured 2026-12-03 (`members/Cases.java`): a JDK 25 maps 102 code points to several
  characters in upper case and one (`İ`) in lower case, and a final sigma by the cased
  letters around it -- a table of some 0.8 KB and its scan in every program calling
  `toUpperCase`, and for the sigma the cased and case-ignorable properties. A form not
  measured: only where the program's own source calls it (`cased` tells a library's call
  already, `Context.inLibrary()`), so that no Spring Worker whose own source does not
  upper-case pays. What is left of `java.time` is `.todo/k92` .. `k94`.
- **`java.util.regex`**: `\N{name}` (no name table is shipped) and a class under
  `CANON_EQ`. Two differences from JDK 25 the random searches found, and where a text's
  `replaceAll` leaves a matcher (`.kb/regex-engine.md`, "Deviations").
- **A locale that is not English** needs the number symbols of its language; `Locale` has no
  constructor. Once it has such locales, `ResourceBundle.Control.getCandidateLocales` needs
  the candidates of a script and a variant and the Norwegian and Chinese cases its
  documentation states (k75 wrote `Control` for the locales `Locale` has).
- **`System.in` on wasm** reads a bulk read to the line's end because `listen` of the standard
  input traps there (wasmtime 49). A `listen` the wasm backends answer (WASI `poll_oneoff` on
  preview 1, a pollable on the component) would make the two variants of `%java-input-more`
  one.
- **Members met and left refused** (each refused by name; add where one is met): the charsets'
  `aliases()`, `UTF-32` and the other names a JDK has; `Random.nextGaussian(mean, stddev)` and
  `nextExponential`, whose numbers of a seed a JDK draws by an algorithm of its own (k47's
  `Rand.java`; `ThreadLocalRandom`, of no seed, has them). **What else the library's classes
  lack** (`idiom/missing.py` lists a class's from `jdk-members.txt`, 2026-12-24), the likeliest met
  first: `Collections.checkedList` and its kin; `ExecutorCompletionService`,
  `Executors.newWorkStealingPool`, `ConcurrentHashMap`'s bulk operations, the plain, opaque,
  acquire and release forms of the atomics; `String.transform` (a member of an intrinsic class
  with a type parameter of its own: the builder of such classes has none) and
  `splitWithDelimiters`, a builder's `codePointCount` and `offsetByCodePoints` (what the run
  time raises as an `IndexOutOfBoundsException` no `catch` of that class takes: the classes it
  converts are `JavaLowering.RAISED`), `Math.powExact`,
  `Integer.parseUnsignedInt(CharSequence, int, int, int)` and `Long`'s, `new Float(double)`,
  `Character.getName`, `System.getLogger`; `Date.parse`, `Locale.getDisplayName` and its kin,
  `Currency.getSymbol`; `Class.getPermittedSubclasses`; `SplittableRandom` and
  `RandomGenerator`, `StreamTokenizer`, `PipedInputStream`, `ScopedValue`, `ObjectOutputStream`
  (`java.text`'s: `.todo/k87`). A member added costs a program that asks a class of its members
  where it runs: the 200 of 2026-12-24 +352 B (raw) in hello-mvcfn's Worker, +731 in
  rest-controller's, +3,776 in `spring-di` at `size`, half of it an arms' table `WasmTabledArms`
  now takes; the 30 of the third round +100 B in rest-controller's (elements +21, data +78).
  **A member a library calls costs what its statement reaches**: the parses of a part of a
  sequence, which Spring's `DataSize`, `HttpRange` and `WhatWgUrlParser` call (they threw
  `NoSuchMethodError` where they ran), are +2.4 KB raw in rest-controller's Worker and +1.0 in
  hello-mvcfn-spring's (2026-12-24). What the libraries of a Worker still call and lack is the
  list to add from: `--warnings-file` names each. rest-controller's 135 statements, the classes
  nobody has aside (`JarFile`, `HttpURLConnection`, `TypeNotPresentException`, `IDN`,
  `InitialContext`, `URLClassLoader`, SAX, `SimpleDateFormat` ..): `new URI` of three and of
  five parts (three statements), `new URL(URL, String)` (two), `Charset.compareTo` and
  `availableCharsets`, `URLConnection.setRequestProperty`, `new Thread(ThreadGroup, Runnable,
  String)`, `Module.isExported`, `GregorianCalendar.from`, `FileSystems.newFileSystem`.
  Trap: a member of an intrinsic class typed by a class of the library's source is read with
  every program (`parseInt` of a part takes an `Object`, as `String`'s members take a sequence).
- **The calendar** (`deviations.md`, `calendar/`): `isSet` and `clear(int)` after `getTime()`,
  which computes every field here and the instant alone under a JDK (50 of 720 lines; a mark of
  it is a slot of every calendar); `YEAR` or `MONTH` cleared with `DAY_OF_MONTH` (4 of 720);
  `getActualMaximum` of `YEAR`, of the weeks before the year 1 and of `WEEK_OF_MONTH` in 1582, for
  which no rule was found; `setLenient(false)`, the names, week years, `setGregorianChange`.
- **The streams a program sets** (`deviations.md`, `defaults/`): what `main` leaves uncaught goes to
  the host's standard error whatever `System.setErr` was given; `println`, `printf` and `append` of
  a `PrintStream` do not call its overridable `print`, and a stack trace is one `println`.
- **`Class.toGenericString()` leaves out `sealed` and `non-sealed`** (`deviations.md`): written,
  they were +705 to +788 B in the Spring programs, whose libraries reach the member
  (2026-12-24); a form only the program's own call pays for is the lead.
- **What a format writes otherwise than a JDK** (`deviations.md`; `fmt/Lit.java`): a
  `MissingFormatArgumentException` names its specifier as the control writes it, where a JDK
  writes the flags in its order, the index after them and a `T`'s letter in capitals (from
  `%java-format-to`, +560 B in every program that formats, measured 2026-12-06; the check of a
  control spells a `MissingFormatWidthException` so, `%java-format-spelled`); an
  `IllegalFormatConversionException` names an object of a class of the program, an array and
  a lambda `an object` (`%java-structure-name` from `%java-class-name-or`: +580 B) and its
  `getArgumentClass()` is null; a `printf` or a `format` of a `PrintStream` or a
  `PrintWriter` refused at an argument has written nothing, where a JDK's has written the
  text before it (`printf` makes the whole text, then writes it: writing each piece is
  `%java-format-to` with an appender, every print of a format changed). A lead for the first
  two: a form the program pays for only where a control can miss an argument (a constant
  control with a computed argument array) or an argument can be of the program's class.
- **What a compiler reports and this does not**, met by k26: `==` of two parameterized types
  neither of which converts to the other (`BinaryOperator<StringBuilder>` against
  `BinaryOperator<Object>`: javac's `incomparable types`) is lowered.
- **What the HTTP client still lacks** (`.kb/java-frontend.md`, "java.net.http"): a body as it
  arrives (`BodyHandlers.ofInputStream()` reads a body already in; `ofLines`,
  `ofByteArrayConsumer`, a program's own `BodySubscriber` / `BodyPublisher`, which need `Flow`
  and `ByteBuffer`); the methods fetch does not send (`TRACE`, a method in lowercase); the
  `--no-wasi --host-fetch` reactor, which no test runs a Java program on; `java.net.URI`'s
  constructors of several parts, `normalize`, `relativize`, `toASCIIString`, the syntax of an
  address in brackets, and `hashCode`'s number; a time limit in a component that serves, on a
  reactor and in the playground (`.todo/148`); a `sendAsync` whose time limit passes has no
  corpus line. The corpus is `java-http-spec.yaml` (`FetchSpecE2eTest#javaHttpClient`).
