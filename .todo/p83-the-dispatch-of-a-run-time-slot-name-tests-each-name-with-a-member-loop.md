# The dispatch of a run-time slot name tests each name with a member loop

Difficulty: Low

`slot-value`, `(setf slot-value)`, `slot-boundp` and `slot-exists-p` with a computed name call a function generated
over the program's layouts (`LispMacroExpander.runtimeSlotValueDefuns`, `runtimeSlotValueSetDefuns`,
`runtimeSlotBoundpDefuns`, `runtimeSlotExistsPDefuns`). A clause tests the name with `(member n '(NAME))`, for one name
as for several; `runtimeSlotBoundpDefuns` has one such clause a slot of every class. On wasm each is the walk of a
one-element list written out in place, with the global of its list: 55 to 66 B where a comparison of symbols is about 8.

Measured 2026-12-25 in the finished modules (`size-report`'s Worker builds, raw):

| module | the module | one-name loops | their bytes |
|---|---:|---:|---:|
| hello-clack | 461,815 | 514 | 33,260 |
| hello-ningle | 1,007,019 | 977 | 64,646 |
| httpbin | 111,614 | 79 | 4,334 |

Step 1 as a prototype, hello-clack alone, raw / `gzip -9`: 459,193 / 197,106 -> 424,868 / 192,528. Its answers were
not compared.

Plan:

1. A clause of one name is `(eq n 'NAME)`: `n` is the symbol `slotNameNormalizedDispatchDefuns` interned, and `eql` of
   symbols is `eq`. Six call sites of `mvCall(LispNames.MEMBER, n, quotedSymbolList(..))`.
2. Then whether `slot-boundp`'s dispatch is smaller by name first, as `slot-value`'s is: a slot name several classes
   share is one clause, its classes the inner test.
3. Whether a `member` / `assoc` by a one-element literal list is worth the same rewrite wherever a program or a library
   writes it (`LispMacroExpander.expandMember`): its value is the tail, so only where it is a test.

Exit: no program larger (size report, the Lisp Workers, a ci-spec sample at the default and the size level), the
answers of the four backends unchanged, the numbers in `.kb/`.
