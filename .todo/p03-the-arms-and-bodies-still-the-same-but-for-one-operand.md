# A served Java program's dispatches: the arms and bodies still the same but for one operand

Difficulty: Medium

Filed 2026-12-23 with what the rounds on a first request's bodies measured and did not make.
Raw bytes first: a lever that grows a module is not made; the corpus (the Java examples,
size-report, ci-spec) and the Workers with each, the answers the same on the four backends.

## Measured (2026-12-23, `spring-boot-webmvc`'s Worker of 3,851,153 B; computed, not built)

The arms of its `br_table`s are counted by operand in `.kb/startup-image.md`, "The first
request" ("The arms still the same instructions but for one operand"). Its functions the same
but for constants: 58 groups, 3,054 functions, 43.9 KB, most of them type tests called at
some 9,250 places, where a merged body costs more than it saves; but for the global they
read: 29 groups, 1,315 functions, 22.4 KB.

## Levers

1. **An arm that hands on a function's reference** (`ref.func X; ref.func X; return_call F`):
   128 arms of `%class-annotations%placed` and its `%2`, some 12 B each. X in the table of
   functions at the key and one arm reading it by `table.get`: some 1.1 KB, and most of the
   34,620 B of machine code the two are at the first `GET /`. A cast of three bytes where F's
   parameter is of a function type. `am.ik.wasm.WasmTabledArms` holds the table.
2. **A constant pushed to one callee**: `%jdk-tests`' 80 arms (`i32.const K; return_call F`)
   some 0.5 KB, the 158 stubs behind `%class-uses%placed`'s slots (13 B each with the slot)
   some 1.9 KB, as a table of the constants in the data read by the key. It must stand in
   front of `WasmDataPack.pack`, where `WasmTabledArms` has not run yet; gzip grew each time
   arms became slots.
3. **Copies of a member's constant array**: 189 functions of 25 B the same but for the global
   they read; one body taking the global's value, some 3 KB (each call pushes the value).
4. **`%java-array-is(x, G, nil)`**: 210 functions of 14 B the same but for the global.
5. **A callee without its environment parameter** is a function appended to pass the others
   on: some 350 of Boot's 1,701, nine bytes each (`WasmUnusedParams` keeps the parameter where
   at most one other call pushes a null for it).
6. **A module whose function values pass the table's 20,000 slots keeps its ladders**: Boot's
   component at `size`, 225 dispatch functions of 416,492 B of 15,054,984. The slots are the
   pooling allocator's (`WasmTabledArms.MAX_SLOTS`); the keys of the one-argument callees
   alone, or a second level behind the table, are not measured.

## Exit

Each lever made where no module grows, or its cost on the corpus recorded in
`.kb/optimize-dead-code-elimination.md`.
