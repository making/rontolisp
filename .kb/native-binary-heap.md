# The native binary's heap

What collects it, what a compile's starts from and when it grows. The tests bound it
([test-execution.md](test-execution.md), "The binary's memory in a test"), and the Maven
plugin does ([jvm-export.md](jvm-export.md), "The plugin's `wasm` goal").

## The collector

**G1 on Linux** (`--gc=G1`, Oracle GraalVM, Linux only: the `native-g1` profile), the serial
collector elsewhere; either heap may grow to 80% of the memory. Measured 2026-12-14 (64 cores;
the modules the same bytes): `@EnableWebMvc` 151 -> 114 s side by side (three at once, load
8-20), five at once 152-156 s at load 10-19 -> 123-125 s at load 6-14; at `-XX:MaxRAM=` 8 and
16 GB 115-116 s at 2.5-3.1 GB RSS (the serial collector at 8 GB 161 s). Costs: the binary 245
MB against 194; hello 0.02 -> 0.03 s, 45 -> 60 MB; an allocating interpreted loop 25 s either,
94 -> 185 MB at 16 GB (347 MB at 251 GB: G1's first heap is 0.2% of the memory).

## A compile's heap

**A compile (`-o` before any `--`) on Linux runs the binary again** (`cli/CompileHeap`) with
`-XX:MinHeapSize=` 1 GiB, or half of the most the heap may grow to where that is less, and
under G1 with `-XX:GCTimeRatio=1`. Every other run keeps the collector's own heap.

- **They are options of a start**: `RuntimeOptions.set` refuses `MinHeapSize`, `MaxHeapSize`
  and `MaxNewSize` once started, and the three it takes (`MaxHeapFree`,
  `CollectYoungGenerationSeparately`, `MaximumYoungGenerationSizePercent`) left a probe's
  collections as they were. So the process image is replaced (`ProcessProperties.exec`: the
  same pid; its array is the whole vector, the name first -- without the name the first option
  is taken for it; probe 2026-12-11), the vector read off `/proc/self/cmdline`, which keeps the
  `-D` and `-XX:` options main never sees. The second run's marker is `RONTOLISP_COMPILE_HEAP`:
  any value of the user's leaves a compile the heap of a run.
- **The command line's own options follow and count** (probes 2026-12-30): of one option given
  twice the last does, and `-Xms` does before or after `-XX:MinHeapSize=`. The other order
  breaks a start: `-Xms512m` ahead of a floor of 1 GiB is `Incompatible minimum and initial
  heap sizes specified`.
- **`GCTimeRatio` is G1's alone**: the serial collector's binary refuses a start that names it
  (`Could not find option 'GCTimeRatio'`), so the native image asks
  `RuntimeOptions.getDescriptor` (a `-P!native-g1` build runs again with the floor alone).

**Why the ratio.** G1 grows the heap in a pause while collecting takes more than 1 / (1 +
ratio) of the time, a thirteenth by default (Oracle's G1 tuning guide), and gives memory back
at a Remark or a full collection only. A compile's collector takes 3 to 5% in all, but where a
phase builds what it keeps the pauses follow one another, each as long as what it copies,
which a larger heap does not shorten: the Boot Worker's heap went from 1.2 to 9.6 GB in its
first 96 s, and a heap of 2 GB compiles it. No marking starts in a heap that large, so it
filled. At 1 the heap grows when an allocation does not fit. **0 is not less than 1**: it grew
guestbook's heaps as the default does (13.3 and 15.0 GB for the six).

Measured 2026-12-30, the binary before and after, a pair started together, each on 4
processors in a cgroup of 16 GB without swap, load 33 to 57; wall s / CPU s / peak RSS MB, the
same bytes throughout but for the build's clock in the corpus's module:

| | before | after |
| --- | --- | --- |
| hello to wasm | 0.4-0.6 / 0.5-0.7 / 203-215 | 0.4-0.5 / 0.5 / 200-214 |
| a Java hello, closed | 1.9-2.6 / 2.3-3.0 / 451-510 | 1.9-2.6 / 2.4-3.0 / 422-457 |
| `hello-clack`'s Worker | 7.5 / 8.8 / 1,421-1,508 | 6.7-6.8 / 8.0-8.2 / 1,005 |
| `hello-ningle`'s | 26.4-27.0 / 33.1 / 2,698-2,710 | 23.6-25.5 / 29.6-32.1 / 1,211-1,218 |
| `guestbook`'s six compiles at once, their sum | 27.4-28.9 / 100-106 / 17,773-19,153 | 23.7-24.7 / 87-91 / 7,745-7,901 |
| the ci-spec corpus to a class | 136 / 147 / 3,389 | 129 / 149 / 1,685 |
| the corpus to wasm | 154 / 225 / 5,542 | 162 / 268 / 3,069 |
| `rest-controller`'s closed Worker | 140 / 259 / 8,306 | 138 / 286 / 3,379 |
| the Spring Boot Worker (`startup-image=true`) | 277 / 392 / 10,377 | 277 / 424 / 4,077 |
| the same, `-Xmx4g` | 252 / 381 / 4,027 | 256 / 407 / 3,606 |

**Two `rest-controller` Workers at once in one such cgroup**: before, one is OOM-killed at
16,384 MB; after, both end in 158 s, the cgroup's peak 7,190 MB (guestbook's six 13,762 ->
6,100 MB).

The CPU a large compile takes more is concurrent marking (22 to 31 cycles in the place of 0 to
3). On the whole machine (64 processors, 251 GB): hello and the Java hello alike (206 and 688
MB), the corpus 130 / 246 / 5,979 -> 130 / 266 / 5,026, guestbook 20.2 / 126 / 11,283 -> 19.9 /
123 / 7,829, `rest-controller`'s Worker 110 / 261 / 6,138 -> 104 / 315 / 3,186, the Boot one 361
/ 618 / 5,012 -> 349 / 619 / 4,076. Boot's in 8 GB 336 / 493 / 4,764 -> 328 / 513 / 3,649, in 4
GB 336 / 520 / 3,485 -> 349 / 548 / 3,503. The most a heap may grow to is what it was, and the
tightest that compiled still do: guestbook's six in 512 MB each 28 / 103 -> 27 / 103, the corpus
in 1 GB 174 / 333 -> 177 / 337, the Boot Worker in 2 GB 314 / 556 -> 310 / 549.

**Why the floor.** Under the ratio a small heap stays small and is collected over and over: at
no floor, 512 MiB and 1 GiB guestbook's six took 115, 99 and 101 CPU s (5.2, 6.7 and 8.0 GB), a
Java hello closed 3.3, 2.6 and 2.4, the corpus 242, 244 and 225. Half of the bound and not a
quarter: in heaps of 1 GB guestbook's six 21.9 -> 19.4 s and 84 -> 73 CPU s for 3.5 -> 4.4 GB
(the means of five pairs; before, 20.2 s, 76 CPU s and 4.8 GB). At G1's own ratio the floor
gained nothing (2026-12-14: 127 s with it, 122 without). The serial collector gains by it
(2026-12-11): `@EnableWebMvc` 217 -> 170 s at 1.6 -> 2.3 GB, `rest-controller` 144 -> 122 s at
1.2 -> 2.2 GB, a floor of 2 GiB no more.

Not taken:

- **For every run**: an interpreted loop's RSS 94 -> 438 MB at a floor of 1 GiB (242 at 512
  MiB); the ratio takes an interpreted program that fills a table from 5.5-6.3 to 6.6-6.9 CPU s
  for 0.65-0.70 -> 0.49-0.67 GB.
- **A smaller bound** (`-R:MaxRAMPercentage=`, or one `CompileHeap` gives): a compile that
  holds more ends in an `OutOfMemoryError`, and nothing tells before a compile what it holds. A
  quarter of 16 GB is what guestbook's legs grew to; a quarter of 8 takes the Boot Worker
  330 s, 573 CPU s and 2.3 GB; a quarter of 4 is less than the 1.8 GB it holds.
- `-XX:GCTimeRatio=2` (the corpus 3.5 to 4.8 GB, the Boot Worker 4.8) and `=4` (the corpus
  6.6): no sooner. Ratio 1 under a floor of 2 GiB: the corpus at 6% more CPU than before in the
  place of 15 to 19, but 3.9 GB, and the two Spring Workers 0.3 to 0.7 GB more for the same CPU.
  `-XX:InitiatingHeapOccupancyPercent=70`, adaptive or not: the corpus at 4.9 and 5.1 GB.
- `-XX:MaxHeapFree=` 1 and 4 GB and `-Xmn4g -Xms6g` (2026-12-14, `@EnableWebMvc` 138-147 s
  either side).

Open (`q92`): 8 collector threads in the place of the 43 and 11 of 64 processors are the Maven
plugin's alone (`rest-controller`'s Worker 111 / 323 -> 113 / 278).

Pinned by `RontoLispCliTest#theStackOptionIsReadOffTheRawArgumentsAndConsumed` (which command
lines compile, the vector of the second run) and `NativeSubstitutionsTest` (the native image's
members).
