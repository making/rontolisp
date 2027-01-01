# A compiled `file-write-date`, or an `open` with an existence option, fails on a file stream

Difficulty: Medium

A file stream is a pathname designator (`.kb/pathnames.md`, "A file stream is a pathname designator"). Measured
2027-01-01, each form after `q.txt` is written:

| form | interpreter, SBCL 2.2.9 | JVM | Preview 1, component |
| --- | --- | --- | --- |
| `(let ((s (open "q.txt"))) (close s) (integerp (file-write-date s)))` | `T` | `ClassCastException` (`Object[]` to `String`) | traps |
| `(let ((s (open "q.txt"))) (close s) (with-open-file (u s :if-does-not-exist nil) (read-line u)))` | the line | the same | traps |

`(open s)` and `(with-open-file (u s) ...)` answer on all four.

## Plan
`LispMacroExpander.coercePathArg`, which both sites unwrap their path with (`coercePathArgWhenGated` of the two
expression compilers; `existenceProbe`), takes the namestring of a pathname instance alone. Take a stream's too, where
one can arrive (`pathMayTakeStream`), so that a program whose paths are strings keeps its bytes.

## Gate
Both forms answer on all four, in ci-spec `pathname-of-a-file-stream`; every size-report row byte-identical.
