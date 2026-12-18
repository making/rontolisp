# o61. A numeric conditional written with no parentheses is converted through its own type

Difficulty: Medium

Filed 2026-12-18 by the work on answered conditionals (`.kb/java-frontend.md`, "A `static
final` the property decides", "The conditional's type, measured on JDK 25.0.5.1").

javac converts each operand of a numeric conditional to the primitive type its context wants,
where the conditional is written there with no parentheses; JLS 15.25 has the conditional's
own type first, and so has the front end everywhere. The two differ where an `int` or a
`long` stands beside a `float` and a `double` is wanted (the `float` rounds: 16777217 is
1.6777216E7 through it, 1.6777217E7 directly).

Measured on JDK 25.0.5.1 (`NumCond.java`, `NumCond2.java` and their output in
`.todo/artefacts/o61-a-numeric-conditional-with-no-parentheses-is-converted-through-its-own-type/`),
`c` no constant, `big` an `int` 16777217, `fl()` a `float`:

| written | a JDK | here |
| --- | --- | --- |
| `double d = c ? big : fl();`, `d = c ? ..`, `return c ? ..`, `{ c ? .. }`, `() -> c ? ..`, a `switch` arm, `id(c ? ..)` of a `double` parameter, `sum += c ? ..` | 1.6777217E7 | 1.6777216E7 |
| `double d = (c ? big : fl());`, `(double) (c ? ..)`, `0.0 + (c ? ..)`, `c ? (c ? ..) : 0.0`, `var d = c ? ..`, `println(c ? ..)` | 1.6777216E7 | 1.6777216E7 |

A conditional whose condition the lowering answers is converted directly where the context
gives a primitive type (`tellsAlone`), a JDK's answer for the first row but for an argument
and a compound assignment, whose operand goes through the conditional's type.

What a fix takes: the parser keeps no parentheses (`JavaSyntax` has no node for them), so the
two rows cannot be told apart today; with them kept, the arms of a numeric conditional are
assigned to the context's type (`conditional`, where `expected` is primitive and the value is
no compound assignment's), and an argument is lowered again against its parameter's type once
the method is picked (`resolve`), as an argument that needs a target is. Pin it in java-spec
`an-overload-is-chosen-by-the-static-types-of-the-arguments` beside `OverloadsKnown`.
Measure the Java corpus: every numeric conditional of two types assigned to a wider one gets a
conversion an arm.
