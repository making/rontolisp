# rlrun's tcp loopback test races another test's flush

Difficulty: Low

`tcp::tests::a_loopback_connection_carries_bytes_both_ways_and_ends_at_the_close`
(`rontolisp-native/runner/src/tcp.rs`) failed once in `build.sh --test` (2026-12-01, at
87c698a97): `the writes wait in the buffer`, left 1, right 7. It passed in 15 runs of the whole
binary and 10 of `tcp::` alone after.

Likely cause: `flush_all()` sends every connected socket's buffer before any wait, and the
socket table is process-wide; a test running in parallel that waits flushed this test's
client between its write and its assertion. Confirm by forcing the interleaving (a
second thread calling `flush_all` between the writes), then make the test independent of
other tests' waits (a lock the socket tests share, or assert what is sent rather than what
is still buffered), without changing what the runner does.
