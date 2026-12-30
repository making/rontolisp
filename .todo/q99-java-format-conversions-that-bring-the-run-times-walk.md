# The format conversions that bring the run time's walk of a control

Difficulty: Medium

A Java format of a constant control is lowered to its pieces (`JavaFormatPieces`; `.kb/java-frontend.md`, "A format of a
constant control is its pieces"), but a control naming one conversion outside that goes to `%java-format` whole, which
holds every conversion.

Measured 2026-12-30, `System.out.println(String.format(control, x))` at `--optimize=size`, raw B:

| control | module |
| --- | --- |
| `%,.2f` (a piece) | 7,686 |
| `%+d` | 41,138 |
| `%.3s` | 41,144 |
| `%o` | 41,137 |
| `%e` | 42,781 |
| `%h` | 43,264 |

## Plan

1. As pieces: `+`, a space and `(` of `%d` and `%f` (`%java-format-sign` alone), a precision of `%s` and `%b`, `%o`, `%h`
   of a type whose hash code is lowered anyway, `%b` of any type. `%e` and `%g` as a function of their own that the walk
   and a piece share, each digit held to a JDK.
2. Each conversion added goes into `pieces()` of java-spec's `format-renders-the-conversions-programs-write`, which holds
   the piece and the walk to a JDK.
3. What the walk holds for a computed control, `System.out.printf(args[0])`: 48,992 B, its check of the control too; see
   whether the library's half (`Conversions`) can stay out where the arguments' types rule it out.
4. spring-di at `size` and the Java Workers: none may grow (`FEW` in `JavaFormatPieces` is the count of parts the walk is
   cheaper from).
