# A nested class whose supertype is absent where the program runs

`probe/run.sh` compiles `probe/lib` against `probe/provided` and runs `probe/app/Main`
on a JDK with `lib` but not `provided` on the class path, so `org.marks.Trust` and
`org.marks.Base` are absent at run time. `probe/probe.out` is what JDK 25.0.5.1 printed
(2026-11-29).

What it shows:

- `p.Outer` loads and runs (`hello`, a constant, a static field) with its nested `Any`
  (implements `Trust`) and `Sub` (extends `Base`) unloadable.
- The statement making `Any` throws `NoClassDefFoundError`, each time it runs; so does
  making `Derived` (extends `Sub`), and `new Outer.Sub()` written in another class.
- `Any.Deeper`, nested in `Any` and extending `Object`, loads and runs.
- A sibling nested class (`Fine`) and another class of the package calling `Outer` run.
- A non-null `instanceof Any` throws `NoClassDefFoundError` (the subset answers `false`,
  a documented difference: `.kb/java-frontend.md`, "What a library's body names that the
  subset lacks").

`probe/subset.out` is the subset's run of the same program,
`rontolisp --java-source-path lib app/Main.java` from `probe/` (paths shortened, the
`reached through` lines left out).
