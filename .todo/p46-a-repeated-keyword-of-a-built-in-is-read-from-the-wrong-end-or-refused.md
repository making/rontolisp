# A repeated keyword of a built-in is read from the wrong end by the interpreter, or refused

Difficulty: Low

Where a keyword stands twice, the leftmost pair counts (CLHS 3.4.1.4). The compiled backends do that; the
interpreter's built-ins take the last in five operators and refuse it in a sixth. Measured 2026-12-24,
the JVM and wasm-GC alike:

| Form | Interpreter | Compiled |
| --- | --- | --- |
| `(apply #'position 2 '(1 2 2) '(:start 2 :start 0))` | 1 | 2 |
| `(apply #'find 2 '(1 2 2) '(:start 3 :start 0))` | 2 | nil |
| `(apply #'make-array 2 '(:initial-element 1 :initial-element 2))` | `#(2 2)` | `#(1 1)` |
| `(apply #'fill (list 1 2 3) 0 '(:start 1 :start 0))` | `(0 0 0)` | `(1 0 0)` |
| `(apply #'replace (list 1 2 3) '(7 8 9) '(:start1 1 :start1 0))` | `(7 8 9)` | `(1 7 8)` |
| `(apply #'reduce #'+ '(1 2 3) '(:initial-value 10 :initial-value 20))` | refused | 16 |
| `(reduce #'+ '(1 2 3) :initial-value 10 :initial-value 20)` | refused | refused at compile time |

SBCL answers the last two 16. Right on the interpreter already: `count`, `remove`, `substitute`, `member`,
`assoc`, `sort`, `search`, `mismatch`, `make-list`, `make-hash-table`, `string=`, `parse-integer`, `union`,
and `position` and `remove` in call position.

Where: `LispEvaluator.positionScanValues`; `Environment`'s `make-array`, `fill` and `replace`
(`firstKeywordValue` and `requireBuiltinKeywords` are the right readings beside them); the shape
`LispMacroExpander` accepts for `reduce` (`(reduce fn list :initial-value init)` alone).

Plan: the table's rows in one ci-spec case (the four backends), then the reads. Check the other keyword
operators of the interpreter with the same probe: `position-if`, `find-if`, `make-string`, `open`,
`adjust-array`, `write-string`, `read-sequence`.
