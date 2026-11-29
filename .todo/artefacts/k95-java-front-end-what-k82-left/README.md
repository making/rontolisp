# k95 artefacts

Programs written here; run 2026-11-29 under wasmtime 51.0.0, the JVM backend and JDK 25.0.5.1
(`javac -d jdk X.java && java -cp jdk X`). "before" is the tree at `a77a9eea9`, "after" with
`WasmIntFusionCompiler.readsBoxedElements` and `DeclaredIntegerTypes.usedRaw`. Fuel is the
least `wasmtime run -W fuel=N` that completes, to 1%.

## bench/

| Program | before | after | JVM backend | JDK |
|---|---|---|---|---|
| `Heap.java` (1,000,000 adds and polls) | 1,617-1,645 ms | 1,434-1,447 ms | 1,742-1,929 ms | 487-529 ms |
| `HeapFuel.java` (20,000) | 154,281,981 fuel | 146,471,434 fuel | | |
| `Cmp.java`, `Integer.compareTo` over `Integer[]` | 101-104 ns | 20 ns | 18-20 ns | 6 ns |
| `Cmp.java`, `Comparable.compareTo` over `Object[]` | 133 ns | 36 ns | 20-21 ns | 9 ns |
| `Cmp2.java`, `int x = a[i - 1]` then `Integer.compare` | 104 ns | 21 ns | | |
| `Walk.java`, for-each over `Integer[]` | 19 ns | 12-13 ns | | 3 ns |
| `Walk.java`, `ArrayList` iterator | 51-53 ns | 46-57 ns | | 5 ns |

`Heap.wasm` 65,696 -> 65,089 B, `Walk.wasm` 60,525 -> 60,162 B, `examples/java/shop`
321,439 -> 319,385 B. Lisp benchmarks (`bench-report/programs/`): `fib`, `hash`, `list`
byte-identical; `sort` -70 B, `string` -120 B, `matmul` -4 B, `sieve` -2 B, their fuel the
same to 1%.

## field/

`F0.java` (no store) 2,521 B, `F3.java` (`marks = 3`) 2,555 B, `F1.java` (`marks &= ~4`)
2,912 -> 2,883 B of wasm.
