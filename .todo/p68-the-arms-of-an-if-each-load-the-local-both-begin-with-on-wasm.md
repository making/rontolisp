# The arms of an `if` each load the local both begin with, on wasm

Difficulty: Medium

`WasmFrameParams` hands a frame the value STORED in front of it. Where the local holds its value from further up,
nothing is stored there, and each arm begins with a `local.get` of its own:

    <condition> (if (result eq) (then local.get 5 ...) (else local.get 5 ...))
    local.get 5 <condition> (if (param T) (result eq) (then ...) (else ...))

Counted 2026-12-25 in the text of the modules (an `if` with an `else`, no parameter, the same `local.get` first in
both arms), at 2 B each; a block type that is an index instead of one byte takes up to 1 B of it back:

| module | raw | `if`s | such | at most |
| --- | --- | --- | --- | --- |
| hello-clack, `--optimize=size` | 514,981 | 11,600 | 1,132 | 2,264 |
| hello-clack, default level | 1,128,322 | 24,973 | 4,732 | 9,464 |
| spring-di, `--optimize=size` | 1,188,385 | 23,106 | 2,134 | 4,268 |

One source is the dispatch on a sequence's kind around a scan: the scan's cursor takes the list's own local, so there
is no store to hand on (+4 B a site at the default level, `.kb/do-return-block.md`).

Plan: a second kind of entry in `WasmFrameParams`: the load in front of the condition, where the condition does not
assign the local; the type a module takes on is weighed as it is for a store. Count first what the block type's index
costs per site: a site whose type is past 63 saves 1 B, one that needs a new type maybe nothing.

Exit: the modules of the table smaller, no module of the size report larger, the same output on Preview 1 and the
component.
