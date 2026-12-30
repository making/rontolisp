# A Java format handed its control or its arguments holds the walk of a control

Difficulty: Medium

A format whose control the lowering knows is written in pieces (`JavaFormatPieces`; `.kb/java-frontend.md`, "A format of
a known control is its pieces"). These hold `%java-format-walk`. Measured 2026-12-31 at `--optimize=size`, raw / gzip -9
B, one format printed (`println` of the same text by a concatenation is 4,109 / 2,325):

| format | module |
| --- | --- |
| `log("%d items", n)`, `log("%s of %d", s, n)` of a method `log(String control, Object... args)` that calls `String.format(control, args)` | 22,463 / 12,856 |
| the same method printing `control + "%n"` | 51,302 / 30,409 |
| `printf("%d of %s%n", row)` of an `Object[]` in a variable | 22,459 / 12,843 |
| `new Formatter(builder).format("%d items%n", n)` | 29,774 / 17,104 |
| `printf(name + ": %d items%n", n)` of a `String` parameter `name` | 17,506 / 10,942 |
| `"%" + w + "d"` where `w` is an `Integer` or a `long` | 17,530 / 11,001 |
| `String.format(Locale.FRANCE, "%d items", n)` | 38,616 / 22,088 |
| `%tF` of an `Object` | 60,984 / 36,147 |

## Plan

1. A parameter only ever read as a format's control, or joined to constants as one, of a method of the program's own that
   nothing overrides and no reflection reaches: the texts its calls give it are its known texts
   (`Local.parameterOf`, `Context.knownTexts` ask the like of a private method already), and the arguments of its `Object...`
   are `Object`s read off the array by their index, a missing one refused where a JDK refuses it. Count first which
   programs of `examples/java`, the Java Workers and spring-di have one, and what each piece of an `Object` costs beside
   the walk: with more than three texts the walk may be the smaller.
2. An array in a variable the same way: its length is asked once.
3. `Formatter.format` of a known control appends the pieces; a refused argument leaves the text before it appended.
4. A `long` or a boxed number joined to a control: the digits past an `int`'s and the text `null` are refusals of their own
   (ask a JDK), the rest is `JavaFormatNumbers`.
5. A locale of the program's own whose numbers a JDK writes with ASCII digits: `%d` and `%s` without a flag read nothing of
   it.
6. The walk's names of regions only where the program makes one (`Conversions.regions` asked in `Accessor.zone`): `%tF` of
   an `Object` is 55,139 / 32,680 then, but the order the Boot Worker's classes are reached in changes and with it how its
   tables of classes pack (+959 B). An order of the tables that does not follow the lowering comes first.
7. Each held to a JDK in java-spec's standalone `a-format-of-a-known-control-is-written-in-pieces`; no program may grow.
