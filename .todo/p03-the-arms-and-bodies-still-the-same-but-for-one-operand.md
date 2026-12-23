# A served Java program's dispatches: the arms still the same but for one operand

Difficulty: Medium

Raw bytes first: a lever that grows a module is not made; the corpus (the Java examples,
size-report, ci-spec) and the Workers with each, the answers the same on the four backends.
The functions the same but for a global or a callee, and the environment parameter a callee kept
for its slot, are done: `.kb/optimize-dead-code-elimination.md`, "Functions the same but for their
operands, one body" and "The single-call-site move". A module whose function values pass the
table's 20,000 slots keeps its ladders: its instance has no room for more (same file, "Trap: an
instance of 1 MiB").

## Left, measured 2026-12-23 on `spring-boot-webmvc`'s Worker of 3,552,199 B (computed, not built)

1. **A constant pushed to one callee**, the largest: 1,420 arms of 14,042 B are
   `i32.const K; return_call F`, 13,036 B of them in 38 groups of eight arms and more (the
   largest 233 arms and 2,330 B, the next 112 and 1,008). The constants are no function of the
   key (a run of keys with one step is some three arms long), so K is read from a table in the
   data by the key: at most some 10 KB. The table must stand in front of `WasmDataPack.pack`,
   where the arms are ladders still (`WasmTabledArms` runs behind it), and the linear memory's
   first free byte (`HEAP_PTR_ADDR`'s seed) moves up by it. gzip grew each time arms became slots.
2. **An arm that hands on a function's reference** (`ref.func X; return_call F`): 132 arms of
   `%class-annotations%placed` and its `%2`, 1,188 B over 266 keys. X in the table of functions
   at the key and one arm reading it by `table.get`: some 0.3 KB, and most of the machine code
   the two are at the first `GET /`. A cast of three bytes where F's parameter is of a function
   type. `am.ik.wasm.WasmTabledArms` holds the table.

## Exit

Each lever made where no module grows, or its cost on the corpus recorded in
`.kb/optimize-dead-code-elimination.md`.
