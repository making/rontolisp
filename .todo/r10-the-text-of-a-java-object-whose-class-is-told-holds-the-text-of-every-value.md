# The text of a Java object whose class is told holds the text of every value

Difficulty: Medium

`"p = " + p`, `println(p)`, `String.valueOf(p)` and the `%s` of an object are `%string` of it (`JavaLowering.stringOf`,
`objectString`), whose last arm is `%java-to-string`: a double's digits, the boxes, the arrays' and the lambdas'
identities, whatever the static type tells. `p.toString()` is a call of the class's own method.

Measured 2026-12-31 at `--optimize=size`, raw / gzip -9 B, one line printed:

| `p` | `"p = " + p` | `"p = " + p.toString()` |
| --- | --- | --- |
| a record of two `int`s | 14,876 / 7,613 | 4,349 / 2,493 |
| an enum | 14,472 / 7,416 | 3,623 / 2,139 |
| a class with a `toString()` of its own | 14,852 / 7,611 | 4,244 / 2,426 |
| a `RuntimeException` | 14,965 / 8,027 | 4,611 / 2,635 |
| a `LocalDate` | 24,259 / 13,296 | 16,226 / 9,319 |
| a `Duration` | 22,858 / 12,381 | 14,674 / 8,330 |

`println(p)` of the record 14,889, `String.format("p = %s", p)` 14,876; a record with a component of a record's type,
its `toString()` called, 17,484 / 8,851: the component's text is `%string` too.

## Plan

1. `stringOf` of an object whose static type is a class under which some class declares `toString()` is that call, made as
   `p.toString()` is, `"null"` where the object is null. Only while nothing else of the program holds `%string`
   (`holdsObjectStrings`, which lowers a program again once something does): where it is held, a call of it is the
   shorter form.
2. A `toString()` answering null: the text is `"null"` in a concatenation, null from `String.valueOf`. Held to a JDK in
   java-spec, on the four backends.
3. The same question of `%equals` and `%hash` where a static type tells the class (`Objects.equals`, `Objects.hash`, a
   record's components): measured first.
4. No program may grow (spring-di at `size`, the Java Workers).
