# The fold reads a lined class's members

Difficulty: High

## Why

A library's class whose members reflection runs is a line of the members' text where 16 or
more are (`.kb/java-frontend.md`, "A library's class a member of which reflection runs is a
line too"): the Spring Boot Worker lost 5.4% of its bytes by it. The fold of the start-up
(`eval/StartupFold`) pays for it: a row was forms -- a name, types and flags literals, a
lambda a member -- and a line is a text its reader splits where the program runs, so the
fold knows of a `Method` made after the start-up neither its name nor what it takes. It
reaches as many functions as it did and joins 45% more to get there, and its budget went
from 200 M to 300 M joins for it (`StartupFold.BUDGET_JOINS`), some half a minute more of
the Boot example's compile.

Measured 2026-12-23 on `171e2b5d2` with the lever (the fold's joins after the fine walk's
10.0 M; `-Drontolisp.startup-image.debug=true`):

| module | arms | lines |
| --- | ---: | ---: |
| `spring-boot-webmvc`'s Worker | 165.4 M | 239.6 M |
| `spring-boot-rest-client`'s Worker | 178.3 M | 224.0 M |

Where the joins go (`.fold.stats`, the Boot Worker): `%jdk-methods` and its twelve parts 30 M
-> 55 M (4,858 walks for 250), `ConverterUtil.startConverters` 9.5 M (4,937 walks for 634),
`Method.invoked` 113 walks' contexts for 62 -- a `Method` made after the start-up reaches
the `invoke` of CGLIB's `Enhancer`, `AutowireUtils` and commons-logging's `LogFactoryImpl`,
which a name compared with a constant kept it from.

## Plan

1. **The members of a known class, evaluated where the program is compiled**: the fine walk
   asks `Class.getDeclaredMethods()` and fifteen more of the start-up's interpreter
   (`StartupFold.CLASS_QUESTIONS`, `asked`); the walk without its facts asks nothing, and no
   walk asks a lookup by a name or by types. `%class-members` of a class object and a kind
   (both known where `%class-members%placed` reads the class's line) answers a vector of
   members each with its name, its types and its use: asked there, every walk after it reads
   them. What stands in the way: the two walks run side by side and each lends the globals'
   tables to its questions (`StartupImage.Run.Questions`); the walk without the facts lends
   none.
2. Then the budget back to 200 M, if the joins say so; the first request's time and the
   modules' bytes measured again (the Workers of `.kb/spring-boot-worker-census.md`).
3. **The constructors' makers** (`%class-constructor%placed%make`, 31.6 KB of the Boot
   Worker in eleven functions, 0.8%): a body a class of the 2,700 with a constructor of no
   parameter, most of them no line (a library's class answers that constructor declared or
   not). Not measured as anything else.

## Exit

The Boot Worker's fold ends within 200 M joins with the lines, or the measurement says why
it cannot; no Worker of the census larger.
