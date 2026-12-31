# A Java format handed its control or its arguments holds the walk of a control

Difficulty: Medium

A format whose control the lowering knows is written in pieces (`JavaFormatPieces`; `.kb/java-frontend.md`, "A format of
a known control is its pieces"). These hold `%java-format-walk`, most with every conversion it has. Measured 2026-12-31 at
`--optimize=size`, raw / gzip -9 B, one program each (`println` of one text by a concatenation is 4,109 / 2,325). Items 1
and 2 of the plan were written and measured, item 2 on top of item 1; neither is in the tree:

| format | now | item 1 | items 1 and 2 |
| --- | --- | --- | --- |
| two calls of `log(String control, Object... args)` that calls `String.format(control, args)` | 22,289 / 12,794 | the same | 4,603 / 2,643 |
| the same method printing `control + "%n"` | 50,252 / 30,120 | 22,307 / 12,727 | 4,658 / 2,685 |
| an instance method of a class nothing extends | 50,340 / 30,190 | 22,405 / 12,886 | 4,903 / 2,823 |
| `info` and `warn` handing on to `log(String level, String control, Object... args)` | 22,320 / 12,898 | the same | 4,711 / 2,712 |
| `check(boolean ok, String control, Object... args)` that throws | 29,318 / 16,955 | the same | 12,933 / 7,106 |
| an exception's constructor `(String control, Object... args)` | 50,837 / 30,487 | 27,424 / 15,789 | 17,370 / 10,688 |
| `printf(name + ": %d items%n", n)` of a `String` parameter `name` | 17,221 / 10,813 | 13,482 / 8,337 | |
| `printf("%d of %s%n", row)` of an `Object[]` in a variable | 22,299 / 12,815 | | |
| `printf("%-10s %5d%n", row)` of each `Object[]` of a list | 30,979 / 17,699 | | |
| `new Formatter(builder).format("%d items%n", n)` | 28,993 / 16,656 | | |
| `"%" + w + "d"` where `w` is an `Integer` or a `long` | 17,207 / 10,865 | | |
| `String.format(Locale.FRANCE, "%d items", n)` | 37,386 / 21,471 | | |
| `%tF` of an `Object` | 57,796 / 34,344 | | |
| spring-di | 933,799 / 565,046 | 885,691 / 533,120 | |
| `hello-mvcfn-spring` | 431,008 / 297,854 | 425,909 / 294,669 | |
| `rest-controller` | 1,171,164 / 730,320 | 1,157,086 / 719,997 | |
| the Boot Worker | 2,617,896 / 1,672,827 | 2,618,241 / 1,672,350 | |

The other 53 programs compared (size-report, the listed Lisp programs, the Java and Lisp Workers, `examples/java`) are the
same bytes under item 1.

## Plan

1. **The control followed to what gives it.** A control that is a parameter of any method or constructor of the program's, a
   field of `String`, or texts joined names the conversions of what each call and assignment gives it
   (`JavaClasses.namingParameters` for every method, the same for fields), where it names every conversion now; reflection
   holds `String.format` only in a program that formats by a control nothing tells. A method a host calls, a program Common
   Lisp loads and a field a write by reflection reaches take any text. Tested on the four backends.
   - **What holds it back: the Boot Worker, +345 B raw, -477 gzip -9.** Not what it holds: its lowered program has the same
     90,493 forms, 16,800 characters fewer in the 86 that differ in more than numbers, and those that grew are the tables
     read by a class's number (one method apart, 93 characters). Six of its 5,482 classes are met at another place, and so
     numbered: `PatternSyntaxException`, three of `Conversions`, `TemporalQueries.Question`, `ZoneChanges.Region`. That
     the numbers make the whole of the 345 B is by elimination, not shown: with the first four back in their places the
     module is 926 B larger than now, and with its 35 `"..".formatted(..)` left to the walk 463 B.
   - With the tables and literals packed as they are since 45e60be8d0 it costs more: 2,555,725 / 1,623,220 -> 2,556,547 /
     1,623,582 (+822 B raw, +362 gzip -9). An order of the classes that does not follow the lowering is the cure to try
     (item 7 meets the same).
2. **A copy of the method for each text of its control and each types of its arguments**, in a program that would hold the
   walk for such calls alone. The method notes that it hands the parameters on; a call with a constant control and an array
   its variable arity made calls a copy that takes the elements one by one and has the text as its control's constant, so
   the format in it is pieces. One call that cannot be told so has every call take the method itself.
   - An added call costs 25 B at `size` and at most 2.4 B a cons at the default level, against 12 KB and more for the walk:
     bound the copies' conses together (3,000 was tried), not their number. A copy calling another takes a pass more: bound
     the depth.
   - **The array can be changed before it is formatted** (`args[0] = 2.5`, another name of it, `Arrays.fill`, a lambda's or a
     callee's write): the kinds the call gave are then not what the walk meets, and a `double` was refused. Only a body that
     reads the length, an element or a `null` of it, or hands it to a format or to such a method, keeps them; any other form
     notes every kind. Test each in a program that formats no other `double`: another call's hides it.
   - A copy's name must read as the method's where an uncaught exception is reported (`UncaughtReport.functionName`), and a
     local class in the body reads the control from a variable.
   - Tried against a JDK on the four backends: chains, recursion, `null`, the order of evaluation, a refusal caught and one
     not. Sizes of the larger programs and the tests of the corpora are not measured.
3. An array in a variable the same way: its length is asked once.
4. `Formatter.format` of a known control appends the pieces; a refused argument leaves the text before it appended.
5. A `long` or a boxed number joined to a control: the digits past an `int`'s and the text `null` are refusals of their own
   (ask a JDK), the rest is `JavaFormatNumbers`.
6. A locale of the program's own whose numbers a JDK writes with ASCII digits: `%d` and `%s` without a flag read nothing of
   it.
7. The walk's names of regions only where the program makes one (`Conversions.regions` asked in `Accessor.zone`): `%tF` of
   an `Object` is 55,139 / 32,680 then, but the order the Boot Worker's classes are reached in changes and with it how its
   tables of classes pack (+959 B).
8. Each held to a JDK in java-spec's standalone cases beside `a-format-of-a-known-control-is-written-in-pieces`; no program
   may grow.
