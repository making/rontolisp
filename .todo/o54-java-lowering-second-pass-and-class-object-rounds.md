# The Java lowering's first pass and its rounds over the class objects

Difficulty: Medium

Filed 2026-12-15 from o49; rewritten 2026-12-16 and 2026-12-18 by o54. A program of 64
annotation classes or more stops its first lowering where it writes the 64th and is lowered
again from the start (`JavaClasses.rebased`); a call of reflection over every class object runs
for the ones found later (`Reflective`); a class lazy for what its initialization does needs
nothing decided (`.kb/java-frontend.md`, "The lowering's passes", "Static initialization").
Measured 2026-12-18 on the Spring Boot example's Worker by the CLI (`--dump-ir`, main-thread
CPU, load 18-24): a pass stopped at 14-15 s, the first full pass 34-37 s, the kept pass
9.5-11 s.

## What is left

- **The rounds over the class objects** (`generatedFunctions`): 8 in the first full pass and
  one after the initializations, 15.5 s of its 35; the kept pass's 2, 2.2 s; the stopped
  pass's 2, 5 s. JFR samples inside them are flat: `classMembersFunction` 16.5 %,
  `classMemberFunctions` 15 %, `placed` 13.5 %, `jdkNamedLines`/`jdkMethodCalls` 11 %,
  `classOfFunction` 9 %. A round is kept only where its inputs are known not to have moved:
  class objects asked for before the generation is over move no version, the function names
  the bodies ask for (`generated`), `interfaceTests`, `caughtRaised` and more are read; the
  temporaries a skipped round would number shift every later form (the IR differs, the wasm
  may not). The kept pass's second round is of 3 bodies its first round reached first
  (`NoClassDefFoundError.raised`, `ExceptionInInitializerError.<init>(String)`: a call of a
  class taken out lowers throwing in the kept pass only). The lever is a round that runs
  only for what is new (the class objects found since, the facts moved), not a round kept.
- **The pass stopped at the 64th annotation class** (14-15 s): its first round and the
  second's generation are thrown away. No measure seen tells before the lowering that a
  program writes 64; one starting with the base and lowered again without it where it writes
  fewer would pay a whole lowering for every small program guessed wrong, and needs the count
  shown the same in both forms.
- **The order of the initializations is decided twice in the first full pass** (0.9-1.0 s,
  then 0.8-0.9 s): the second only where what the first read moved. Between them the version
  moved (17,573 -> 17,574) and 6 bodies were lowered, so a test of the version alone keeps
  none: the inputs are the effects of the initializations and of the methods their closures
  reach (each set only grows: the sum of the sets' sizes and the two flags tell a change),
  the methods a closure met without effects, `immutable`'s answers, `hierarchy()`.
