# n28. `rontolisp test` of Java files: AssertJ's line under each soft failure

Difficulty: Medium

AssertJ ends the message of each failure soft assertions collect, and of each failure of a
group of requirements (`satisfies`), with a line naming where the check was called; the
library's part writes none, and `JavaTestOracle.message` and the corpus's `SoftTest.said`
take AssertJ's lines out (`.kb/java-frontend.md`, "Soft assertions"). A run of tests now
knows the line: each throwable takes the mark of the run's own files where it is made
(`.kb/java-frontend.md`, "A failure's frame"), so `Soft.failed` holds it for every failure it
collects.

What AssertJ 3.27.7 writes, measured under a JDK (`probes/soft/` of the n04 artefacts,
`surefire.out`):

- `at SoftLinesTest.where(SoftLinesTest.java:16)`: the class's binary name without its
  package, the method as javac names it (`lambda$where$0`), and a FILE NAME MADE FROM THE
  CLASS'S NAME, not the frame's: `SoftLinesTest$1.run(SoftLinesTest$1.java:21)`,
  `SoftLinesTest$Inner.check(SoftLinesTest$Inner.java:52)`,
  `SoftLinesTest$Deeper.inside(SoftLinesTest$Deeper.java:63)`.
- The frame is the first outside AssertJ: a check called from the program's main code names
  that code (`MainChecks.check(MainChecks.java:8)`), where the mark names the innermost
  frame of the tests' tree.
- The line follows the message on a line of its own, in place of a line break the message
  ends with; `errorsCollected()` answers the failures with the line in their messages, and
  `assertAll`'s text is made of those (`satisfies`: one line a requirement,
  `lambda$satisfied$0`, `lambda$satisfied$1`).

To decide: whether `errorsCollected()` answers copies (their class, `getCause`, whether
`==` holds against what was collected: probe it), and what a program that names AssertJ
outside a run of tests gets (it has no mark: the natives must answer none there).
