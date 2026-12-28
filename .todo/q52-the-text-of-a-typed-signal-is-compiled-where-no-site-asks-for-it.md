# The text of a typed signal is compiled where no site asks for it

Difficulty: Low

`%signal-text` (`LispMacroExpander.signalTextDefun`) renders a fallback that is a cons, the
`(type initarg value ...)` list a typed signal of a class without a report builds. Where no site builds one
(`buildsSignalledInitargs` answers no) the arm stays, as `Condition of type C was signalled.`, with a second copy of
`conditionTypeName`. Read on 2026-12-28, no other fallback is a cons there: a typed signal's is that list or a text,
and `(error c)` concatenates its own.

Measured 2026-12-28, Preview 1, `--optimize`, raw / `gzip -9`, with the arm left out where the scan answers no:

| program | now | without the arm |
|---|---|---|
| `examples/console/error-handling.lisp` | 20,507 / 10,234 | 20,366 / 10,166 |
| ci-spec `a-handler-signals-the-condition-it-holds-again` | 28,230 / 13,228 | 28,181 / 13,192 |

The first was 20,424 / 10,209 while its `(error 'some-other-error)`, a clause of a `typecase`, was read as a signal
and so chose the text the program's own printer writes.

## Plan

1. Show for every site that builds a message operand (`signalText`; its readers are `conditionReportFallback`'s callers
   in both code generators and the interpreter) that none hands a cons where `buildsSignalledInitargs` says no: a
   wrong answer is a list taken for a string.
2. Leave the arm out there. No program of the ci-spec corpus, `examples.yaml` and the size report may grow, and what
   they print stays.
3. Pin with the uncaught reports of ci-spec's `standalone:` list and `LispMacroExpanderTest`.
