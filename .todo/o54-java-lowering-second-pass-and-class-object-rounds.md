# The Java lowering's first pass and its rounds over the class objects

Difficulty: Medium

Filed 2026-12-15 from o49; rewritten 2026-12-16 by o54, which lowers the Spring Boot example in
two passes where it took three (`.kb/java-frontend.md`, "The lowering's passes"): a pass whose
table changed lowers again the bodies whose questions it answered otherwise, the program's
classes it registers, and what the entry and the static initializations reach. The kept pass
is the second; what the first pass costs is what is left. Measured on the example's Worker in
`mvn package` (64 cores, JFR samples, the first pass 38.6 s against 30.2 s of the first of
three):

## What is left

- **The rounds over the class objects** (`generatedFunctions`): eight in the first pass, then
  two or three more where the entry and the static initializations reached a body (13-16 s in
  all); the kept pass makes the functions twice (1.0-1.2 s), its second round of the same
  inputs. Keep the functions of a round after which nothing was lowered and nothing they read
  changed (the version, the class objects, the names the bodies asked for); output
  byte-identical over the corpus. In the rounds, `placed` keys each arm by `print()`
  (`armText`, `merged`: skipped in a pass whose table changed, a fifth of the kept pass's
  rounds) and the member tables are a quarter (`classMemberFunctions`/`jdkNamedLines`,
  `classMembersFunction`).
- **Reflection's bodies lowered again as the class objects grow** (`lateQuestions`, 1.8 s):
  each re-lowering walks every class object (`reflectiveCalls`). A class object found later
  could reach what each reflective call site runs for it, as `reachMade` does for a class
  made (the site's `Effects` noted), with the bodies lowered again only where
  `reflectsArguments` or what reflection answers of a class changes.
- **The order of the initializations is decided twice in the first pass** (1.4 s each,
  `JavaInitOrder.decide`, whose closures grew with the effects `dispatching` adds): the second
  only where the bodies lowered after the first changed an initialization's effects.
