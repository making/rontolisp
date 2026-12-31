# The soft assertions of a project's own AssertJ

Difficulty: Medium

A run of tests that the subset's part of AssertJ does not suffice for compiles the program's own AssertJ (`.kb/java-frontend.md`,
"A project's own AssertJ, as its choice"). There `new SoftAssertions()`, `SoftAssertions.assertSoftly(..)` and
`SoftAssertionsExtension` throw `NoClassDefFoundError` where they run, of AssertJ's `SoftProxies`: AssertJ makes a class
under each assertion class with Byte Buddy as the test runs, and Byte Buddy is not compiled.

It is what a mock needs, a class under a type known when the program is compiled, whose methods hand the call on:
`JavaMocks` writes such classes for Mockito (`.kb/java-frontend.md`, "Mocks"). Mockito has a public interface to make them
through; AssertJ has none, so the class standing for `SoftProxies` would be the library's, as its part of AssertJ has
`rontolisp.internal.Soft`.

## Plan

1. A test of the forms `doc/en/java/testing.md` lists under "Soft assertions" with `--assertj-from-source-path`, its
   text from a JDK.
2. What `SoftProxies` has to answer, by its signatures and by runs on a JDK (AssertJ is Apache-2.0).
3. The class under each assertion class the program makes softly, written as a mock's is.

A run without soft assertions stays byte-identical.
