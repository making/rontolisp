# Two answers of Java's reflection on Class and Module that only a run with mocks gives

Difficulty: Low

`JavaMocks` has two rules of reflection turned on for a program that names Mockito alone, as each made a Spring
application larger that never asks (`examples/java/spring-di`, `--optimize=size`, raw, 2026-12-31). Any other program
gets the wrong answer:

- `Module.class.getMethods()` throws a `NullPointerException`: a class of reflection's own that another's member names
  has no row of members (`JavaLowering.jdkRow`; +157 B).
- a method of `Class` the compiler answers in its place (`getModule`) that reachability metadata declares is not run by
  `Method.invoke` (`JavaLowering.inProgram`; +285 B).

## Plan

Compare the forms of `examples/java/spring-di` (`--dump-ir`) with each rule on for every program: what grows is members no
reflection of the application asks for, so tell the classes whose class object is asked for its members from those only
named by another's. Then turn both on without `JavaMocks.any()`.
