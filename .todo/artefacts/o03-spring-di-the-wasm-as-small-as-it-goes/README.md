# spring-di's default level: what the speed paths weigh and cost

What `.kb/optimize-dead-code-elimination.md`, "The size level's calls, measured at the default
level", was measured with, 2026-12-24 at `5405e370a` (wasmtime 51.0.0, wasm-tools 1.263.0).

| File | What it is |
| --- | --- |
| `tools/sdi.sh`, `tools/worker.sh` | spring-di and hello-mvcfn-spring's Worker by the CLI, their bytes and `gzip -9 -n` |
| `tools/census.py DUMP` | the speed paths' idioms counted in `wasm-tools dump MODULE` (reads `tools/dumpfn.py`): sites, bytes, bytes a site |
| `tools/bcompile.sh`, `tools/btime.py` | the programs of `bench/` compiled and precompiled under a tag, then their CPU (user + sys) over N rounds with the tags taken in turn: the least and the median |
| `bench/FieldBench.java` | slot reads through `this` and through another reference |
| `bench/IntBench.java`, `bench/IntSmall.java`, `bench/IntBig.java` | trusted 32-bit reads, small and past the i31 range, and their boxes; each kind's loop alone |
| `bench/NullBench.java`, `bench/NullBench2.java` | dereferences no test proved: a method on a ring's node, a string's length and character; `cold` holds the sites that make a shared test pay |
| `bench/ArithBench.java` | `double` and `long` loops (a Java program's register sites are fallbacks: this loop reaches none) |
| `bench/Macro.java` | `HashMap`, `ArrayList`, a sort, `TreeMap`, `StringBuilder` |
| `bench/Wrong.java` | receivers a body is not written for: a method reference's null, an unchecked cast's string, reflection's null and wrong class (the JDK's lines: `6`, `npe of a method reference`, `cce of a cast`, `cce of a call`, `6`, `npe of invoke`, `iae of invoke`) |

The five calls were switched on by system properties in a build of its own (a reader's call
where `WasmStructAccess.accessDefun` answers, `_fx_val` and `_int_new` where
`speedTradesEnabled` is asked in `emitTrustedUnbox` and `emitBoxI64FromSlot`,
`WasmNullTests`, `WasmCheckedReads` and `WasmBracketedCalls` at every level in `shakeCore`):
never a build that shipped.

Every timed program prints the JDK's line on wasm at each setting (`bench/Wrong.java`'s lines:
`.kb/java-frontend.md`, "A field read through this"). CPU, the least of the runs
(the baseline 1.000): `FieldBench` readers as calls 1.199, the declared read 0.830;
`IntBench` the read as a call 1.520, the box 1.088; `NullBench` 0.983, `NullBench2` 1.024
(median 1.084); `ArithBench` the register's call 1.020; `Macro` each alone 0.91-0.99, all five
1.154, `--optimize=size` 1.923. The boxed arm of a trusted read as a call
(`am.ik.wasm.WasmBoxedReads`, with the fold's two rules): `IntSmall` 0.947, `IntBig` 1.093 (median
1.116, of 21), `IntBench` 1.047, `Macro` 0.920 (median 1.025), `NullBench` 1.014 (median 1.049, of
15), `NullBench2` 0.949, `FieldBench` 0.963.
