# `(eq x t)` and a boolean tested through its object cost a call on wasm

Difficulty: Medium

1. `WasmEmitHelper.tryEmitDirectComparison` compares with a quoted symbol or nil in place, and with `t` through the
   general comparison. An experiment comparing with `t` as with a quoted symbol, by the string-table offset, P1 raw at
   the default level / `--optimize=size`, 2026-12-25:

   | program | now | in place |
   | --- | ---: | ---: |
   | `(eq x t)` alone, three small programs | 732 / 752, 2,068 / 2,002, 941 / 853 | 692 / 700, 857 / 848, 878 / 856 |
   | httpbin (size) | 119,875 | 119,938 |
   | hello-clack (size) | 532,317 | 531,684 |
   | httpbin-ningle (size) | 1,086,107 | 1,083,352 |

   `ref.eq` with the global that holds `t` is not enough: a `T` made elsewhere is another reference of the same offset.
2. `(if (typep x '(or a b)) ..)` and its like box the i32 they hold into `t` or nil and test that: a call, then
   `ref.is_null`, where `i32.eqz` does, or nothing after another `i32.eqz`. Sites: httpbin 7, httpbin-clack 17,
   httpbin-ningle 36, at 3 to 4 B each.

Plan: (2) first, where the test position is compiled; it can only shrink. Then (1), in place at the default level; at
the size level out of line, or chosen by the number of sites, so that httpbin does not grow.

Exit: no module of the size report, the Workers or the ci-spec larger, the answers of the four backends unchanged.
