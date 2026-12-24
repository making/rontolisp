# A method `add-method` adds over a `defmethod` of the same specializers is not called

Difficulty: Medium

CLHS `add-method`: a method that agrees in specializers and qualifiers is replaced. The metaobject is, the function the
`defmethod` compiled into the dispatcher is not, so it goes on answering. Measured 2026-12-25, the same on all four
backends (`k` has a primary and a `:before` on `integer` and a primary on `number`; `gf` its metaobject):

| Step | SBCL 2.2.9 runs | Here |
| --- | --- | --- |
| `(add-method gf <primary on integer>)`, `(k 1)` | `:before`, the added one | `:before`, the `defmethod` |
| `(add-method gf <:before on integer>)`, `(k 1)` | the added `:before` | both `:before`s |
| `(remove-method gf <the added primary>)`, `(k 1)` | the primary on `number` | the `defmethod` on `integer` |
| `(remove-method gf <a defmethod's method>)`, a call | the next method | the `defmethod` |

`function`, `t` and a user class do as `integer`; a specializer no `defmethod` has (`string`) is right.

Cause: `LispMacroExpander.dynamicArm` appends the entries of the run-time methods to the `defmethod`s' and
`%dynamic-dispatch` sorts stably, so the `defmethod` stays first between equal keys, and `remove-method`
(`macro/generic-functions.lisp`) leaves a `defmethod` in its compiled dispatcher.

Plan:

1. Failing rows in ci-spec `generic-function-protocol`: the table.
2. A `defmethod` that was replaced or removed is recorded by its key (`%STATIC-KEY`) where `%gf-runtime-methods` sends
   the call down the run-time arm, and the arm leaves its entry out; a later `defmethod` of the key takes the record
   away.
3. `compute-applicable-methods` and `find-method` read the same record.

Exit: SBCL's answers on the four backends; a program outside the protocol is byte-identical, the growth of one inside
it recorded.
