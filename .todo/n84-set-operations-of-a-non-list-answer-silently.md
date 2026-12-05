# n84. Set operations of a non-list answer silently

Difficulty: Low

Measured 2026-12-05 on all four backends (each the same): `(union '(1) 5)`, `(intersection 5 '(1))`,
`(set-difference 5 '(1))` and `(subsetp 5 '(1))` answer without an error. SBCL 2.2.9 signals a
`type-error` for each. `(union 5 '(1))` signals `MEMBER: The value 5 is not of type LIST` here (the
walk is `member`'s), where SBCL names `SEQUENCE`.

Decide one contract (operator and type; `.kb/error-handling.md`, "A wrong-type argument names its
operator", the list-walk rule "checked where it ENDS") and pin it on all four backends, test first:
extend `WrongTypeArgumentFixture` (its rows for `union`/`ldb`/`character` are the neighbours). Check
the remaining set operations (`set-exclusive-or`, `nunion`, `nintersection`, `adjoin`, `pushnew`)
in the same pass.
