# Callee-merge groups under the floor that pay in Spring modules

Difficulty: Medium

`WasmCalleeParams.plan` charges the outliner's estimate `1 + 1/(k-1)` times and floors a pair
at 64 B, a larger group at 2 B a member (`.kb/optimize-dead-code-elimination.md`,
"Functions the same but for their callees, one body": the charge, what the estimate
predicts). Measured 2026-12-21 against
f27c76b54: the same charge with no floor left the Spring modules much smaller than the floors
do (Boot closed component -13,317 B, Boot Worker -8,724, rest-controller Worker -2,656,
mvcfn-spring Worker -1,811), but `uploads/Uploads.java` (reactor, +53) and `yavi/Booking.java`
(+32, P1 and component) grew: there a group of 48 counted at 0 B cost 103 B, one of 25 at 0 B
54 B, and a pair counted at 19 B (est 60) 59 B. The estimate predicts a pair badly (a pair
estimated at 2 lost 61 in `hello-config/Greeting.java`; six pairs of `logging/App` estimated at
14-56 saved 175-206 more than counted).

Plan:

1. On the groups that flip between the floors and none (per-group flips, as in the kb),
   find what the count misses for a pair (the outliner's later rounds; the locals'
   indices the appended parameters move) and for a group counted near 0 B (per-member
   bytes after the index order).
2. Count those bytes, and lower the floors where the counts then hold.

Keep: no module larger (Java examples, size report, Workers, corpus), wasmtime output the same.
