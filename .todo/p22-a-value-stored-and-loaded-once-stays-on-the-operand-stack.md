# A value stored and loaded once stays on the operand stack

Difficulty: Medium

`P; local.set A; Q; local.get A`, where Q leaves the operand stack as it is and the load is the only one the
store reaches, is `P; Q`: the store and the load go, two bytes each. `WasmLocalSink` moves P to the load, so
only a P that nothing in Q can change, and only for a local stored once: the result of a call stays in its
local, and so does a value in a slot the merge gave to others.

Counted in finished modules by the liveness of every local, 2026-12-24, the Workers at `closed`, behind the
stores no path reads (`.kb/optimize-dead-code-elimination.md`, "A store no path reads"):

| module | sites | bytes |
| --- | ---: | ---: |
| hello-servlet's Worker | 81 | 324 |
| hello-mvcfn `-Pspring`'s | 219 | 876 |
| rest-controller's | 590 | 2,360 |
| spring-boot-webmvc's | 1,278 | 5,112 |
| spring-di at `size` | 726 | 2,904 |
| the ci-spec corpus at `size` | 9,645 | 38,580 (1.04 %) |

Nothing was rewritten: what the rules behind it make of the bytes, and whether the engines take a value under
a call as well as one in a local, is not known.

Plan:

1. Failing rows first, in `WasmFrameEndsTest#stores`: Q a statement call, Q with a frame a branch leaves, a
   second load on another path (stays), a load in a handler that Q's call reaches (stays), a store in Q
   (stays), a local that is never null.
2. In `WasmFrameEnds`, whose `WasmBodyTree` has the heights: Q is the nodes of one frame between the two, none
   reaching below the value (`Node.least`), the load at the height the store left. Whether another load is
   reached: `WasmLocalFlow.stores` with the pair's own load left out, one number a pair, so several solutions
   where one local has several pairs.
3. The bound on what stands under a call that `WasmOperandOrder` keeps ("The order of the operands") holds here
   too.

Exit: no module of the Workers, the components and the corpus larger, the same answers on the four backends,
the first request under node 24 no slower.
