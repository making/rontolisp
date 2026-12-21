# A callee-merge group at the margin flips with any change of the program

Difficulty: Medium

`WasmCalleeParams.plan` declines a group whose saving is under twice the outliner's estimate
over its members (`.kb/optimize-dead-code-elimination.md`, "The outliner's runs are charged").
The estimate moves with bodies elsewhere in the module. Measured 2026-12-21 on
`rest-controller`'s closed component: a 20-120 B change in `java.lang.Class` (a call added, or a
field) took the seven `HelloController$Members.A$..hashCode()` (281 B each; saved 1,764,
shared 306) from an estimate of 509 to 781, so the group was declined, and the module came out
some 800 B larger than with it merged (2,482,575 -> 2,483,359 and 2,483,447). The Boot
component moved +1.2 KB the same way. Every size check of a small change reads such a flip as
the change's cost.

Plan:

1. Over the Java examples, the Spring Workers and the corpus at `closed` and `size`, log each
   group's saving, shared cost and estimate (a debug property of the pass), and build with each
   group merged and not where the decision is within 2x of the margin: how far the estimate is
   from what the outliner then saves.
2. From that, a charge the module's bytes follow (another factor, the estimate of the runs
   shared with bodies outside the group alone, or both builds for the groups at the margin
   where few).

Keep: no module larger (Java examples, size report, Workers, corpus), wasmtime output the same.
