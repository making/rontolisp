# `_start` pre-grows the engine's GC heap with one dropped allocation

**Invariant**: the first thing the emitted `_start` body does (Preview 1 and the
component core; NOT `--no-gc`, NOT a Proxy-Wasm module, NOT a `--no-wasi` core module at
`--optimize=closed`, see the last two sections) is allocate
and immediately drop a `TYPE_STR_BYTES` byte array. Size follows the program (`WasmLispCompiler.gcHeapPregrowBytes`):
`GC_HEAP_PREGROW_CODE_FACTOR` (16) x emitted user-function bytes, clamped between
`GC_HEAP_PREGROW_BYTES` (16 MiB floor) and `GC_HEAP_PREGROW_MAX_BYTES` (64 MiB) and then
**quantized UP to a power of two**, so the only sizes a program can ask for are 16, 32 and
64 MiB — except **serve** mode: 1 to 64 MiB, `GC_HEAP_PREGROW_SERVE_CODE_FACTOR` (3) x the
code past `GC_HEAP_PREGROW_SERVE_FREE_CODE_BYTES` (512 KiB), at every level
(`GC_HEAP_PREGROW_SERVE_BYTES` is the floor; "Why serve is different"). Emitted at
Pass 2b in `WasmLispCompiler.compile`, pinned by `WasmGcHeapPregrowTest`.

The quantization is not tidiness: an unquantized size is redrawn from the emitted byte
count on every commit, and wasmtime 47.3's copying collector breaks for narrow BANDS of
GC-heap size — see "The size is drawn from a lottery" below (through 49.0.1; the `try_call`
rooting fix of 48.0.4 / 49.0.2 ended it). Three values the corpus run
covers beats a fresh draw per build.

**The size is a performance knob** (again, since 2026-09-07): from 2026-08-16 to that date
it was held to be a correctness matter, because a `cast failure` that a larger heap made
disappear was read as the collector losing a reference. The defect was Cranelift's
frontend handing a landing pad a pre-collection reference, and the heap size only decided
whether a collection fell inside the throwing call; the wasm backend now sidesteps it
structurally (`.kb/wasm-landing-pad-refresh.md`), so the floor, ceiling and factor may move
on measurement alone.

- Why: wasmtime's copying collector grows only when a SINGLE allocation cannot fit in the
  space a collection frees (`collect_and_maybe_grow_gc_heap`,
  `crates/wasmtime/src/runtime/store/gc.rs`). The heap never shrinks, so one large
  transient allocation permanently buys headroom; the array is garbage before user code
  runs, so RSS is unchanged.
- Not one constant: the live set follows what the program LOADS. The floor covers
  cl-postgres alone, not `rove` on top; the factor's 16 leaves roughly a 2x margin over
  the live set of cl-postgres + rove.
- The emitted bytes stopped counting dead landing-pad refreshes on 2026-09-24
  (`.kb/wasm-landing-pad-refresh.md`, "Cost"). cl-postgres + rove stays at the ceiling; the
  ningle Worker's `check.lisp --optimize`, whose largest function was mostly refresh runs,
  dropped a quantization step and runs green.

## The size is drawn from a lottery, and on 2026-09-11 it lost
Measured 2026-09-11/12 (linux-x86-64, 64 cores, wasmtime 47.0.3 `5554cc1a6`). The
`ci-spec` corpus emitted 4,078,697 bytes of user function bodies that day, so the
unquantized size was 16 x that = **65,259,152** bytes. Compiled `--simd` and run under
`wasmtime` (47.0.3's default GC and exception handling), the corpus died at output line 921 (inside the
`runtime-package-api` case, at the `find-all-symbols` form) with wasmtime's own

```
BUG: there should always be enough room in the active semi-space for objects that
survived collection, since the active space is the same size as the idle space
crates/wasmtime/src/runtime/vm/gc/enabled/copying.rs:540
```

It is **the heap SIZE, not the program**, that decides. Same corpus, same compiler, only
the pre-grow constant varied (a temporary system-property override on
`gcHeapPregrowBytes`): no pre-grow, the quantized values, and sizes just below and above
the formula's answer all run green, while a narrow band at the value the formula produced
dies with the semi-space BUG and another a few tens of KB higher panics with
`invalid VMGcKind: 0b0` -- a ZEROED object header, i.e. the collector walked into
never-written memory.

The band is a few tens of KB wide and it MOVES WITH THE PROGRAM: the panic size fails on the
whole corpus and is green on the corpus minus one case. Conversely the formula's value kills the
corpus minus that case too — so the case contents are irrelevant, and a **prefix bisect of
`ci-spec.yaml` cases is a trap**: it appears to name a culprit case (the 508th,
`gguf-cross-backend`) when all that case did was change the emitted byte count, hence the
size. Do not bisect the corpus for this symptom; sweep the size.

Holding the module fixed and sweeping the engine's own `-O gc-heap-initial-size` instead
gives a razor-sharp threshold a few tens of KB wide.
**8 KiB of engine heap is the whole margin.** Under
`-C collector=drc` (non-moving) the failing module is green, so it is the copying
collector specifically, and the message says wasmtime does not think this state is
reachable: it is an upstream bug that our heap sizing reaches, the way the 2026-08-16
`cast failure` turned out to belong to Cranelift.

What was NOT established: which object the collector fails to place, and why a few KB of
semi-space decides it. The black-box evidence (the survivor set overflowing by a few KB of
the pre-grown space) says the pre-grow array itself is among the survivors of the
collection that fails, though a small program with the same pre-grow demonstrably
collects it (retained conses under a full-size pre-grow never grow the heap). A minimal `.wat` for an upstream report is still missing; `wasm-tools shrink`
with "trips the semi-space BUG" as the predicate is the tool.

**Still there on wasmtime 49.0.0** (2026-09-24). The failing module is reproducible
without any override: `a34942ace~` (the parent of the quantization commit) compiles its own
`ci-spec` corpus `--simd` with the formula's pre-grow value; the
`i32.const` is the only `41 <4-byte sleb> fb 07` in the start function, so
other sizes are a 4-byte patch, not a recompile. Run from a directory holding the
`CorpusFixtures` tree, `--dir . --dir /tmp`: the same sweep as above repeats with the same
verdicts on 49.0.0 as on 47.0.3 (only the `copying.rs` line differs), the
`invalid VMGcKind` panic and the semi-space BUG trap sitting at the
opposite sizes; both are the same defect.

`-C collector=drc` is green at both failing sizes on 49. Today's corpus, by
contrast, shows no such band on 47.0.3, so
a current module is no reproducer -- use the old commit.

**It was the `try_call` rooting defect, and it is fixed** (2026-11-22). The same module
(`a34942ace~`'s corpus `--simd`)
at 65,259,152 (the `VMGcKind` panic) and 65,300,000 (the semi-space BUG), both at output
line 921 on 49.0.0 and 49.0.1, runs to its end (4,015 lines, byte-identical to the output at
the green 65,193,616) on 49.0.2, 49.0.5, 49.0.6, 49.0.7 and 51.0.0. 49.0.2 fixed two GC heap
defects: GHSA-cfhf-m2cr-62wj needs a mis-typed tag IMPORT (the module imports 17 functions and
no tag), so it is GHSA-hw8m-q44c-ggrf, a GC reference live across a `try_call` left unrooted -- the defect of
[wasm-landing-pad-refresh.md](wasm-landing-pad-refresh.md), "Upstream", which the same 49.0.2
fixes for the landing-pad wat. So "What was NOT established" above has its answer: no object
the collector failed to place, but a stale reference written back after a collection. The
size stays quantized: the floor still takes hosts without the fix.

Two things follow for anyone changing the size:

- **The corpus does not need the pre-grow at all.** Full `ci-spec` corpus, `--simd`, on
  this box runs in the same time with and without it -- the run is dominated by
  wasmtime's cold compile of the corpus module, not by collection. The knob's justification
  is still only the cl-postgres + rove measurement above; nothing in the CI corpus
  defends it.
- **Nothing in `./mvnw test` covers this.** `CiSpecE2eTest` runs ZERO tests without
  `-Drontolisp.binary`, so the leg lives only in the native-image-verify CI job, which is where
  this was found. The guard against a repeat is
  `WasmGcHeapPregrowTest.pregrowSizeIsAlwaysAPowerOfTwo`: the size can no longer move
  because somebody added a corpus case, only because somebody edited the rule.

## Sibling knob: the LINEAR memory's declared minimum
`WasmLispCompiler.memoryMinPages`. Rule: **static data plus a heap at least as large as
it** (`HEAP_HEADROOM_MIN_PAGES` = 3 floor). The old fixed reserve exhausted mid-load on
cl-unicode, trapping `out of bounds memory access` with an unnamed backtrace. Both
emission sites take it — the Preview 1 / `--no-wasi` memory section and the component's
`mem` import minimum (which drives `WasmComponentBuilder.memModuleFor`). The bump sites
are unguarded, so it must be right up front. Pinned by `WasmLinearMemoryHeadroomTest`.

## The `cast failure` that a bigger heap hid was not the collector's
On **wasmtime 47.0.3** a boxed local's cell read back as another cell during a NON-LOCAL
EXIT and the next unbox trapped uncatchably (`wasm trap: cast failure`); green under
`-C collector=drc` or a larger `-O gc-heap-initial-size`, trapping under the default
copying collector. That pair of runs says "a moved object was read through a stale
reference", not whose fault it is: the reference was a wasm local that Cranelift's frontend
passed into the landing pad as an exceptional-edge argument evaluated before the throwing
call, outside every stack map (`.kb/wasm-landing-pad-refresh.md`, with the 30-line wat).
`drc` never moves, so it cannot show it; a bigger heap only moves the collection out of
that call. The backend's landing pads no longer read locals that way, and the size here
went back to being about pause time.

## Why serve is different
`_start` runs **once per INSTANCE**, and a served component is instantiated many times
(`wasmtime serve --max-instance-reuse-count`, 128 default; Spin inherits it, wasmCloud
`wash dev` uses 1 — `.kb/tcp-sockets.md`). Growth costs real latency per MiB on wasmtime
47, so in serve mode the pre-grow is request latency. 1 MiB is the compromise: optimal at
the reuse count every real host uses, cheap on a never-retired instance; dropping it
entirely is worse except at reuse=1.
wasmCloud pools the heap mapping, so the reuse=1 column bounds the SHAPE of the cost, not
its size — measure the host.

What the small heap costs a heavy handler, measured 2026-11-09 (Xeon E5-2697A v4, wasmtime 49
`serve`, a handler loading cl-postgres and cl-who): the heap settles at 8.5 MiB around a 2.7 MB live
set, never grows again (wasmtime grows only past half the capacity), and a SCRAM key derivation
(~29 MB allocated) collects 18-19 times, against none in the command's 128 MiB; Shiori (5.2 MB live)
14-17 times a request. Timed in the guest that is 30-50 ms of a 0.45-0.55 s derivation, and
`-O gc-heap-initial-size=128MiB` (2 collections in 4 requests) moved the login within the run-to-run
spread. Before the fusion
substituted ironclad's arithmetic again it was 419 collections a derivation, which is what doubled the
handler's login against the command's ([asdf.md](asdf.md), cl-postgres, "What a SCRAM login costs").

**A served component's size follows its code, at every level** (2026-12-21,
`3 x max(0, code - 512 KiB)`, 1 to 64 MiB, a power of two). A framework's start-up runs in its
instance's first request, and a heap that starts small collects its way through the live set
as it grows; a small server has nothing to collect, and each MiB costs ~0.8-1 ms of first-touch page
faults on every instance. "Code" is the emitted user function bodies (what the formula sees,
before the tree shaker): the same program is 0.5 to 1.5x larger at the default level than at
`size` or `closed`.

The first request with the constant patched in one module (the `i32.const` of `_start`, four
bytes at 1 to 64 MiB; wasmtime 51.0.0 `serve`, a machine under load 4-16, medians of 5 to 21 rounds
interleaved, wall ms; Boot in CPU ms, the module precompiled):

| program (code, default / size / closed, KB) | level | 1 MiB | 2 | 4 | 8 | 16 | 32 | 64 | chosen |
|---|---|---|---|---|---|---|---|---|---|
| `hello-servlet` (826 / 554 / 559) | default | 5.2 | 5.7 | 7.8 | 10.9 | 22.6 | 30 | 79 | 1 |
| | size | 5.2 | 6.3 | 8.1 | 11.9 | 17.5 | 31 | 64 | 1 |
| `http-handler.lisp` (314 / 218) | default | 4.0 | 4.1 | 6.2 | 9.4 | 24 | 38 | 56 | 1 |
| | size | 3.2 | 5.0 | 6.3 | 9.1 | 17 | 29 | 75 | 1 |
| `hello-clack.lisp` (1,121 / 808) | default | 26 | 16 | 23 | 19 | 29 | 40 | 67 | 2 |
| | size | 22 | 23 | 19 | 20 | 26 | 47 | 78 | 1 |
| `http-handler-cl-who.lisp` (454 / 310) | default | 10.3 | 11.5 | 12.2 | 23 | 21 | 35 | 64 | 1 |
| cl-postgres + cl-who handler (2,481 / 1,555) | default | 34 | 32 | 33 | 39 | 43 | 62 | 88 | 8 |
| | size | 26 | 29 | 28 | 31 | 39 | 50 | 75 | 4 |
| `rest-controller` (4,218 / 3,060 / 4,512) | default | 536 | 565 | 140 | 141 | 136 | 165 | 176 | 16 |
| | size | 536 | 719 | 175 | 165 | 160 | 196 | 198 | 8 |
| `spring-boot-webmvc` (8,956 / 6,918 / 10,225), CPU | default | 6,020 | 5,775 | 6,070 | 4,975 | 2,975 | 1,845 | 1,680 | 32 |
| | size | 6,620 | 6,620 | 7,080 | 5,960 | 3,855 | 2,605 | 2,565 | 32 |

`rest-controller` plateaus from 4 MiB (the first request at 1-2 MiB is four times longer), Boot from
32; the Lisp servers and `hello-servlet` have nothing to gain, so they stay at the floor. The
cl-postgres + cl-who handler at 8 MiB against 1 over 21 rounds: 36.7 against 37.2 ms (4: 35.4),
`hello-servlet` at `size` 2 against 1: 5.9 against 5.9 ms (minimum 5.4 against 4.8): inside the spread,
so the cost of the growth is the knee's reason (the free part), not a loss measured on a small server.
The chosen sizes at `closed` are `hello-servlet` 1, `rest-controller` 16, Boot 32 (the first request
1.6 s CPU); Boot's first request at `default` and
`size`: 5.9 -> 1.85 s and 6.6 -> 2.6-2.8 s (-69 %, -58 %). Every module has its old length: only the
constant changes (Boot default 26,646,646 B, gzip -9 5,314,549 -> 5,314,555; size 16,344,611,
4,365,623 -> 4,365,622). A larger ceiling than 64 MiB was not measured (a five-byte constant).

The factor is the smallest whole one that puts Boot's `size` module (18 MiB scaled) past 16 MiB; the
free part is what keeps the five small servers on the floor. A power of two rounded up makes the
boundaries coarse: Boot's `size` is 18.3 MiB against the 16 MiB step, `rest-controller` at `size` 7.3
against 8 (8 and 16 measure the same there).

## Why a Proxy-Wasm filter has none
A module exporting `proxy_abi_version_*` allocates nothing here
(`WasmExportCompiler.isProxyWasmAbiVersion`). It follows from the export, not an option: that
name is how every host tells the ABI, and `sdk-examples/test_plugin` has WASI, so `--no-wasi`
would miss it. None rather than serve's 1 MiB: on Endive, where an `i8` takes 8 bytes, 1 MiB
is half of sluice's default `max-memory`, and the runtimes below gain nothing from it.

Measured 2026-11-05, with and without the array (the constant patched to 0, the same bytes
otherwise), on a box other jobs were loading, so only differences beyond the spread count.

Envoy v1.40.2's V8, `gateway.wasm --optimize`, `--concurrency 2`, three rounds of 8 s at 8
connections:

| | RSS after the start | ready | `/` qps | `/shout` qps |
|---|---|---|---|---|
| 16 MiB | 213 MB | 530-548 ms | 4916-5798 | 4091-4873 |
| none | 147 MB | 464-474 ms | 5233-5911 | 4789-5633 |

wasmtime: neither `envoyproxy/envoy:v1.40.2` nor its `contrib` image has it (`Envoy was
compiled without support for it`), so this is a small host over the wasmtime 49.0.0 crate, not
Envoy: 20,000 exchanges of seven callbacks through one VM, two runs each. Each cell is
16 MiB / none:

| filter, collector | start, ms | total, s | longest exchange, ms | RSS at the end, MB |
|---|---|---|---|---|
| `http_body`, drc | 16-19 / 0.15 | 24-30 / 14-17 | 223-240 / 2-21 | 46 / 30 |
| `http_headers`, drc | 10-11 / 0.16 | 42-48 / 34-42 | 241-385 / 7-16 | 47 / 30 |
| `gateway`, drc | 10.5 / 0.8 | 9.4-10.8 / 9.0-9.2 | 154-207 / 3-6 | 53 / 37 |
| `http_body`, copying | 10.5 / 0.12 | 5.7-5.8 / 5.6 | 0.9 / 0.6-0.9 | 55 / 22 |
| `http_headers`, copying | 11 / 0.2 | 6.3-6.6 / 6.1-7.2 | 8-15 / 4-12 | 56 / 23 |
| `gateway`, copying | 10.5 / 0.6 | 1.3-1.6 / 2.4-2.7 | 0.8-1.4 / 1.7-3.3 | 64 / 30 |

Under `drc` the array only makes each collection pause longer. The one loss is `gateway` on
the copying collector, about twice the time per exchange, on a host Envoy is not; such a host
can size the heap itself (`-O gc-heap-initial-size`). A filter holding 50,000 hash-table
entries showed no difference on either collector, as its live set grows the heap anyway.
Every run was green on the copying collector.

sluice (`sluice-client`, Endive): at the default `max-memory` the three `sdk-examples` filters
were refused at the client's start with `the plugin would hold 134479912 bytes, past its limit
of 16777216`; without the array the client starts and each one answers. Its
`ProxyWasmFilterTest` stays green on a `lisp_plugin` rebuilt this way.

## A `--no-wasi` module at closed has none
A `--no-wasi` core module at `--optimize=closed` allocates nothing here: its hosts are
JavaScript engines (a Worker, node), whose collector the array does not serve, and zeroing
it is the instance's start-up. Other levels keep it, so their outputs are unchanged; a
`--no-wasi` component keeps it (its hosts are wasmtime's). Measured 2026-12-08, node 24,
`hello-mvcfn-spring`'s Worker module with the 64 MiB array cut out of the WAT (the same bytes
otherwise), four runs each: the instantiation 177-214 -> 128-137 ms wall, the first request
(instantiation, servlet init, the answer) 335-383 -> 270-318 ms; later requests 1-4 ms either
way. A V8 profile puts the array at 514 of `_initialize`'s 1,179 samples.
