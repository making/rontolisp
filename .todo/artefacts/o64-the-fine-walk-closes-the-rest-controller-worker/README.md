# The rest-controller Worker's four gates: switches, held sets and tools

The item these are of is closed (2026-12-20, nothing kept); the numbers are in
`.kb/startup-image.md`, "The four gates of the rest-controller Worker". How a set is measured, and
the tools named without a path here, are the o40 artefacts' README
(`.todo/artefacts/o40-jackson-s-bytes-in-the-spring-boot-worker/`).

## `exp-r9.diff`

Against 567038e78: `StartupFold` and `StartupImage`, measurement switches, never a build. It is
`exp-r8.diff` of the o40 artefacts on the fine walk that landed, and what is below. Switches are
named in a line of `.fold.variants=FILE` (`TAG switch,switch`) or, for a module,
`-Drontolisp.startup-image.fold.exp=` with `.fold.fine-joins=0`; `F` is the five facts of
`StartupFold.finely`, `H=FILE` a held set, `J=N` the joins.

| Switch | What it makes exact |
| --- | --- |
| `MA` | "any instance of a class" is the instances a value was widened from; reads and writes through the class touch those alone; class objects are in no group; the class maker's body reads its own table as one object |
| `GC` | `getClass()` of a value handed out, asked of each class with an instance handed out |
| `HT` | the same by the place of the class (`%java-class-of-tag`, a lambda's class too): no walk for each |
| `CE` | a function whose arms a class's place chooses asked of each marked class object, each question a walk of its own |
| `PL` | a vector read at a set of known places, up to 4,096 of them |
| `L1` | a line's numbers (`%java-line-numbers`) as a list |
| `X14` | the fine walk's fourth fact in the plain walk: a heap table's key answers its value alone |

Not a switch: the forms of the closures a question makes are taken again where one is missed
(`-Drontolisp.startup-image.fold.old-forms=true` leaves them missed). `OU` answers through any
instance of a class too, where its marked instances are few and the heap's; it stays unsound.

Diagnostics: `.fold.calls=NAME;NAME` (each distinct call, its caller and arguments),
`.fold.obtained=(CLASS)` (the walks that led to a class object's first use as a value),
`.fold.why-handed=CLASS`, and under `.fold.stats=true` the first calls of a function handed out
(`first: handed call`), the closures with no form (`formless`), the function that makes each class
object a run makes (`made class`).

## The held sets

For `H=FILE` or `.fold.held=FILE`, a name a line.

- `gates-14.txt`: the four gates; `creation-and-spel.txt` and `all-but-spel.txt` the two bounds'.
- `bean-lookups.txt`: for `OU`, the lookups of the bean factory.

## The tools

| Script | Reads | Answers |
| --- | --- | --- |
| `tools/gates.py NAMES ENTERED EDGES [TOP]` | a module's functions, those the requests enter, the calls a walk found | the calls from an entered function to one none enters, with the bytes behind each, and how many open into the largest region |
| `tools/sources.py NAMES ENTERED EDGES [TOP]` | the same | the bytes no request enters that only one entered function leads to |
