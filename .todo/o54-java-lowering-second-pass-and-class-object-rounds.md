# The Java lowering's first pass and its rounds over the class objects

Difficulty: Medium

Filed 2026-12-15 from o49; rewritten 2026-12-16, 2026-12-18 and 2026-12-20. A program of 64
annotation classes or more stops its first lowering where it writes the 64th and is lowered
again from the start (`JavaClasses.rebased`); a call of reflection over every class object runs
for the ones found later (`Reflective`); the order of the static initializations is decided
more than once per pass (`.kb/java-frontend.md`, "The lowering's passes", "Static
initialization").

## Done 2026-12-20

- **The order of the initializations decided twice in the first full pass** (was 0.9-1.0 s,
  then 0.8-0.9 s, measured 2026-12-18): the second decision runs only where what the first
  read moved (`orderUnmoved`, `orderDecided`; `.kb/java-frontend.md`, "Static
  initialization"). Inputs compared: the initializations' effects (ordered set contents),
  every method a closure reached at the same effects object (`reachMade` adds calls to
  a finished body in place; lazy-reached methods may gain one whose closure throws nothing
  and uses no class), methods met without effects, `hierarchy()`, `immutable`'s answers;
  where they hold, the failing initializations are the last decision's too. Measured
  2026-12-20 on the Spring Boot example's Worker by the CLI (`--dump-ir`, main-thread CPU,
  median of three runs each, loads 7-20): the first full pass's two initializations 0.99 and
  0.97 s CPU -> 0.99 and 0.10 s (the check 0.055 s), `decides 2 skips 1`, decision 1 0.96 ->
  0.94 s. Same IR bytes (42,924,753 B, also with `-Drontolisp.java.order-always`), same wasm
  bytes on 33 corpus programs (raw and gzip), the example's Worker (5,048,953 / 2,459,404)
  and component (26,842,947 / 5,319,437).

## What is left

- **The rounds over the class objects** (`generatedFunctions`; measured 2026-12-20 on the
  Spring Boot example's Worker by the CLI, `--dump-ir`, main-thread CPU, load 8, one of the
  three runs above): the first full pass's program 32.98 s CPU of the passes' 46.00 s;
  `generatedFunctions` 15.10 s in 9 calls (rounds 1-8 and one after the initialization),
  `classObjects` 14.09 s of it. Of the 14.09 s the first call's `classedLambdas` 1.81 s comes
  once; the rest is rebuilt every call for every class object made (7,432 by the last):
  `classMemberFunctions` 2.35 s (all calls), `classMembersFunction` 2.13, the other class
  tables (`classConstructorFunction`, `classGenericFunction`, `classComponentsFunction`, ...)
  3.20, `placed` 1.62, `classOfFunction` 1.22, `classObject` 0.23, the JDK texts 0.13 a call
  (1.3 in all), held 0.22. What moves between calls (snapshots before each call): the class
  objects (1 -> 1817 -> 3643 -> 6606 -> 6645 -> 7297 -> 7409 -> 7412 -> 7429 -> 7431 ->
  7432), `made` (to 5,471), `reached`, and in early calls `classOfs` (40 -> 138),
  `interfaceTests`, `hierarchy`, `heldValues`, `lambdaTargets`/`taggedLambdas`. From the
  fifth call on the additions are small (2, 2, 0, 1 class objects) and the class methods
  `reached` names stay the same, but `reached`, `made` and `hierarchy` still grow every
  call; what each table reads of them (`inProgram`, `asked`, `memberKinds`, ...) is not yet
  traced. Upper bound of reusing the old objects' arms where no fact for them moved: about
  10 s of the 15.10. Not done: a round reusing a table's arms for old objects must keep the
  temporaries' numbers (the last call's forms carry its `%tN`; a skipped build shifts every
  later temp unless the same count is allocated) and the side effects of making arms (class
  objects made, methods reached, asks answered).
- **The pass stopped at the 64th annotation class** (14-15 s): its first round and the
  second's generation are thrown away. No measure seen tells before the lowering that a
  program writes 64; one starting with the base and lowered again without it where it writes
  fewer would pay a whole lowering for every small program guessed wrong, and needs the count
  shown the same in both forms.
