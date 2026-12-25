# The dispatch of a run-time slot name has an arm a class and slot

Difficulty: Medium

`slot-value`, `(setf slot-value)`, `slot-boundp` and `slot-exists-p` with a computed name call a function generated
over the program's layouts (`LispMacroExpander.runtimeSlotValueDefuns`, `runtimeSlotValueSetDefuns`,
`runtimeSlotBoundpDefuns`, `runtimeSlotExistsPDefuns`). `slot-boundp`'s has an arm a class and in it one a slot; the
others have an arm a name or a class.

The test of a name, `(member n '(NAME))`, is a loop over a list no more on wasm: a `member` over literal symbols in a
test is a comparison of ids, wherever a program or a library writes it (`.kb/optimize-dead-code-elimination.md`, "A
test is compiled as a test, not as a value"; hello-clack's Worker 461,835 -> 420,181 B, httpbin's 111,745 -> 106,030).
On the JVM it is one. What is left in hello-clack's, code bytes at `--optimize=size`, 2026-12-25:

| functions | bytes |
| --- | ---: |
| `%SLOT-BOUNDP-RUNTIME`, `%SBR-*` | 7,900 |
| `%SLOT-VALUE-RUNTIME`, `%SVR-*` | 1,256 |
| `%SLOT-VALUE-SET-RUNTIME`, `%SVW-*` | 1,221 |

httpbin's Worker has 1,904 of them.

Plan, the smaller of the two:

1. `slot-boundp`'s dispatch by name first, as `slot-value`'s is: a name has one index in most classes that declare it, so
   its arms are the names, and a chain over them is a search (`NameDispatch`).
2. An instance's layout record holds its slots' names in order (`WasmInstanceLayouts`), which the arms spell out again:
   one primitive that answers a name's index in the record, a loop of some 100 B, read by all four accessors, with
   `:allocation :class` slots and an ambiguous access kept as arms. All four backends.

Exit: no program larger (size report, the Lisp Workers, one with one class that asks one name, a ci-spec sample at the
default and the size level), a run-time `slot-value` in a loop no slower, the answers of the four backends unchanged,
the numbers in `.kb/`.
