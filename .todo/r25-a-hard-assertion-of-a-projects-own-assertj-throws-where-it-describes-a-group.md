# A hard assertion of a project's own AssertJ throws where it describes a group

Difficulty: Medium

With `--assertj-from-source-path`, a failing `assertThat(list).contains(..)` of a test class without soft assertions
throws `ArrayIndexOutOfBoundsException` in place of AssertJ's message: `GroupTypeDescription` reads
`Thread.getStackTrace()[5]`, which answers no frame there (measured 2026-12-31). A program with soft assertions gets six
frames and the right message (`.kb/java-frontend.md`, "Soft assertions").

And `src/test/resources/java-spec.yaml` is 3.14 MB, some 10,000 characters below the 3,145,728 code points its reader
takes: the next few cases fail every test that reads it.

## Plan

1. The frames wherever the program's own AssertJ is read, soft assertions or not. Every check whose failure describes a
   group (iterables, arrays, maps, in any order, exactly, by a condition), against a JDK on the four backends. A program
   that is no test, and a test with the library's AssertJ, stay byte-identical.
2. Room for the cases of `java-spec.yaml`: the reader's limit raised at the one place that makes the reader for every
   test, or the file split by its groups, whichever leaves the readers one path (`JavaSpecE2eTest`, `JavaLoweringTest`).
