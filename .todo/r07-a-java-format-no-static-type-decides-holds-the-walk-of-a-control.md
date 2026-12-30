# A Java format no static type decides holds the walk of a control

Difficulty: Medium

A format of a constant control is written in pieces where the static types of its arguments decide every conversion
(`JavaFormatPieces`; `.kb/java-frontend.md`, "A format of a constant control is its pieces"). One conversion outside that
sends the whole control to `%java-format`, and so does a control that is one of a few constants.

Measured 2026-12-30 at `--optimize=size`, raw B, one format printed (a piece is 4 to 6 KB):

| format | module |
| --- | --- |
| `%c` of an `int` | 18,530 |
| `%a` of a `double` | 24,331 |
| `%d` of a `Number` | 25,723 |
| `%tF` of a `LocalDate` | 48,113 |
| `printf(n == 1 ? "%d item%n" : "%d items%n", n)` | 21,809 |
| `static String fmt = "%d items%n"`, assigned nowhere | 21,804 |
| `printf("%" + w + "d%n", n)` | 21,795 |

## Plan

1. A conversion whose argument's class is known only where it runs calls the part that writes it -- `%java-format-one`
   split into a whole number's and a character's, `Conversions.more` for `%a` and `%t` -- as a piece, its refusal
   `%java-format-mismatch`.
2. A conditional of constants is a conditional of the two formats' pieces (each argument evaluated once, first), or names
   the conversions of both; a `private` or package field no body assigns is the constant it is declared with, as a local
   is (`Context.knownText`).
3. A control read by the check and then by the walk is parsed twice (`%java-format-checked-one`, `%java-format-to`): one
   parse once every walk is a computed control's.
4. Each held to a JDK in java-spec's `format-renders-the-conversions-programs-write`; no program may grow (spring-di at
   `size`, the Java Workers).
