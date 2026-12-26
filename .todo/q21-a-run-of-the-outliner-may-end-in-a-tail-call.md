# q21. A run of the outliner may end in a tail call

Difficulty: Medium

`WasmOutliner` takes no run that holds a `return_call`, and none that holds a call of its function's
own component of the call graph. spring-boot-webmvc's Worker has 28,393 tail calls among its 240,000
calls, each the end of a run that stops in front of it. Three more kinds of run put no frame more on
any recursion:

1. **One that ends in a tail call**: the function made of it ends in that call, its place is a tail
   call of the function.
2. **One that ends where its function does**, in front of the last `end` or of a `return`: its place is
   a tail call too, and takes the `return` along. Here and in 1 the made function's frame takes the
   place of the function's own, so any call in it may come back.
3. **One whose last call answers all it leaves**: the made function leaves by that call, so that call
   may come back. A last `call X` and a last `return_call X` are one run that way.

`.todo/artefacts/q21-a-run-of-the-outliner-may-end-in-a-tail-call/outliner.patch` does the three
(over `d63bc6e1b`; `spring-javaformat:apply` behind it). Measured with it 2026-12-27, raw / gzip -9:

| module | before | with it |
| --- | --- | --- |
| spring-boot-webmvc's Worker, closed | 2,809,696 / 1,787,592 | 2,800,013 / 1,788,959 |
| spring-di, size | 1,047,558 / 625,746 | 1,043,839 / 626,562 |
| the ci-spec corpus, size | 2,455,325 / 1,104,928 | 2,417,736 / 1,107,111 |
| hello-clack | 346,318 / 174,798 | 345,768 / 175,024 |
| hello-mvcfn (lite) | 170,520 / 95,751 | 170,339 / 95,785 |
| yavi's `Booking`, size | 219,914 / 129,712 | 219,691 / 129,897 |
| `java/shop`, size | 73,120 / 41,447 | 73,126 / 41,494 |

spring-di at the default level 2,105,024 -> 2,102,811. Without the second kind: the Worker 2,800,655,
spring-di 1,044,004, hello-clack 346,140. The corpus prints the same lines, the Worker answers 23
requests as before under node, and a recursion goes deeper (wasmtime, `--optimize=size`): one through
no condition 5,450 -> 7,270 levels, one through a `handler-case` clause 2,520 -> 3,270.

## What is left

1. The patch and its tests. Two of `WasmOutlinerTest` expect a `call` where the place is now a tail
   call; the part of `aRunStandsWhereAFrameMoreWouldCount` that says no run holds a tail call turns
   round. To pin: no such run under a `try_table` of its function (its calls would leave the catch:
   `Fn.guarded`), and a call that comes back in the middle of a run only where the run ends its
   function.
2. Not measured: the time of a loop at the size level and of a miss at the default level, the compile
   (the windows behind a call that comes back are read now), and which modules grow: the Java
   examples, size-report and the corpus at the default level. shop's 6 B are the greedy choice's.
3. Not tried: a run that ends in a `throw`, its place a tail call (1,361 throws in the Worker).
