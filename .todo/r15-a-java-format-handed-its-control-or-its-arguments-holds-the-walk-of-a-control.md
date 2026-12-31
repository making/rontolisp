# A Java format handed its control or its arguments holds the walk of a control

Difficulty: Medium

What a program's calls tell of a control and of its arguments is written in pieces (`.kb/java-frontend.md`, "A format of
a known control is its pieces" and "A method that hands a format its control and its arguments is called in copies told
them"). What is below still holds `%java-format-walk`, or a part as large. Measured 2027-01-01 at `--optimize=size`,
raw / gzip -9 B, one program each (`println` of one text by a concatenation is 4,109 / 2,327):

| format | now |
| --- | --- |
| `printf(name + ": %d items%n", n)` of a `String` parameter `name` given what the program computes | 13,478 / 8,337 |
| `"%" + w + "d"` where `w` is an `Integer` / a `long` | 17,186 / 10,836 |
| `String.format(Locale.FRANCE, "%d items", n)` | 37,019 / 21,117 |
| `%tF` of an `Object` | 55,438 / 32,442 |
| `new Formatter(builder).format("%d items%n", n)` (no walk; `%string` of any object by `Formatter.toString()`) | 21,914 / 11,160 |
| `printf("%d of %s%n", row)` of an `Object[]` local (no walk; `%string` too) | 15,946 / 8,166 |

## Plan

1. A `long` or a boxed number joined to a control: the digits past an `int`'s and the text `null` are refusals of their own
   (ask a JDK), the rest is `JavaFormatNumbers`. A `String` joined to one can hold a `%`: its text is read where it runs.
2. A locale of the program's own whose numbers a JDK writes with ASCII digits: `%d` and `%s` without a flag read nothing of
   it.
3. The walk's names of regions only where the program makes one (`Conversions.regions` asked in `Accessor.zone`): 2,657 B
   less for `%tF` of an `Object`. It was 959 B more on the Boot Worker, whose classes were met in another order: with the
   same definitions met in another order that Worker's data is up to 250 B more or less (2026-12-31), so compare the
   definitions (`Lowered`'s forms) beside the size.
4. A `%t` of an element of an array, and a control joined to a number over an array, are the walk's: `elementsRead` tells
   the kinds the calls give, which is what `JavaFormatTimes` asks of an argument's type.
5. `%string` of any object where the kinds of what is written are told: `Formatter.toString()` asks it of any `Appendable`,
   a `%s` of an `Object[]` of any element.
6. Each held to a JDK in java-spec's standalone cases beside `a-method-handing-on-a-control-is-told-it-by-its-calls`; no
   program may grow.
