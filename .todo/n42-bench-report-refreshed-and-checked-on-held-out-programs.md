# n42. bench-report refreshed and checked on held-out programs

Difficulty: Low

`bench-report/results/benchmarks.md` was measured 2026-09-04 while `size-report` is updated daily, and the
same ten programs in `bench-report/programs` are the ones performance work is tuned against, so a
gain there may not carry to other code.

- Re-run `bench-report/measure.sh` and commit the results.
- Add a small held-out set (programs written after a tuning change, not used while tuning) and
  report it separately, so a change is judged on code it was not fitted to.
- Consider running the report on a schedule like size-report; record its run time first.
