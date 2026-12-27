# The Boot Worker and the other examples are unmeasured after the pruner's new levers

Difficulty: Low

`LibraryDefunPruner` drops the dead definitions of the program, of the shims and of the bracketless splices
since `4d976c9f37` (`.kb/library-defun-pruning.md`, "What the bracketless splices, the shims and the program's
own were worth"). Its rule was that no module grows and no example warns of a new undefined function.
Measured 2026-12-27: the Workers, the deep-learning chapters, hiragana, `llm`, `java/spring-di`,
`java/hello-mvcfn` on Spring and the ci-spec cases as one program at `--optimize=size`. None grows. Not
measured:

| program | raw / `gzip -9` at `18adc900b1` |
|---|---|
| `java/spring-boot-webmvc`, `closed` | 2,778,767 / 1,786,786 |
| `java/rest-controller`, `closed` | 1,259,716 / 786,288 |
| the ci-spec cases as one program, default mode | 5,604,532 / 1,612,534 |

The first two are lowered programs, whose own definitions the pass leaves alone; the third names `load`, which
turns the pass off, and its data pack is 27 KB smaller.

## Plan

1. The three programs at `9d371a8ffb` and now, raw and `gzip -9`. A module that grew: find the lever, by
   the order the table's section gives.
2. Every `.lisp` of `examples/examples.yaml` compiled at both commits: the size, and the warnings that hold
   "is undefined".
3. The ci-spec cases with definitions of their own, each compiled alone, on the JVM backend. On Preview 1 the
   661 answer as before; as one program they say nothing, since a live `read` keeps every definition.
