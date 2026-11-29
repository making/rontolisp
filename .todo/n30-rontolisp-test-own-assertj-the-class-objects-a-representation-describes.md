# n30. `rontolisp test --assertj-from-source-path`: the class objects a representation describes

Difficulty: Medium

A run of ten passing checks against the project's own AssertJ 3.27.7 is 3,038,294 B of
wasm against 328,813 B with the subset's part, and compiles in 43 s against 8 s
(`.kb/java-frontend.md`, "Tests of a program", "A project's own AssertJ"). Of its IR
(2,780,497 B), `%class-generic` is 453,792 B and `%class-members` 296,618 B: the generic
types and members of every class object the program makes, which some reflection in
AssertJ's representation of a value reaches.

- Find, from the front end's own output (the census, the reflection the lowering records,
  the IR's functions by name and length -- never AssertJ's sources:
  `.kb/java-frontend-provenance.md`, "A test API under its own names"), which call makes the
  tables whole, and whether they can be made only for the classes it can be handed.
- Measure the ten checks and the `tests:` case
  `a-project-s-own-assertj-from-its-sources-jar-says-what-it-says-under-a-jdk` before and
  after; a run with the subset's part and a program that is no run stay byte-identical.
