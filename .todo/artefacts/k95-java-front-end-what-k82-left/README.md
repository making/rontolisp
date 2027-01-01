# k95 artefacts

Programs written here; run 2026-11-29 under wasmtime 51.0.0, the JVM backend and JDK 25.0.5.1
(`javac -d jdk X.java && java -cp jdk X`). "before" is the tree at `a77a9eea9`, "after" with
`WasmIntFusionCompiler.readsBoxedElements` and `DeclaredIntegerTypes.usedRaw`. Fuel is the
least `wasmtime run -W fuel=N` that completes, to 1%.

## bench/

| Program | before | after | JVM backend | JDK |
|---|---|---|---|---|
| `Heap.java` (1,000,000 adds and polls) | 1,617-1,645 ms | 1,434-1,447 ms | 1,742-1,929 ms | 487-529 ms |
| `HeapFuel.java` (20,000) | 154,281,981 fuel | 146,471,434 fuel | | |
| `Cmp.java`, `Integer.compareTo` over `Integer[]` | 101-104 ns | 20 ns | 18-20 ns | 6 ns |
| `Cmp.java`, `Comparable.compareTo` over `Object[]` | 133 ns | 36 ns | 20-21 ns | 9 ns |
| `Cmp2.java`, `int x = a[i - 1]` then `Integer.compare` | 104 ns | 21 ns | | |
| `Walk.java`, for-each over `Integer[]` | 19 ns | 12-13 ns | | 3 ns |
| `Walk.java`, `ArrayList` iterator | 51-53 ns | 46-57 ns | | 5 ns |

`Heap.wasm` 65,696 -> 65,089 B, `Walk.wasm` 60,525 -> 60,162 B, `examples/java/shop`
321,439 -> 319,385 B. Lisp benchmarks (`bench-report/programs/`): `fib`, `hash`, `list`
byte-identical; `sort` -70 B, `string` -120 B, `matmul` -4 B, `sieve` -2 B, their fuel the
same to 1%.

## field/

`F0.java` (no store) 2,521 B, `F3.java` (`marks = 3`) 2,555 B, `F1.java` (`marks &= ~4`)
2,912 -> 2,883 B of wasm.

## members/ (2026-12-03, JDK 25.0.5.1)

Probes written here, each with what a JDK printed (`java X.java > X.jdk.txt`); every rule the
library took from them is a line of `java-spec.yaml`, which the JDK leg asks again.

| Probe | What it asks | What the library took from it |
|---|---|---|
| `Div.java` | `Duration.dividedBy(long)` and `dividedBy(Duration)`: a grid of 15 durations by 14 numbers and by each other, then 400,000 seeded draws against a candidate rule | The rule: the nanoseconds as one integer divided toward zero (0 of 435 grid lines and 0 of 400,000 draws differ); by one, the duration itself; the words `Cannot divide by zero`, `Exceeds capacity of Duration: ` and the quotient, `Division by zero`, `Division undefined` (0 by 0), `Overflow`, a null `divisor` |
| `Rel.java`, `RelFlags.java` | The flag `<` of a format specifier: which argument it takes after each kind of specifier, beside an index, after `%n` and `%%`, with no arguments, across two calls of a `Formatter`; the text a `MissingFormatArgumentException` names | The argument the specifier before took, whatever index is written beside the flag (`%1$<s` is `%<s`); the specifiers with no index count on apart; `%n` and `%%` take none and change nothing; nothing before it is `Format specifier '%<s'`. Not taken: the flags in a JDK's order in that text (`- # + space 0 , ( <`, an index after them), `<` on `%n` and `%%` refused |
| `Use.java`, `Use2.java`, `Use3.java` | `Matcher.usePattern`: what is kept (the position, one further after an empty match; the region and its bounds; `hitEnd`, `requireEnd`; the append position; `hasMatch`, `start()`, `end()`) and what is lost (every group, `group()` and `start(0)` included); a null pattern. `namedGroups()` of a pattern, a matcher and a match result: a new map nothing changes at each call, the empty one `Map.of()`'s; the defaults of `MatchResult` over a program's own `namedGroups()`; which refusal a snapshot with no match gives a missing name (the name's) | All of it, but: `toMatchResult()` after `usePattern` (a JDK throws `StringIndexOutOfBoundsException`), the one empty map, a null asked of the map |
| `After.java` | Where `replaceAll` and `replaceFirst` leave a matcher | Nothing: the text variants leave it reset, a JDK's where the last search ended (`deviations.md`); after a search past the end that followed an empty match a JDK's `hasMatch()` is `true` |
| `Empty.java` | `Collections.EMPTY_LIST`, `EMPTY_SET`, `EMPTY_MAP` | The objects `emptyList()`, `emptySet()` and `emptyMap()` answer |
| `Cases.java` | `String.toUpperCase` and `toLowerCase` against `Character`'s, every code point; a sigma at a word's end | Nothing (measured for the todo): 102 code points to several characters in upper case, one in lower case, a final sigma by the cased letters around it |

## sizes/ (2026-12-03, wasmtime 51.0.0, JDK 25.0.5.1)

"before" is the tree at `6029e9460`, "after" this work; wasm (Preview 1) / component / JVM
class, B.

| Program | before | after |
|---|---|---|
| `SzFormatD.java`, `String.format("%d items", n)` | 154,336 / 156,521 / 171,507 | 122,295 / 124,496 / 128,874 |
| `SzPrintf.java`, `printf("%s has %d%n", ..)` | 154,484 / 156,648 / 171,753 | 122,429 / 124,619 / 129,120 |
| `SzFormat.java`, `%d` and `%.2f` | 154,352 / 156,537 / 171,524 | 131,798 / 133,980 / 136,991 |
| `SzFormatE.java`, `%e` and `%10.3f` | 154,402 / 156,587 / 171,644 | 131,848 / 134,030 / 137,111 |
| `SzDouble.java`, a double concatenated | 23,336 / 25,502 / 33,647 | 22,622 / 24,789 / 32,929 |

Functions of `SzFormatD.wasm` (`-Drontolisp.wasm.debug-func-sizes`): `%java-format-to` 9,549
-> 5,319 B, `%java-format-one` 6,098 -> 2,021, `%java-format-sign` 2,386 -> 137,
`%java-double-string` 1,275 -> 205, `%java-find-char` 367 more; a double's digits
(`%java-fixed-digits-scaled` 8,047, `%java-scientific-digits` 5,889 and what they call)
gone. `scans.lisp` and `calls.lisp` hold one sequence function a defun: `position`
474 B, with `:start` 359, `find` 558, `parse-integer` 2,175 and 2,186; `count` 220,
`remove` 161, `member`, `search`, `string=` and `reverse` 74 to 83 (`.todo/n77`).
`SzDoubles.java` prints fourteen doubles and floats: a JDK's lines on the four backends.
`FmtSpeed.java` on the interpreter (load 70, three runs in turn): 20,000 formats of four
specifiers 6.9 to 8.0 s before, 6.0 to 6.5 s after; of two doubles 6.6 to 9.0 -> 5.0 to
5.5 s; 100,000 doubles' texts 2.4 to 3.3 -> 1.8 to 2.3 s.

## fuel/ (2026-12-03, wasmtime 51.0.0)

`fuel.sh` finds the least `wasmtime run -W fuel=N` that completes, to 0.1 %. "before" is
this work with the wasm backend's four classes of `6029e9460`.

| Program | before | after |
|---|---|---|
| `bench/HeapFuel.java` (20,000 adds and polls) | 146.4 M, 65,814 B | 132.3 M, 65,732 B |
| `sift.lisp` (ten heap sorts of 2,000) | 79.4 M, 12,476 B | 70.8 M, 12,447 B |
| `boxed.lisp` (3,000 walks of a list of 1,000 into a declared slot) | 110.0 M | 92.0 M |
| `GetFuel.java` (`list.get(i) + map.get(i)`, string compares) | 217.8 M, 106,369 B | 206.5 M, 106,186 B |
| `B64.java` (300 rounds of Base64 both ways) | 258.3 M, 104,403 B | 256.0 M, 104,351 B |
| `WalkFuel.java` (an `ArrayList`'s iterator, 400,000 elements) | 101.4 M, 58,194 B | the same bytes |

The start-up is 16.8 M. `bench/Heap.java` at load 90, in turn: 3.82 to 4.00 s -> 3.12 to
3.34 s. Variants measured and not kept (`.kb/wasm-unboxed-locals.md`, "The exact
flavour"): every declared binding and parameter with its subscripts raw uses, `HeapFuel`
124.4 M and `WalkFuel` 108.6 M; that with an assigned box a boxed use, 124.4 M and 101.4 M
but `B64` 258.5 M; every declared would-be dual local exact, `B64` 259.3 M.

## fmt/ (2026-12-06, JDK 25.0.5.1, wasmtime 51.0.0)

Probes written here, each with what a JDK printed; the rules are lines of `java-spec.yaml`
(`a-formatter-writes-to-an-appendable-and-a-format-has-every-conversion`) and
`JavaLoweringTest#aConstantControlIsRefusedWhereAJdkRefusesIt`, which ask a JDK again.

| Probe | What it asks | What the library took from it |
|---|---|---|
| `Edge.java`, `Edge2.java`, `Edge3.java` | A control's syntax at its edges through a `Formatter` of a `StringBuilder`: what is appended before a refusal; an index, a width, a precision past an int; an index on `%%` and `%n`; a date's letter; the order of each refusal of one specifier | The control is read whole before anything is written; a text after `%` that is no specifier names its first character; index (0, past an int), a flag twice, width past an int, precision past an int (each `-2147483648`), the conversion, then its steps; `%Tq` names `'tq'`; `MissingFormatWidthException` spells a `T`'s letter in capitals, the index after the flags, no index of `%%` |
| `Grid.java` | Every conversion under every set of flags (both orders), index none, `1$`, `0$`, width and precision, through a computed control: counts and a hash per conversion (a missing argument's words left out) | The four backends' lines equal a JDK's |
| `IntFlags.java` | `%o`, `%x`, `%X`, `%d` with every set of flags of `int`, `long`, `byte`, `short`, a `BigInteger`, a string, a double, null | `+`, a space and `(` refused of a number of a fixed width where the argument is read, taken of a `BigInteger`; `%#0Nx`'s zeros after `0x` |
| `CharArg.java` | `%c` of bytes, shorts, ints, chars | A byte and a short sign-extended; a code point that is none `IllegalFormatCodePointException: Code point = 0x` and 32 bits. Not taken: a width counts UTF-16 units |
| `Exc.java` | The public members of the exceptions the parse raises | Their constructors, getters and messages; `IllegalFormatArgumentIndexException` is no public class |
| `Lit.java` | The same through constant controls | All of it but three texts left (`deviations.md`): a missing argument's specifier as written, a program's class named `an object`, nothing printed by a `printf` refused at an argument |
| `Te.java` | `translateEscapes` of what is no escape | A character outside the first plane named by its high surrogate |
| `members/Types.java` | The boxes' `TYPE`, `Locale`'s extension keys | All of it |

## sizes/ (2026-12-06)

"before" is `21ce245ac`, "after" this work; wasm (Preview 1) / component / JVM class, B.

| Program | before | after |
|---|---|---|
| `SzHello.java`, `SzDouble.java` | 21,838, 22,602 | the same bytes |
| `SzCatch.java` (catches `IllegalArgumentException`, formats nothing) | 56,848 / 59,287 / 89,401 | 55,327 / 57,715 / 85,987 |
| `SzFormatD.java` | 121,891 / 124,277 / 125,322 | 122,535 / 124,927 / 125,883 |
| `SzFormatC.java` (`%c %08X`) | 122,090 / 124,467 / 125,481 | 122,752 / 125,117 / 126,042 |
| `SzComputed.java` (a computed control) | 150,394 / 152,719 / 161,004 | 154,977 / 157,281 / 169,865 |
| `SzCatchFormat.java` (catches and formats) | 152,653 / 155,105 / 182,039 | 153,459 / 155,787 / 182,851 |

Measured and not kept: a missing argument spelled as a JDK spells it from `%java-format-to`,
+560 B in every program that formats; a program's class named in a mismatch, +580 B; the
check with undeclared integers, 6.4 KB in `SzComputed` (4.6 KB declared); the getters'
fields and a parse in `raised`, +2.1 KB in `SzCatchFormat` (+0.8 KB reading the message).

## sort/, tree/, imm/ (2026-12-23, JDK 25.0.5.1)

Programs written here. `sort/`: `Cand.java` is the sort of Tim Peters' `listsort.txt`, each thing the
text leaves open a setting; `SortSeq.java` .. `SortSeq4.java` sort seeded arrays of nine shapes by it
and by a JDK and compare the comparator's calls.

| Probe | What it asks | What the library took from it |
|---|---|---|
| `SortSeq.java`, `SortSeq2.java` | The settings: the count below which one run is made by insertion, the elements in a row that start the galloping, what leaving it adds, the invariant asked of the fourth run | 32, 7, 2, asked: 0 of 9,000 rounds differ (at 16: 891, 64: 874; 6: 949, 8: 894; 1: 3,092, 3: 3,090; not asked: 8) |
| `SortSeq3.java`, `SortSeq4.java` | The natural order, a part of an array, `List.sort`, `Collections.sort`, `Stream.sorted`; comparators that contradict themselves; one that throws | The same calls; `IllegalArgumentException: Comparison method violates its general contract!` where a merge uses up the run it took out; the same array left |
| `Sorting.java`, `SortLib.java` | That sort in the library's Java: the same calls as a JDK's, 12.3 to 15.3 KB of wasm (default), 4.9 to 6.8 (`size`) in every sorting program | All of it (`rontolisp.internal.Sorting`, the same text) where the program can tell the pairs, its part below 32 elements (`Arrays.merge`) elsewhere |
| `told.py` | A program for each way a comparator tells what it is asked, and two whose comparators do not (2026-12-24) | Each prints a JDK's line; the two are the bytes they were |
| `TreeSeq.java` | 440 seeded rounds of every member of a map and a set, the comparator's calls hashed | The red-black tree: 0 rounds differ |
| `TreeViews.java` | The same of views | 57 of 2,351 lines differed (a range's cached size), none since `TreeMap.Counted` (2026-12-24) |
| `Imm.java`, `ImmSet.java`, `OneEntry.java` | Every member of the lists, sets and maps nothing changes, with a null, a change that changes nothing, an iterator before `next()` | `Set.of` and `Map.of` refuse a null asked for, but for the entries of a map of none or many; an iterator's `remove()` and `set` before `next()`; one object for `List.of()`, `Set.of()`, `Map.of()` |

wasm (Preview 1), default / `size`, B, before (`09ec775fa`) and after:

| Program | before | after |
|---|---|---|
| `SzHello.java`, `SzHashMap.java`, `SzListGet.java`, `SzListOf.java` | 1,426 / 1,214 .. 104,097 / 71,564 | the same bytes |
| `SzSortCmp.java` (`Arrays.sort` by a comparator) | 57,214 / 39,566 | 58,598 / 39,826 |
| `SzStreamSort.java` | 115,716 / 75,842 | 117,100 / 76,130 |
| `SzTree.java` | 94,609 / 66,666 | 94,541 / 66,816 |
| `SzTreeSet.java` | 103,060 / 71,454 | 101,810 / 71,062 |
| `SzAsList.java` (`Arrays.asList` sorted) | 107,592 / 72,442 | 109,377 / 72,916 |
| `SzRemove.java` (an iterator's `remove()`) | 100,607 / 69,308 | 100,798 / 69,378 |
| `SzSetOf.java` | 107,683 / 72,730 | 107,771 / 72,750 |
| `SzMapOf.java` | 117,527 / 76,778 | 117,860 / 76,814 |
| `SzListEmpty.java` (`List.of()`) | 42,599 / 32,694 | 42,717 / 32,760 |
| `SzMapEmpty.java` (`Map.of()`) | 125,559 / 79,321 | 105,870 / 72,337 |

The 95 programs of the examples (Java, Clojure, components; default and `size`): 44 the same bytes, 30
smaller (`c-component-spring-di` -5,996, `j-spring-di` -5,744, `j-shiori` -3,563), 21 larger: `j-httpbin`
+1,723, `j-shop` +1,386, `j-mvcfn` +1,323 (a sort by the published comparisons; +203 to +370 at `size`),
`j-mustache` +336, the Spring components +293 and +303, `j-reflection` +206, `j-yavi-booking` +110, the
others +15 to +92 (`Set.of` refusing a null).

## infer/, coll/ (2026-12-23, JDK 25.0.5.1)

Programs written here. `infer/`: each line of a `bodies` file is the body of `main` in a template at the
line `A` (`Grp2.java` for `bodies6.txt`, `Grp1.java` for the others), run under a JDK and here.

205 lines, 97 the same as a JDK before and 192 after. Of the 13 left javac refuses 9 (a few run here) and
this front end 4: `() -> { return new TreeSet<>(comparing(s -> ..)); }`, and a `List<Object>` wanted of
`filtering`, `mapping` or `partitioningBy` over `toList()`.

`coll/`: `OwnColl.java` says in what order a stream and each collector ask a program's own collector for
its members, and which it applies: 32 of 130 lines differ, the order alone. `Nulls.java` has each member
answer `null`: 14 of 201 differ (`teeing`, `collectingAndThen` refuse at once under a JDK), 88 before.
wasm (Preview 1), default / `size`, B:

| Program | before | after |
|---|---|---|
| `SzColl.java` (`groupingBy`, `mapping`, `toSet`) | 133,645 / 83,169 | the same bytes |
| `SzCollOf.java` (`Collector.of` with a finisher) | 113,300 / 75,848 | 113,318 / 75,863 |
| `SzOwnColl.java` (a collector class) | 116,368 / 77,446 | 119,568 / 78,753 |

## half/ (2026-12-24, JDK 25.0.5.1)

`Half.java` prints the halves of a surrogate pair in 24 ways (one by one, as boxes, through `split`, around
an empty print, a flush, a line's end, `printf`, `append`, bytes, the standard error); on wasm 19 of its
lines differed from a JDK's and one does (a string read back to front by `charAt`, whose elements are code
points here). wasm (Preview 1), default / `size`, B: `SzPutChars.java` 24,080 / 19,504 -> 25,355 / 19,997,
`SzPrintLine.java` 21,525 / 19,148 before and after.

## idiom/ (2026-12-24, JDK 25.0.5.1)

Programs written here. `Idm1.java` with the 42 lines of `bodies10.txt` and `Idm2.java` with the 20 of
`bodies11.txt` (templates as in `infer/`) are everyday idioms: every line prints what a JDK prints. Before,
an enum whose constants' bodies alone implement an interface's method was refused (it is in `Idm1.java`, so
all 42), `BinaryOperator.maxBy` and `Collections.disjoint` were missing. The probes the rest was read off:

| Probe | What it asks |
|---|---|
| `EnumFlags.java`, `EnumBits.java` | The modifiers of an enum and of its constants' classes, by where the enum is written and what it leaves to them |
| `LocalBits.java`, `SealedText.java` | A local enum's and a local record's `static`; `isSealed()` of an enum; `sealed` and `non-sealed` in `Class.toGenericString()`, which the library leaves out (written, they were +705 to +788 B in the Spring programs, whose libraries reach it) |
| `EnumLabels.java` | An enum's constant named in full in a switch over a type above the enum; that a label initializes no enum. Its last line stops here: `getClass()` of a lambda |
| `Met.java` | `minBy` and `maxBy` of equal elements; which of its two collections `disjoint` asks; `copy`; `Arrays` searched, filled, compared in a range (`mismatch`, `compare` and `equals` of a range are not in the library) |

`missing.py` and `Jrt.java` list the methods and the classes of a JDK the library has not.

Of the 95 example programs 90 compile to the same bytes. The others hold Spring, whose libraries ask classes
for their modifiers and `isSealed()`, raw / `gzip -9`, B: rest-controller's Worker 1,763,151 / 887,939 ->
1,763,466 / 887,934, `spring-di` 3,437,960 / 1,010,006 -> 3,438,017 / 1,010,025 (default) and 1,476,292 / 707,578 ->
1,475,199 / 706,170 (`size`), its component 3,450,108 / 1,015,503 -> 3,450,165 / 1,015,538. The Boot Worker
(`spring-boot-webmvc`) is 3,897,518 / 2,020,190 with all of the above from `infer/` on, 3,897,431 / 2,020,763
before.

## marks/ (2026-12-24, JDK 25.0.5.1)

What the spliterator of a stream reports: programs written here, run under a JDK and on the four backends.

| Probe | What it asks | Lines that differ, before -> after |
|---|---|---|
| `Marks.java` | 44 sources by 43 stages and chains of stages, 35 streams of numbers | 1,365 -> 3 of 1,927 |
| `Chains.java` | 3,000 seeded chains over 36 sources, walked: what is reported before, while and after the elements are taken, and in which order the stages see them | 2,484 -> 50 of 3,000 |
| `Prims.java` | Streams of numbers of no element and of more than a `long` counts; which hash codes `distinct()` of a set's stream asks | -> 0 of 39 |
| `Rest.java` | The streams of `String`, `Pattern`, `Matcher`, `Scanner`, `BufferedReader`, `BitSet`, `Files`, the concurrent and the weak collections | -> 11 of 105 |

The rules were read off `Marks.jdk.txt`: a model of eight stages over the marks of the source gave all of its
1,892 lines of objects. `SzSplitAsked.java`, the one program that pays: 87,234 / 33,163 -> 91,595 / 34,480 B of
wasm (default, raw / `gzip -9`), 62,651 / 30,063 -> 64,769 / 31,092 (`size`).

## defaults/, members/, calendar/ (2026-12-24, JDK 25.0.5.1)

The members the library lacked: programs written here, each line run under a JDK (`*.jdk.txt`) and on the four
backends.

| Probe | What it asks | Lines that differ |
|---|---|---|
| `defaults/Loc.java` | What reads the locale `Locale.setDefault` gives, for both categories | 0 of 103 |
| `defaults/Tz2.java` | What reads the zone `TimeZone.setDefault` gives; `toZoneId` | 0 of 161; on wasm the lines of the host's own zone, which `wasmtime` names only with `--env TZ` |
| `defaults/Out4.java` | `System.setOut`, `setErr`, `setIn` | 0 of 20 |
| `defaults/Out2.java`, `Out3.java` | Which members of a `PrintStream` `IO`, `println`, `printf` and a stack trace call; when `IO.readln` makes its reader | read off for the design; `println`, `printf` and `append` call no other member here |
| `members/Arr2.java` | `mismatch`, `compare`, `compareUnsigned`, `equals` of ranges and by a comparator, `sort`, `copyOf`, `copyOfRange`, `fill`, `binarySearch` of every array, `parallelSort`, `parallelPrefix`, `parallelSetAll`; which elements a comparator is asked about | 0 of 166 |
| `members/Boxes.java` | `decode`, `valueOf(String, int)`, `compareUnsigned`, `toUnsignedLong`; `new String` of a builder | 0 of 395 |
| `members/Tlr2.java` | `ThreadLocalRandom`; `Runtime`'s memory | 0 of 28 |
| `members/Stat.java` | That the statistics' texts and a writer's `printf` are of the default locale | the locales past the five are refused |
| `calendar/Cal5.java` | The limits by the 49 week pairs, the constructors of fields, the actual limits of 21 dates, `clear(DAY_OF_MONTH)` | 0 of 287 |
| `calendar/Cal6.java` | The constructors' hours, what `getActualMaximum` leaves pending, `clear(int)` of one and of two fields | 4 of 720: `YEAR` or `MONTH` cleared with `DAY_OF_MONTH` |
| `calendar/Cal4.java` | `isSet` and `clear(int)` after `getTime()`, which computes the instant alone under a JDK | 50 of 720 |
| `calendar/Old.java` | `java.util.Date`'s and `java.sql`'s members of the fields, in five zones | 0 of 849 |
| `null/Nul.java` | A null text given to `String`, `StringBuilder` and the parsing members | 14 of 47 (`String.concat` answers since 2026-12-24) |
| `null/Order.java` | A null text beside a bad index | a JDK's answers alone |

`null/refused.py JavaIntrinsics.java java.lisp` patches the two files so that every such member but
`StringBuilder.replace` refuses a null: measured, not applied.

## The third round (2026-12-24, JDK 25.0.5.1)

Programs written here, each line run under a JDK and on the four backends.

| Probe | What it asks | Lines that differ, before -> after |
|---|---|---|
| `sort/held.py` | Seven programs whose comparator is made of a counting function held in a variable, a field, a parameter, what a method answers, a method reference, and over a `TreeMap`; two whose functions do not tell | 7 of 7 programs -> none; the two the bytes they were |
| `coll/OwnColl.java` | In which order a collector asks one of the program's own for its members | 44 of 130 -> 2 (the order a `HashSet` of marks prints in, which a JDK changes by the run) |
| `coll/Coll2.java` | The same with one member answering null: what a JDK asked for before it refused, the half `partitioningBy` makes and finishes first, `teeing`'s words | -> 0 of 150 but a JDK's words of which expression was null and a collector's `toString` |
| `coll/Coll3.java`, `coll/Coll4.java` | A null in each function's place of each member of `Collectors`: made, used on no element, used on two | 45 of 69 -> 4 (`joining` refuses where it is called; its three messages) |
| `coll/Nulls.java` | A null for one member of a collector of the program's own | 14 of 201 -> 2 (`mapping` of a collector whose marks are null) |
| `null/Nul.java`, `null/Order.java`, `null/Rep.java` | A null text at each member, beside a bad index, in `StringBuilder.replace` | 14 of 47 -> 0; -> 0 of 108; -> 0 of 21 but a JDK's words |
| `members/Cmp.java` | `CharSequence.compare`: its numbers, what it asks a sequence of the program's own, a null | 1 of 12: a text of a character outside the first plane counts code points |
| `members/Mem2.java` | The boxes' constructors, the checks of long indices, `Map.Entry.copyOf`, `Vector.setSize` and `copyInto`, a UUID's fields of time, `TimeUnit` and a `Duration` | 2 of 85: a vector's capacity in a refusal's words, an array store unchecked (`deviations.md`) |
| `members/Mem3.java`, `members/Mem4.java` | A reader's lines, the parses of a part of a sequence and their refusals, `compress` and `expand`, `asLifoQueue` | 0 of 53, 0 of 20 |
| `members/Cp.java` | A builder's `codePointAt`, `codePointBefore`, `codePointCount`, `offsetByCodePoints` | the first two as a JDK's; the other two are not in the library |

rest-controller's Worker (`--optimize=closed`), raw / `gzip -9`, B, on the tree before the round's two
merges (`73356ac3b`): 1,461,053 / 822,831; with the comparators, the collectors and the first thirty
members 1,461,153 / 822,870 (elements +21, data +78: the members' tables); with the null texts
1,461,090 / 822,793. The forms of the null texts measured on the way, against 1,461,153: every text
asked inside its function 1,461,304; `contains` and `indexOf(String)` searched in line where the text
cannot be null 1,461,660; the one kept (those two as functions that ask, every other text tested at
the call where it can be null) 1,461,090. hello-mvcfn-spring's 635,716 / 390,622 -> 635,693 / 390,623,
spring-boot-webmvc's 3,170,520 / 1,844,475 -> 3,170,260 / 1,844,701.

The whole round on the merged tree (`b2b6fc862` against it with the round), with the parses of a part
of a sequence, which Spring's `DataSize`, `HttpRange` and `WhatWgUrlParser` call: rest-controller's
Worker 1,457,843 / 821,499 -> 1,460,280 / 822,833 (160 -> 156 statements of its libraries throw where
they run), hello-mvcfn-spring's 634,329 / 390,237 -> 635,351 / 390,921 (138 -> 134),
spring-boot-webmvc's 3,165,536 / 1,842,861 -> 3,167,267 / 1,843,783 (353 -> 347). With a builder's
`codePointAt` rest-controller's is the same bytes (156 -> 135). Preview 1, default / `size`:
`examples/java/hello-java` 1,377 / 1,178 and `examples/java/shop` 187,897 / 106,920 the same bytes,
`examples/java/http/Server.java` 267,991 / 135,960 -> 268,011 / 135,963, `examples/java/httpbin`
322,650 / 157,881 -> 322,670 / 157,883.

`sizes/texts.py` writes a program of each member at one site and at four (Preview 1, default / `size`,
B, before -> after the null texts): `SzContains1` 21,788 / 18,326 the same, `SzContains4` 21,875 /
18,354 -> 21,870 / 18,364, `SzContainsLit1` 21,795 / 18,333 -> 21,801 / 18,339, `SzContainsLit4`
21,891 / 18,353 -> 21,892 / 18,369, `SzIndexOf1` 22,209 / 18,543 -> 22,211 / 18,543, `SzIndexOf4`
22,700 / 18,571 -> 22,682 / 18,581, `SzIndexOfLit1` 22,222 / 18,556 -> 22,233 / 18,556,
`SzIndexOfLit4` 22,722 / 18,576 -> 22,704 / 18,586, `SzReplace1` and `SzReplace4` -6 / -6,
`SzLastIndexOf1` 0 / -2, the others (`new StringBuilder`, `startsWith`, `String.join`, `new String`,
none) the same bytes: their texts are of two constants, which the compiler sees are no null.

## The fourth round (2026-12-25, JDK 25.0.5.1)

Programs written here, each line run under a JDK and on the four backends.

| Probe | What it asks | Lines that differ, before -> after |
|---|---|---|
| `merge/MapNulls.java` | `merge`, `compute`, `computeIfAbsent`, `computeIfPresent`, `replaceAll`, `forEach`, `putIfAbsent`, `replace`, `remove(key, value)` of 22 maps with a null in a function's or a value's place, for a key held and one not | 23 of 68 -> 2 (a JDK's words of which expression was null) |
| `merge/Ht.java` | A `Hashtable`'s members given a null value or a null key | 6 of 7 -> 5, those words alone |

wasm (Preview 1), default / `size`, B: `merge/SzMerge.java` (functions written in place) 97,993 / 66,701 before and
after, `merge/SzMerge2.java` (a function held in a field) 97,346 / 66,633 -> 97,379 / 66,646. hello-mvcfn-spring's
Worker is the same bytes.

## The fifth round (2026-12-25, JDK 25.0.5.1)

| Probe | What it asks | Lines that differ, before -> after |
|---|---|---|
| `order/Order.java`, `Order2.java` | Stores into an element whose index, array or value assigns one of them | interpreter 17 of 43 and 20 of 34, JVM 1 -> 0 |
| `order/places.lisp` (SBCL 2.2.9: `places.expected.txt`) | The same of `aref`, `elt`, `char`, `rotatef`, `shiftf` in Lisp | interpreter 19, JVM 18, wasm 20 of 37 -> 0 |
| `fuzz/expressions.py SEED PROGRAMS TESTS OUT` | Random typed expressions, stores, statements, switches and lambdas over locals, fields and arrays; every value printed | 11 of 12 programs of seed 1 -> none of 300 (seeds 101 .. 112 of 25 each on the interpreter, 107 and 110 on the JVM and wasm too; 5 refused by both) |
| `fuzz/arms.py SEED PROGRAMS LINES OUT` | Switches and conditionals of mixed arms, alone, given to a parameter, assigned, printed | 4 of 4 programs of seed 1 -> none of 72 (seeds 1 .. 6; 11 on the JVM and wasm) |
| `fuzz/Generic.java` | The call of a generic method as an operand of a conditional, in each context; 68 lines | does not compile -> 1 (`List.of`'s class name) |
| `fuzz/choice.py WORK` | The type of 2,076 choices of narrow numbers and constants under a JDK, beside the rule kept | JLS 5.6: 220 differ; the rule: none |
| `fuzz/yield.py WORK` | What a JDK takes after `yield` (`yield.jdk.txt`) | |
| `fuzz/members.py SEED PROGRAMS LINES OUT`, `each.py OUT N` | The 851 members of `members_table.py` over random arguments, or each once; `TRACE=1` prints the order the arguments are evaluated in; read with `memdiff.py WORK LEG` | 4 of 851 evaluated an argument twice or late, `new StringBuilder(n)` never -> none; `Arrays.copyOf` of a negative length |
| `fuzz/ops.py SEED PROGRAMS SEQUENCES OUT` | Random sequences of operations on 45 kinds of collection, each answer and the state; read with `opsdiff.py WORK LEG` | `CopyOnWriteArraySet.removeAll`, an access-ordered `replace(k, v, w)`, `Collections.swap` -> documented ones only (seed 21, three legs) |
| `init/Constant.java`, `Through.java`, `Qualified.java` | A constant variable read before its initializer ran, a static member named through an expression, when a class is initialized beside the arguments of its `new` | 9 of 23, 17 of 30, 12 of 16 -> the words of one `NullPointerException` (interpreter, JVM, wasm at two levels, component) |
| `fuzz/classes.py SEED PROGRAMS OUT` | Random hierarchies of classes: initializers, constructors calling what a subclass overrides, hidden fields, overloads, defaults, inner, local and anonymous classes, enums, records | 21 of 24 programs of seed 1 -> none (seed 1 on the interpreter; 15 programs of seed 2 on the JVM and wasm too), the words of an uncaught `NullPointerException` aside |
| `walks/Walks.java`, `Ring.java`, `TableWalk.java`, `VectorWalk.java` | Every iterator and enumeration while its collection changes | 83 of 1,044 -> 57 (the concurrent queues' snapshots, a part of a list); 579 of 631 -> 17; 185 of 240 -> none; 120 of 120 -> none |
| `walks/NoChange.java`, `Throwing.java` | A function that changes the collection; one that throws part-way | 52 of 537 -> 35; 38 of 518 -> 21, an `IdentityHashMap`'s order aside |
| `walks/TableForEach.java`, `HtEmpty.java` | The order of a `Hashtable`'s `forEach`; the refusals of its walks | none of 47 differ after |
| `casing/Table.java`, `Cased.java`, `Sigma.java`, `start.patch` | The characters a JDK's `toUpperCase` writes as several, and the final sigma; the lowering's half of writing them so, not applied | 75 characters several after `Character`'s own upper case |
| `members/Syms.java` | The number symbols and patterns of a JDK's 1,158 locales | 17 triples of zero digit, grouping and decimal separator |

`fuzz/Four.java` runs a batch of generated programs under a JDK and on the legs asked for in one process.

## The sixth round (2027-01-01, JDK 25.0.5.1)

Generators with typed tests: `X.py SEED PROGRAMS TESTS OUT`, then `tidy.py OUT WORK` (drops what javac
refuses), then `Four.java` (drops, and says, what the front end refuses; `REFUSED`). `batch.py` makes a
batch of `.java` files. A test is a method; its lines are its answer.

| Generator | What it writes | Refused and answered otherwise, before -> after |
|---|---|---|
| `fuzz/classes.py` | As above, seeds 3 .. 9 on the four backends | none of 96 programs |
| `fuzz/patterns.py` | Switches and `instanceof` over random sealed hierarchies, records, generic records and enums: guards, nested patterns, `_`, `var`, `null` | seed 11 (389 tests) 0 and 3 -> none; seeds 11, 13 .. 17 (2,130 tests) none, 15 and 16 on the compiled backends too |
| `fuzz/matching.py` | What stands around patterns: constants beside them, scopes, captures, nested switches, exceptions | seed 1 (330 tests) 5 and 5, seed 3 (519) 6 and 2 -> none; seeds 1 .. 8 (3,844 tests) none, 1 and 5 on the compiled backends |
| `fuzz/streams.py` | Pipelines, nested collectors, comparators with no type written | seed 1 (573 tests) 6 and 0 -> none; seeds 1 .. 11 (7,949 tests) none, 5 and 6 on the compiled backends |
| `fuzz/strings.py` | Compositions of the members of `String`, `StringBuilder`, `Character`, text blocks; a fifth argument makes the texts of wide characters | seed 1 (357 tests) 16 and 3 -> `describeConstable`, and `ß` in upper case (documented); seeds 1 .. 9 (4,149 tests) |
| `fuzz/generics.py` | Generic classes and methods of a program, called one inside another | none of 3,130 tests, seeds 1 .. 5 |
| `fuzz/functions.py` | Functions held, chosen, composed, curried; `Optional`'s chains; a map's members taking functions | seeds 2 .. 5 (3,616 tests) 11 refused -> 2 (below) |
| `fuzz/futures.py` | Threads whose outcome no order of turns changes: `CompletableFuture` chains, executors, latches, barriers, queues, `Phaser`, `Exchanger`, interrupts | seeds 1 .. 3 (425 tests, four backends): an interrupted `sleep` of a virtual thread had words -> none, and what a `ForkJoinPool` throws again (below) |

Compiled backends: the JVM, wasm at two levels, the component; not every one of a seed.

Probes by hand: `fuzz/Acc.java` and `Any.java` (which accessors a record pattern calls, and when),
`Refs.java` (a method reference as all that is known of a type parameter: 22 lines, did not compile -> the same).

**What was wrong**, by cause:

- Patterns: a `null` for a case that names it below a pattern; a nested record pattern that leaves out a
  `null` component in a statement; a guard that is constant; constants beside patterns over a box; an
  accessor the program wrote called twice or not in order.
- Type arguments: what an arm of a conditional or of a switch, and each `return` of a lambda, says (a
  function's too); a `List<Object>` wanted of a nested collector; a lambda writing a supertype for `? super
  T`; `Map.Entry<String, Integer>::getValue`; a method reference through a value; one of several static methods
  taking any value.
- `String.transform` was not there.

**Left** (each documented or rare):

- A JDK calls an accessor once for two cases that begin alike and wraps what one throws in a
  `MatchException` (`deviations.md`).
- What a `ForkJoinPool`'s task throws is thrown again by the asker as an exception of its class around it in
  a JDK, as often as the task crossed threads (another count at each run).
- `String.valueOf(null)` is a JDK's `NullPointerException` (it picks `char[]`), `null` here.
- Taken here and refused by javac: `map(Integer::toString)` (ambiguous), and some calls whose type arguments
  javac does not find.
- `show(id(o.map(x -> boom(x)).get()))` of an overloaded `show`, where nothing says what `boom` answers: `reference
  to show is ambiguous` here, the `Object` overload in javac.
- `twice(lift(x -> ..)::ap, id('a'))` for `<T> T twice(Function<T, T>, T)`: what a method reference answers
  does not widen a `T` its parameter names too.
- Members: `String.describeConstable`, `Executors.newWorkStealingPool`, `ExecutorCompletionService`,
  `ConcurrentHashMap.reduceValues` and its kin.

## The seventh round (2027-01-01, JDK 25.0.5.1)

Batches as the sixth round's; `Four.java` takes programs of several files too (`//== path` before each file) and
drops what javac refuses itself (`-Dtidy=true`). `snippets.py` makes a batch of snippets written by hand
(`snippets/*.in`; the `.txt` beside them are batches as they stand).

| Generator | What it writes | Tests (interpreter; compiled backends) | Found |
|---|---|---|---|
| `fuzz/packages.py` | Programs of several files and packages: access, inheritance, overriding, hiding, static imports, member types, classes of one name, initialization | 11 seeds, some 6,000 | a static method another imported one hides was called; a method of package access overridden through one between was not; a `public` member type of a class not `public` was refused through its `public` subclass |
| `fuzz/layers.py` | Small frameworks over packages: abstract classes, registries, events, builders | 6 seeds, some 4,900; the JVM and wasm 419 | nothing |
| `fuzz/numbers.py`, `dates.py` (`typed.py`) | Typed compositions of `BigDecimal`, `BigInteger`, `MathContext`, `Math`; of `java.time` and its formatters | 6 seeds each, 7,000 and 7,200; the JVM and wasm 1,432 | members not there, the words of a few refusals (below) |
| `fuzz/gather.py` | `Collector.of` and gatherers of the program's own, composed | 10 seeds, some 8,000; the JVM and wasm 508 | some 25 refusals a seed, all of type arguments |
| `fuzz/results.py`, `inside.py` | A program's own generic types (`Result`, `Seq`, `Tree`, `Parser`, `Lens`, ..) used; their bodies, sealed types of a type parameter | 7 and 6 seeds, some 6,000 and 5,000 | a `switch` over `Ok<T, X>(T v)` and `Err<T, X>(X e)` was refused as not covering |
| `fuzz/wild.py` | Methods over parameters of random wildcard types, each read down to its leaves by loops, patterns, narrower types and streams | 4 seeds, 2,200 | below |
| `fuzz/functions.py` | As above, seeds 6 .. 12 | some 5,500 | a receiver left open: `reference to show is ambiguous` |
| `fuzz/reflect.py` | Annotations and reflection | 8 seeds, some 7,000 | members not there, two words (below) |

**What was wrong**, by cause (each a program a JDK runs; all but the first two refused where they compile):

- Static imports on demand: of two static methods the one the other hides (JLS 8.4.8.2) is no candidate.
- Overriding across packages (JLS 8.4.8.1): `shapes.Circle.label()` of package access, widened by
  `shapes.Unit`, overridden by `app.Tiny`.
- **A wildcard of a value's type was dropped where the value is narrowed** (`JavaTypes.refine`): `c instanceof
  List<? extends T> l` of a `Collection<? extends T>` was `cannot be safely cast`, `case Box(var s)` of a `Box<?
  extends Shape>` gave an `Object`.
- **A lambda giving a lambda told nothing of the call's types**: `curried(x -> y -> x + y)`, a state or a
  parser whose `flatMap` takes `x -> s -> ..`: `lambda expression not expected here` (13 of 13 snippets of
  `curried-2.in`).
- **What a receiver's own call left open fitted every overload**: `println(s.map(x -> cast(x)).toList().get(0))`.
  Settled in a program's own code, not in a library's (`.kb/java-frontend.md`): spring-boot-webmvc did not
  compile, and only the forms of its Worker said so. **Compare the forms of every Spring Worker**, not the
  sizes of the examples alone.
- **A `? super T` taken for the type**: `toMap(key, Function.identity(), ..)` with a `Function<? super T, K>
  key` gave a `Map<K, ? super T>`.
- Type parameters tied to each other, several candidates with an argument that waits for another:
  `Gatherer.ofSequential(State::new, Integrator.ofGreedy((state, element, downstream) -> ..))`; a second
  `new Task<>(() -> 2)` of `List.of(..)` wanted as a `List<? extends Task<? extends Number>>`.
- A pattern `T v` covers a component of type `T` (JLS 14.11.1.1); a permitted class the type arguments leave
  out need not be covered (`switch` over an `Expr<Integer>` with no case for `Bool implements Expr<Boolean>`):
  `fuzz/covers.py` asks it of random sealed types with `Accepts.java` (does javac compile it, does the front
  end), 3 seeds, 680 switches: 5 refused here only, now none.

Evidence: the JLS sections named and the JDK's answers to the batches; no other.

**What a program that starts threads answers on wasm** was told apart by accident: a line of
`Gatherers.mapConcurrent` in one case made java-spec's shared program one, and two other cases of it
answered differently on both wasm backends (answered since: the eighth round).

The same round's snippets of everyday generic code (`snippets/`, 24 files, 340 tests: references, curried
functions, wildcard parameters, sealed types of a type argument) found as much as the generators did; the
rest of the README's sixth round, `show(id(o.map(x -> boom(x)).get()))`, is answered.

**Left** (each rare or documented):

- Members: `BigInteger.parallelMultiply`, `Float.float16ToFloat` and `floatToFloat16`, `Short.reverseBytes`,
  `Class.getPermittedSubclasses` (the likeliest met) and `descriptorString`, the class literal of an annotation
  of the JDK's (`Override.class`).
- `new BigDecimal` of a text that is no number: the words (`Character array is missing "e" notation exponential
  mark.`), and a cause one of them has in a JDK.
- Dates: `with(WeekFields.., n)` with a value out of range on a temporal with no day of the week is refused for
  the other reason; `appendOptional` of a `'T'` and `ISO_TIME` formatting a `LocalDate`; `ZonedDateTime.until`
  at `LocalDateTime.MAX`.
- Reflection: `argument type mismatch` has a `ClassCastException` for a cause in a JDK where the parameter is an
  array; `ImmutableCollections$Map1` and `MapN` in a message.
- Generators' own: a test that logs around `mapConcurrent` depends on time, one that groups by the hash code of an
  enum on identity.

## The eighth round (2027-01-02, JDK 25.0.5.1): what a suspended thread reads and runs again

`fuzz/suspending.py SEED TESTS OUT [nulls]` writes one `Main.java` that starts a thread, so that on wasm each
function that may wait is one a thread is suspended in and resumed: random statements over locals, an
instance's fields or static ones, volatile or not, whose expressions call methods that sleep and set every
static they can reach; loops, `try`, resources whose `close` throws or sleeps, `synchronized`, `yield`,
guards, initializers, an iterator and a stream's functions that sleep. `javac`, run, and compare what each leg
prints with the JDK's. A seed in some ten ends javac itself with an exception (a `try` inside a `yield` inside
an expression) and is left out.

| Seeds | Tests | Legs | Answered otherwise, before -> after |
|---|---|---|---|
| 201 .. 203, 205 (202 with `nulls`) | 160 | the interpreter and Preview 1 (201 .. 203); the component, `size` and the JVM (205) | Preview 1: 4 of 40 of 201, 4 of 40 of 202 -> none of any |
| 12 of its first versions, in which no `close`, initializer, iterator, guard or `yield` sleeps | 540 | Preview 1 (11 seeds), the interpreter (10), the component and `size` (3 each), `closed` and the JVM (2 each) | every backend: one test of a `volatile` field's store -> none; wasm: none after, not counted before |

**What was wrong**, by cause: on wasm a variable read ahead of a call that waits was read after it, and an exit
through a `close` that throws closed the resources again; on every backend the store into a `volatile` field
read the variable holding its object after the value.
