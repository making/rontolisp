# A Java format handed its control or its arguments holds the walk of a control

Difficulty: Medium

A format whose control the lowering knows is written in pieces (`JavaFormatPieces`; `.kb/java-frontend.md`, "A format of
a known control is its pieces"). A control handed on names what its calls and fields give it ("A text handed on names what
its calls give it"), so the walk holds those conversions alone, but `%java-format-walk` is still held. Measured 2026-12-31
at `--optimize=size`, raw / gzip -9 B, one program each (`println` of one text by a concatenation is 4,109 / 2,327). The
copies are item 1's, written and measured but not in the tree; they were measured before 45e60be8d0 packed the tables, when
the first column was some 1,100 B more:

| format | now | in copies |
| --- | --- | --- |
| two calls of `log(String control, Object... args)` that calls `String.format(control, args)` | 21,207 / 11,922 | 4,603 / 2,643 |
| the same method printing `control + "%n"` | 21,248 / 12,013 | 4,658 / 2,685 |
| an instance method of a class nothing extends | 21,370 / 12,072 | 4,903 / 2,823 |
| `info` and `warn` handing on to `log(String level, String control, Object... args)` | 21,233 / 11,990 | 4,711 / 2,712 |
| `check(boolean ok, String control, Object... args)` that throws | 28,073 / 15,987 | 12,933 / 7,106 |
| an exception's constructor `(String control, Object... args)` | 26,170 / 14,658 | 17,370 / 10,688 |
| `printf("%d of %s%n", row)` of an `Object[]` in a variable | 21,201 / 11,892 | |
| `printf("%-10s %5d%n", row)` of each `Object[]` of a list | 29,730 / 16,707 | |
| `new Formatter(builder).format("%d items%n", n)` | 27,756 / 15,673 | |
| `printf(name + ": %d items%n", n)` of a `String` parameter `name` | 13,483 / 8,336 | |
| `"%" + w + "d"` where `w` is an `Integer` or a `long` | 17,192 / 10,832 | |
| `String.format(Locale.FRANCE, "%d items", n)` | 37,068 / 21,151 | |
| `%tF` of an `Object` | 55,906 / 32,838 | |

## Plan

1. **A copy of the method for each text of its control and each types of its arguments**, in a program that would hold the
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
   - A call the lowering does not see gives any text: what names every conversion today has every call take the method.
   - Tried against a JDK on the four backends: chains, recursion, `null`, the order of evaluation, a refusal caught and one
     not. Sizes of the larger programs and the tests of the corpora are not measured.
2. An array in a variable the same way: its length is asked once.
3. `Formatter.format` of a known control appends the pieces; a refused argument leaves the text before it appended.
4. A `long` or a boxed number joined to a control: the digits past an `int`'s and the text `null` are refusals of their own
   (ask a JDK), the rest is `JavaFormatNumbers`.
5. A locale of the program's own whose numbers a JDK writes with ASCII digits: `%d` and `%s` without a flag read nothing of
   it.
6. The walk's names of regions only where the program makes one (`Conversions.regions` asked in `Accessor.zone`): 2,657 B
   less for `%tF` of an `Object`, but 959 B more on the Boot Worker by item 7. Do item 7 first.
7. **An order of the classes that does not follow the lowering.** A class is numbered where the lowering first meets it, and
   the tables read by that number, the tests for a range of classes and a dispatch's constants pack by which classes stand
   together. So a change that only meets a class elsewhere moves the Boot Worker by hundreds of bytes: following the
   controls cost it 822 B (361 B gzip -9) though it holds less. Number them after the last pass by what no pass moves: the
   classes under one type together, then by their files. That the numbers are the whole cause is by elimination, so show it
   first, with all six classes back in their places. Measure the Boot Worker, `rest-controller`, spring-di and the size
   report; no program may grow.
8. Each held to a JDK in java-spec's standalone cases beside `a-format-of-a-known-control-is-written-in-pieces`; no program
   may grow.
