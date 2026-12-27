# An `assert`'s condition datum prints its slots, not its report, when compiled

Difficulty: Medium

Probed 2026-12-27 on the four backends (the interpreter says what SBCL 2.2.9 does), each form the
only signal of its program, `(princ-to-string c)` of the condition:

| form | SBCL, interpreter | JVM, Preview 1, component |
| --- | --- | --- |
| `(assert x () 'type-error :datum 1 :expected-type 'symbol)` | `The value 1 is not of type SYMBOL` | `#<TYPE-ERROR :DATUM 1 :EXPECTED-TYPE SYMBOL ...>` |
| `(assert x () 'simple-error :format-control "x is ~a" :format-arguments (list x))` | `x is NIL` | `x is ~a` |

A `(error 'type-error ...)` elsewhere in the program makes both right.

## Where

`LispMacroExpander.ConditionTagScan.walkCons` counts the classes a program can construct. It reads
through the expansion of `check-type`, `ccase` and `ctypecase`, and of the operators in
`CONDITION_SIGNAL_FAMILY`; `assert`, whose expansion holds an `(error datum ...)`, is in neither.

## Plan

1. Scan `(error datum argument...)` where the `assert` has a datum, and nothing where it has none:
   its message is a literal (`macro/WrittenReports`).
2. A computed datum makes the scan bail and every class constructible, so bytes grow where a
   program has one: record raw and gzip -9 for hello-clack, hello-ningle and spring-di before and
   after. A datum that is a string literal must leave the module's bytes alone.
3. Pins: the constructible tags in `LispMacroExpanderTest`, beside its `check-type` rows (the
   ci-spec corpus is one program, whose other signals hide this). Run both forms on the four
   backends.
