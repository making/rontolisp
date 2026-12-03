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

## members/ (2026-12-03, JDK 25.0.5.1)

Probes written here, each with what a JDK printed (`java X.java > X.jdk.txt`); every rule the
library took from them is a line of `java-spec.yaml`, which the JDK leg asks again.

| Probe | What it asks | What the library took from it |
|---|---|---|
| `Div.java` | `Duration.dividedBy(long)` and `dividedBy(Duration)`: a grid of 15 durations by 14 numbers and by each other, then 400,000 seeded draws against a candidate rule | The rule: the nanoseconds as one integer divided toward zero (0 of 435 grid lines and 0 of 400,000 draws differ); by one, the duration itself; the words `Cannot divide by zero`, `Exceeds capacity of Duration: ` and the quotient, `Division by zero`, `Division undefined` (0 by 0), `Overflow`, a null `divisor` |
| `Rel.java`, `RelFlags.java` | The flag `<` of a format specifier: which argument it takes after each kind of specifier, beside an index, after `%n` and `%%`, with no arguments, across two calls of a `Formatter`; the text a `MissingFormatArgumentException` names | The argument the specifier before took, whatever index is written beside the flag (`%1$<s` is `%<s`); the specifiers with no index count on apart; `%n` and `%%` take none and change nothing; nothing before it is `Format specifier '%<s'`. Not taken: the flags in a JDK's order in that text (`- # + space 0 , ( <`, an index after them), `<` on `%n` and `%%` refused |
| `Use.java`, `Use2.java`, `Use3.java` | `Matcher.usePattern`: what is kept (the position, one further after an empty match; the region and its bounds; `hitEnd`, `requireEnd`; the append position; `hasMatch`, `start()`, `end()`) and what is lost (every group, `group()` and `start(0)` included); a null pattern. `namedGroups()` of a pattern, a matcher and a match result: a new map nothing changes at each call, the empty one `Map.of()`'s; the defaults of `MatchResult` over a program's own `namedGroups()`; which refusal a snapshot with no match gives a missing name (the name's) | All of it, but: `toMatchResult()` after `usePattern` (a JDK throws `StringIndexOutOfBoundsException`), the one empty map, a null asked of the map |
| `After.java` | Where `replaceAll` and `replaceFirst` leave a matcher | Nothing: the text variants leave it reset, a JDK's where the last search ended (`deviations.md`); after a search past the end that followed an empty match a JDK's `hasMatch()` is `true` |
| `Empty.java` | `Collections.EMPTY_LIST`, `EMPTY_SET`, `EMPTY_MAP` | The objects `emptyList()`, `emptySet()` and `emptyMap()` answer |
| `Cases.java` | `String.toUpperCase` and `toLowerCase` against `Character`'s, every code point; a sigma at a word's end | Nothing (measured for the todo): 102 code points to several characters in upper case, one in lower case, a final sigma by the cased letters around it |

## sizes/ (2026-12-03, wasmtime 51.0.0, JDK 25.0.5.1)

"before" is the tree at `6029e9460`, "after" this work; wasm (Preview 1) / component / JVM
class, B.

| Program | before | after |
|---|---|---|
| `SzFormatD.java`, `String.format("%d items", n)` | 154,336 / 156,521 / 171,507 | 122,295 / 124,496 / 128,874 |
| `SzPrintf.java`, `printf("%s has %d%n", ..)` | 154,484 / 156,648 / 171,753 | 122,429 / 124,619 / 129,120 |
| `SzFormat.java`, `%d` and `%.2f` | 154,352 / 156,537 / 171,524 | 131,798 / 133,980 / 136,991 |
| `SzFormatE.java`, `%e` and `%10.3f` | 154,402 / 156,587 / 171,644 | 131,848 / 134,030 / 137,111 |
| `SzDouble.java`, a double concatenated | 23,336 / 25,502 / 33,647 | 22,622 / 24,789 / 32,929 |

Functions of `SzFormatD.wasm` (`-Drontolisp.wasm.debug-func-sizes`): `%java-format-to` 9,549
-> 5,319 B, `%java-format-one` 6,098 -> 2,021, `%java-format-sign` 2,386 -> 137,
`%java-double-string` 1,275 -> 205, `%java-find-char` 367 more; a double's digits
(`%java-fixed-digits-scaled` 8,047, `%java-scientific-digits` 5,889 and what they call)
gone. `scans.lisp` and `calls.lisp` hold one sequence function a defun: `position`
474 B, with `:start` 359, `find` 558, `parse-integer` 2,175 and 2,186; `count` 220,
`remove` 161, `member`, `search`, `string=` and `reverse` 74 to 83 (`.todo/n77`).
`SzDoubles.java` prints fourteen doubles and floats: a JDK's lines on the four backends.
`FmtSpeed.java` on the interpreter (load 70, three runs in turn): 20,000 formats of four
specifiers 6.9 to 8.0 s before, 6.0 to 6.5 s after; of two doubles 6.6 to 9.0 -> 5.0 to
5.5 s; 100,000 doubles' texts 2.4 to 3.3 -> 1.8 to 2.3 s.

## fuel/ (2026-12-03, wasmtime 51.0.0)

`fuel.sh` finds the least `wasmtime run -W fuel=N` that completes, to 0.1 %. "before" is
this work with the wasm backend's four classes of `6029e9460`.

| Program | before | after |
|---|---|---|
| `bench/HeapFuel.java` (20,000 adds and polls) | 146.4 M, 65,814 B | 132.3 M, 65,732 B |
| `sift.lisp` (ten heap sorts of 2,000) | 79.4 M, 12,476 B | 70.8 M, 12,447 B |
| `boxed.lisp` (3,000 walks of a list of 1,000 into a declared slot) | 110.0 M | 92.0 M |
| `GetFuel.java` (`list.get(i) + map.get(i)`, string compares) | 217.8 M, 106,369 B | 206.5 M, 106,186 B |
| `B64.java` (300 rounds of Base64 both ways) | 258.3 M, 104,403 B | 256.0 M, 104,351 B |
| `WalkFuel.java` (an `ArrayList`'s iterator, 400,000 elements) | 101.4 M, 58,194 B | the same bytes |

The start-up is 16.8 M. `bench/Heap.java` at load 90, in turn: 3.82 to 4.00 s -> 3.12 to
3.34 s. Variants measured and not kept (`.kb/wasm-unboxed-locals.md`, "The exact
flavour"): every declared binding and parameter with its subscripts raw uses, `HeapFuel`
124.4 M and `WalkFuel` 108.6 M; that with an assigned box a boxed use, 124.4 M and 101.4 M
but `B64` 258.5 M; every declared would-be dual local exact, `B64` 259.3 M.
