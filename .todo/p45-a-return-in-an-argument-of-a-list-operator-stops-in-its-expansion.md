# A `(return)` in an argument of a list operator stops in the operator's own expansion

Difficulty: Medium

`(block nil (list :inside (member (return 7) l)))` is 7 (SBCL): the `(return)` leaves the program's
block. The expansions that bind an argument inside their own `do` or `dolist` put it under that loop's
nil block, and the call answers the value instead, silently: `(:inside 7)`. Measured 2026-12-24, every
row 7 on SBCL:

| Operator, the argument holding `(return)` | Interpreter | JVM, wasm-GC |
| --- | --- | --- |
| `member` item, list; `assoc` item, list; `member-if`, `assoc-if` list | 7 | the call's value |
| `every`, `some`, `notany` list; `pairlis` data; `butlast` list | 7 | the call's value |
| `rassoc` item, `count` item | the call's value | the call's value |
| `intersection`, `set-difference`, `subsetp` second list; `map` sequence | the call's value | the call's value |

Right on all of them: `position`, `find`, `remove`, `substitute`, `reduce`, `sort`, `search`, `mismatch`,
`mapcar` and its family, `union`, `adjoin`, `append`, `nconc`, `subseq`, `getf`, `remf`, `dolist`, `do`.

Plan:

1. A row per operator, failing first: the ci-spec case of the `getf` arguments is the shape, or a fixture
   the interpreter, JVM and wasm test classes share (`PropertyListFixture`).
2. In `LispMacroExpander`, the argument bindings in a `let` around the `do`, as `expandGetf` has them
   (`.kb/getf-runtime.md`); the interpreter's rows come from the expansions it shares.
3. Sizes: `member` and `assoc` stand in most modules. No module of the size report larger raw, or the
   nil block of the expansion under a name a program cannot spell instead
   (`.kb/do-return-block.md`).

Exit: the table 7 on the four backends, `.kb/do-return-block.md` with the rule for a new expansion.
