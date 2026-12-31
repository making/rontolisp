# A Java format handed its control or its arguments holds the walk of a control

Difficulty: Medium

A format whose control the lowering knows is written in pieces (`JavaFormatPieces`; `.kb/java-frontend.md`, "A format of
a known control is its pieces"), and a method that hands a format its control and its arguments is called in copies told
them (there, "A method that hands a format its control and its arguments is called in copies told them"). What is below
still holds `%java-format-walk`. Measured 2026-12-31 at `--optimize=size`, raw / gzip -9 B, one program each (`println`
of one text by a concatenation is 4,109 / 2,327; two calls of `log(String control, Object... args)` 4,603 / 2,640):

| format | now |
| --- | --- |
| an exception's constructor `(String control, Object... args)` | 17,291 / 10,583 |
| `printf("%d of %s%n", row)` of an `Object[]` in a variable | 21,201 / 11,892 |
| `printf("%-10s %5d%n", row)` of each `Object[]` of a list | 29,652 / 16,631 |
| `new Formatter(builder).format("%d items%n", n)` | 27,675 / 15,603 |
| `printf(name + ": %d items%n", n)` of a `String` parameter `name` | 13,483 / 8,336 |
| `String.format(control(b), n)` where `control` answers `b ? "%10d" : "%d"` | 17,193 / 10,847 |
| `String.format(format, v)` of an `enum`'s field given two constants | 19,230 / 11,351 |
| `"%" + w + "d"` where `w` is an `Integer` or a `long` | 17,192 / 10,832 |
| `String.format(Locale.FRANCE, "%d items", n)` | 37,021 / 21,123 |
| `%tF` of an `Object` | 55,761 / 32,698 |

## Plan

1. **The copies further** (`JavaLowering.callee`):
   - a constructor: its `<init>` and its maker each a copy, and a `super(control, args)` of a subclass;
   - a control that is one of a few constants (`knownTexts`): a method answering them, a field given them, a conditional at
     the call. The copy is told the texts and takes which one;
   - a body that reads an element, or a class or a lambda in it that takes the array: the elements stand for it there.
   Each trap the knowledge base names holds for these too, and each has a test beside those of `L5` in
   `JavaLoweringTest#theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches`.
2. An array in a variable the same way: its length is asked once.
3. `Formatter.format` of a known control appends the pieces; a refused argument leaves the text before it appended.
4. A `long` or a boxed number joined to a control: the digits past an `int`'s and the text `null` are refusals of their own
   (ask a JDK), the rest is `JavaFormatNumbers`. A `String` joined to one can hold a `%`: its text is read where it runs.
5. A locale of the program's own whose numbers a JDK writes with ASCII digits: `%d` and `%s` without a flag read nothing of
   it.
6. The walk's names of regions only where the program makes one (`Conversions.regions` asked in `Accessor.zone`): 2,657 B
   less for `%tF` of an `Object`. It was 959 B more on the Boot Worker while a class was numbered where the lowering met
   it; the order is the program's own now, so measure it again.
7. Each held to a JDK in java-spec's standalone cases beside `a-method-handing-on-a-control-is-told-it-by-its-calls`; no
   program may grow.
