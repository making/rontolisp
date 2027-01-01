# A Java format handed its control or its arguments holds the walk of a control

Difficulty: Medium

What a program's calls tell of a control and of its arguments is written in pieces (`.kb/java-frontend.md`, "A format of
a known control is its pieces" and "A method that hands a format its control and its arguments is called in copies told
them"). What is below still holds `%java-format-walk`, or a part as large. **None of it moves a listed program**: no row
of size-report, no Java Worker and no spring-di holds the walk, and the Boot Worker keeps it for controls the run makes
("Who holds the walk" there), so what is left is for programs of a user's own. Measured 2027-01-01 at
`--optimize=size`, raw / gzip -9 B, one program each (`println` of one text by a concatenation is 4,109 / 2,327):

| program | now |
| --- | --- |
| `println(List.of("a", "b" + n))`, of `Integer`s, a `TreeMap`, a record holding a `List` | 20,822 / 10,453, 22,422 / 11,299, 22,932 / 11,856, 21,288 / 10,759 |
| `"%" + w + "d"` where `w` is a `long` or an `Integer` | 16,792 / 10,658 |
| `String.format(Locale.FRANCE, "%d items", n)`, which is refused where it runs | 35,503 / 20,128 |
| `%tF` of an `Object` | 51,333 / 30,166 |
| `printf("%d of %s%n", row)` of an `Object[]` local (no walk; `%string`) | 15,931 / 8,157 |

## Plan

1. `%string` with an arm for the kinds of value a program makes alone. Cut by hand of its doubles, `char`s, arrays,
   lambdas, builders and objects' own texts, the first row's programs are 13,205, 14,957, 16,942 and 14,820 B, the listed
   programs 264 to 1,267 B less: the upper bound. Most of a small program's is the table of the identity numbers
   (r45, first: with it the first of them is 16,074 B, of which this item can take 2.9 KB). What a program makes is what
   it boxes or hands on as an `Object`, its library's Java source included; `JavaEmitter.Formatted` tells it of a
   format's arguments alone.
2. A `long` or a boxed number as a width or a precision (as a text of the control it is a piece already). What a JDK
   answers of fourteen numbers in 27 places is `LongW.jdk.out` under this item's directory of `.todo/artefacts/`: it refuses
   a width past an `int`, positive or behind `-`, as `IllegalFormatWidthException: -2147483648`, such a precision as
   `IllegalFormatPrecisionException: -2147483648`, a negative precision as `UnknownFormatConversionException: Conversion
   = '.'` (`'-'` behind `%-8.`), and reads `null` as `%n` and `ulld`; behind a flag that is an
   `IllegalFormatFlagsException`, as a precision the unknown conversion `'.'`. `JavaFormatNumbers.Asked` has a refusal of
   zero, of a negative number and of the least `int`; it lacks one above the greatest.
3. A locale of the program's own: `%d` with no `,` is `ROOT`'s where the locale's digits are ASCII, and the conversions no
   locale changes are pieces ("What a format writes in a locale otherwise than in `ROOT`", `.kb/java-frontend.md`;
   `LocD.jdk.out` there).
   `Locales.control` refuses such a `%d` today, so this changes an answer and `deviations.md`.
4. The walk's names of regions only where the program makes one (`Conversions.regions` asked in `Accessor.zone`): 2,657 B
   less for `%tF` of an `Object`. It was 959 B more on the Boot Worker, whose classes were met in another order: with the
   same definitions met in another order that Worker's data is up to 250 B more or less (2026-12-31), so compare the
   definitions (`Lowered`'s forms) beside the size.
5. A `%t` of an element of an array, and a control joined to a number over an array, are the walk's: `elementsRead` tells
   the kinds the calls give, which is what `JavaFormatTimes` asks of an argument's type.
6. Each held to a JDK in java-spec's standalone cases beside `a-method-handing-on-a-control-is-told-it-by-its-calls`; no
   program may grow.
