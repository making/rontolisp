# `--component` (WASI 0.3 / Preview 3 output) for the WASM compiler

Opt-in: CLI `--component`; `WasmLispCompiler.builder().component(true)`. Default output stays a
Preview 1 core module (no regression).

**Design**: the core module is emitted UNCHANGED from Preview 1 (still imports the fifteen
`wasi_snapshot_preview1` functions, all `FUNC_*` indices stable, `FUNC_START` =
`IMPORT_FUNC_COUNT` = 15); an **adapter** core module implements them over WASI 0.3's
`stream<u8>`/`future<T>` + async canonical ABI. The `run` export is a **stackful** async
`canon lift` (no callback), so the synchronous `stream.*`/`future.*` built-ins block
cooperatively and the adapter stays straight-line. A SERVE component's `handle` is instead a
CALLBACK async lift against the core's real `async_cb` (`.kb/async-await.md`). Hosts:
`wasmtime run` and `serve` 50+, wasmCloud (wash 2.11.0+, `dev.wasm_proposals: [gc,
exception-handling, component-model-async]`), Spin 4.2.2+; what the floor rests on is
[running-backends.md](running-backends.md), "The documented floor".

Assembly: `WasmComponentBuilder` (codegen.wasm) over `am.ik.wasm.ComponentWriter`. Fixed byte
blobs (`import-block.bin`, `mem.wasm`, `adapter.wasm`) load from classpath resources under
`.../codegen/wasm/component/`, registered in `resource-config.json`. **The blobs are
generated** from `src/wasm-component/` -- follow its `README.md`.

## The `ref.cast` trap at `ci-spec` size was a landing pad reading a moved object (fixed 2026-09-07)
From 2026-09-06 the whole `ci-spec` corpus trapped `cast failure` inside `gguf:read`'s
`with-open-file` cleanup on this backend for some code sizes and not others: reordering two
arms of `linalg::%la-make`, adding one case, even the number of entries in the working
directory flipped it. It looked like this backend's because only this backend's I/O path
put a collection inside the throwing call: the pre-grow scales with code bytes, so every
size change moved the collection, and the module was correct all along. The cause --
Cranelift handing the landing pad a wasm local as an exceptional-edge argument evaluated
before the call, so a copying collection during the call left it stale -- is in
`.kb/wasm-landing-pad-refresh.md` with the 30-line wat that reproduces it. wasmtime fixed it in
48.0.4 and 49.0.2; the documented floor (`.kb/running-backends.md`) is past both, and nothing in
the module works around it.
A `cast failure` from a case you did not touch: the wasmtime's version first (below the floor it is
this defect), then a `-C collector=drc` run, whose green means a stale-reference path of our own or
a new one of the engine's; run it in a
FRESH directory (`CiSpecE2eTest` does), because a corpus case counts directory entries and
a leftover one shifts every collection.

## The fixed surface is fixed only WITHOUT `--optimize`
With `--optimize` the adapter is narrowed to the preview1 entry points the core still imports
and re-shaken, its surviving `"w"` imports select the lowerings the wrapper emits, and
`ComponentImportBlock.prune` cuts the import blob to the members those bind
(`(print "Hello World!")`: two interfaces of sixteen, 1,648 B, 2026-11-25).
Every "instance N is X" / "type N is Y" below is the UNPRUNED shape; the maps come back from
`ComponentImportBlock.Pruned`, never a constant. `adapter.wat` exports the fd-polymorphic
shims twice (`fd_write`/`fd_read`, stdio-only `fd_write_stdio`/`fd_read_stdin`) and the
wrapper retains the narrow pair when the core imports no `path_open`.
`.kb/optimize-dead-code-elimination.md`, "The component WRAPPER".

**The prune drops members, not only interfaces** (2026-11-25; it dropped whole interface
groups before). `ComponentImportBlock.prune` takes interface -> the export names the wrapper
aliases out of that instance (`FixedSurface.bound`: the lowered functions, the projected
types, what a library binds from the block) and keeps, inside each instance type, the
declarators those reach. A surviving `alias outer` keeps its projection and the projection
the export it names, so an interface nobody asked for stays for the one type another borrows
(`wasi:clocks/system-clock` for `instant`, only where `stat`, `stat-at` or `set-times-at`
is bound). Survivors keep their order; every index, count and size is encoded again. One
blob, `import-block.bin`, serves every program, and it declares every function WASI 0.3.0
gives its sixteen interfaces (2026-11-28): the adapter's, and the rest, which a program's
own binding takes ("A user import of an interface of the fixed surface"). A primitive
needing one of those binds it through `adapter.wat`, `W_MEMBERS` and `BLOCK_FUNCS`; a
function nothing binds is cut. Without `--optimize` nothing is cut: the block is embedded
whole (`fixedSurface` hands `prune` every member), so `--optimize=off` is also the way
around the pruner.

- **Order is the block's, which is `wasm-tools`' only sometimes.** Measured: the tool declares
  an interface's named types in the order the stub core's imports first reach them, and an
  anonymous type at its first use. A cut that removes the first user of an anonymous type
  another function shares is valid and not the tool's bytes. `import-block-no-stat.bin`
  (test resource, `regen.sh`) is the tool's block for `core.wat` without `stat`, `stat-at`,
  `set-times-at` and `set-times`, where the two agree: `ComponentImportBlockTest` pins the
  prune to it. A function `core.wat` gains goes after the adapter's of its interface, where
  the tool keeps their order: the block grown by the 15 the adapter does not bind
  (3,770 -> 4,498 B) pruned to the old block's members is the old block byte for byte, and so
  are 2,000 sets (each member alone, then random).
  730 other cuts (each member alone, each pair of `wasi:filesystem/types` functions, 600
  random sets) passed `wasm-tools validate` and pruned again to themselves.
- **`--emit-wit` is cut by the same map** (`WasmComponentBuilder.wasiMembers` is
  `Pruned.members()`). `WitEmitter.exporting` keeps a template item under the name the
  instance type exports it by (`[method]resource.name`; a `use`d type under its own) and
  THROWS on a name the template has no item for: the base fixture predated
  `wasi:cli/terminal-*` and `set-times-at`, so `--emit-wit` said less than the component
  (`WitEmitterTest#variantImportSurfacesMatchTheirBlobSets` pins template = block).
- **A user import of a package the fixed world names** (`uiop:quit`'s `wasi:cli/exit`, every
  Java program) printed a second `package wasi:cli@0.3.0` block, which is no WIT;
  `orderPackagesByFirstReference` now merges blocks by package and orders the interfaces as
  the world names them (`WitOracleE2eTest#aUserImportOfAPackageTheFixedWorldNamesSharesItsBlock`).
- **A user import is cut by the core module too** (`WasmComponentBuilder.importedBy`, used by
  `build`, `buildServe` and `--emit-wit` alike), member by member: what the core module does
  not import is neither in the instance type nor lowered, and an interface it imports nothing
  of is no import of the component. Kept besides: an interface owning a resource a kept one
  reaches, and one the world's exports name a resource of. Measured
  2026-11-25: a Java `main` that cannot throw still names `(%host-exit 1)` after its uncaught
  report, the pad compiles to `unreachable`, and `wasi:cli/exit` cost 291 B
  (`Hello.java` 3,269 -> 2,978); a Lisp reactor whose unreached defun quits 12,660 -> 12,369.
  Quitting programs and Preview 1 are byte-identical. Pin:
  `WasmComponentImportCompilerTest#anImportFreeComponentIsUnchanged`.

Component bytes before -> after (wasmtime 51.0.0, wasm-tools 1.263.0; same output on
`wasmtime run`): `(print "Hello World!")` 1,648 -> 1,648 and `examples/java/hello-java`
3,104 -> 3,104, byte-identical (they bind every member of what they import), as is every
`--optimize=off` component (hello 299,999); a file written and read back 22,509 -> 21,634 (no
clock import now); `probe-file` + `file-write-date` + `delete-file` 43,296 -> 43,003;
`get-universal-time` 3,521 -> 3,408; a Java `HashMap` and the clock 142,237 -> 140,322
(`wasi:filesystem/types` is `resource descriptor;` there, bound through `fd_close`);
`examples/java/shop` 334,885 -> 333,083; a Java `Files.setLastModifiedTime` 198,177 ->
197,920. `symlink-at` joined the block the same way (2026-11-25): the shop, `Hm` and every
Lisp component byte-identical; a Java `Files.copy` 214,052 -> 214,494, its link arm binding it.

## The names the core modules are wired by
A component's core modules import and export by name, and its core instances repeat the
names; nothing outside reads them (a component's interface is its WIT type), so
`am.ik.wasm.ComponentCoreNames.shorten` rewrites them on the finished component
(`WasmLispCompiler.shortNamed`, `NoGcWasmCompiler`). It also merges the inline core instances
only one instantiation takes and drops the exports, instance members and arguments nothing
names. `--optimize=off` keeps the written names, and the tests about the wiring compile there.

- **The written names stay the wiring's language**: `fixedSurface`, `importedBy`,
  `ExportedResources.define`, `memModuleFor`, `--emit-wit` and `WasmTreeShaker` all read them,
  before the pass. `rl_precompile` / `--native` take Preview 1 modules only. A Preview 1 and a
  `--no-wasi` module keep theirs: the host reads them.
- **Trap: `jco transpile` (1.44.0) makes a JavaScript variable of a LIFTED core function's
  name**, so an empty or a digit-led one is a syntax error in what it writes. Lifted
  functions are named in letters; the rest may take `""`
  (`ComponentCoreNamesTest#whatTheWiringNamesHasTheShortestNameAndWhatNothingNamesGoes`).
- **One component-level type per nominal type**: `ComponentImportBlock.Pruned.projected` hands
  the block's own projections to the wrapper, and `WitComponentLevelTypes` aliases a value type
  an instance exports where that is shorter than declaring it again (`wasi:http/types`'
  `error-code`, some 1,130 octets, was declared a second time by every served or fetching
  component).
- **The waitable built-ins are shared**: they are the same canonical ones whichever interface's
  module they are imported from, so the first interface binding one owns the core's import and
  `$sched` takes them from there.

Measured 2026-12-24 (raw / `gzip -9 -n`), the names, the dead exports and the served
component's narrowing together:

| component | before | after |
| --- | ---: | ---: |
| `(print "Hello World!")` (size-report) | 1,502 / 911 | 1,150 / 788 |
| pi_approx (size-report) | 4,494 / 2,947 | 4,142 / 2,815 |
| `examples/net/http-handler.lisp` | 125,222 / 41,604 | 118,244 / 38,954 |
| `examples/java/hello-servlet` | 507,157 / 140,702 | 499,881 / 138,237 |
| `examples/java/rest-controller` (`closed`) | 1,607,303 / 885,024 | 1,598,496 / 882,765 |
| `examples/java/spring-boot-webmvc` (`closed`) | 3,454,340 / 1,961,064 | 3,446,213 / 1,958,717 |
| `examples/java/spring-boot-rest-client` (`closed`) | 3,512,218 / 1,992,635 | 3,503,495 / 1,989,917 |

The 111 component legs of `examples.yaml` (measured before the bodies' shorter ends were merged)
went from 55,110,812 / 13,295,371 to 54,791,581 / 13,193,572, none larger in raw or gzip.
The names alone were 3,180 octets of http-handler and are 99.

## Gotchas
- `wasi:cli` and `wasi:filesystem` expose DISTINCT `error-code` types -> separate future
  built-ins (`future-read-cli`/`-fs`); the fs one is string-bearing, so it needs realloc.
- `read-directory` returns `stream<directory-entry>`, structurally distinct from `stream<u8>`:
  own read/drop built-ins, read carries realloc, cookie-as-entry-index, and "a short round is
  NOT the end" (`.kb/directory-listing.md`).
- **EOF must be LATCHED per readable stream.** Preview 1 lets a reader keep calling
  `fd_read` after the end and answers 0 bytes forever; WASI 0.3 delivers the writable end's
  drop ONCE and the host TRAPS on the next `stream.read` (`wasm trap: cannot read after
  being notified that the writable end dropped`). So `adapter.wat`'s `$read_iov` takes the
  address of a per-stream latch cell -- the fd table's slot+8 for a file, `0x50088` for
  stdin -- sets it when a read's status field is non-zero, and answers every later read
  nread=0 from the latch without touching the stream. Without it a THIRD `read-line` at
  EOF, or any reader that re-probes after the end, killed the program on this backend
  alone: `safetensors:read` over a sharded index did, and the example carrying it
  (`examples/llm/safetensors-check.lisp`) had a compile-only `wasm-component` leg, so
  nothing ran it for months. Pinned by ci-spec
  `reading-past-end-of-file-answers-eof-every-time` and by the example's
  `wasm-component-run` leg (that RUN token exists because of this bug -- see
  `examples/examples.yaml`'s header).
- **A `stream.write` takes what the host has room for; `-write` and the adapters' `fd_write`
  write on until the host has it all** (`emitStreamWrite`; `$push_iov` in `adapter.wat`, the same
  loop in `adapter-http-server-p1.wat` and `bridge-nogc-print.wat`), so the answer is short of the
  length only where the reader has gone. Taken of one write (2026-12-23, wasmtime 51.0.0 `run` and
  `serve`, Spin 4.3.0): a served body and a fetched request body 1,048,576 octets of any more; a
  TCP socket what its send buffer held -- 14,769,714 of 16,000,038 in two writes to a peer reading
  at once, 10,613,713 to one that began a second late, 15,998,982 of 16,000,006 in writes of 10,000
  and less; stderr and a file all of 80,000,000. `wasmtime run`'s standard output takes all of a
  write without a newline, but one with 1,024 octets or more behind its last newline only up to
  that newline (2026-12-30, 51.0.0; `serve`'s output, stderr and a file take all). A caller that
  ignored the count cut the body at status 200; the adapters lost the rest of such a line at exit
  0 -- 5,031 of 22,970,832 octets of a gunzip's text, the same ones every run. Pinned by
  `WasmLispCompilerIntegrationTest#componentPrintsString` and
  `#noGcComponentPrintCrossesTheBridgeChunkCap`.
- **A wait in a wrapper holds the instance; a write left in flight does not**: a host enters an
  instance for another request only between a callback task's turns. So every body `http.lisp`
  writes, served or fetched, whole or in chunks, goes through `-write-behind`
  ([async-await.md](async-await.md), "A write in flight is a queue"): what the peer has yet to take
  waits in memory, and the scheduler's dispatch writes on. Measured (2026-12-23, wasmtime serve
  51.0.0 / Spin 4.3.0): 20,000,000 octets to a client taking 4,000,000 a second, five requests
  sent beside it from 0.4 to 2.4 s, how many seconds late the first and the last were answered:

  | the body | waiting in the wrapper | behind |
  | --- | --- | --- |
  | Lisp, whole | 3.71-1.68 / 3.76-1.83 | 0 / 0.02-0.05 |
  | Lisp, 20 chunks to Clack's writer | 3.69-1.69 / 4.05-2.05 | 0 / 0 |
  | Java `HttpExchange`, whole | 3.75-1.75 / 0-2.02 | 0 / 0 |
  | Java, 20 chunks | 3.46-1.46 / 3.96-1.96 | 0.05-0.01 / 0.04-0 |
  | Java `--optimize=closed`, 20 chunks | 4.45-2.43 / 6.81-4.81 | 3.38-1.38 / 4.01-2.01 |

  What is left at `closed` is the handler's own time (its `Arrays.fill`s took 3.8 s there, under
  0.4 elsewhere), and a wait of a thread on the stack holds the instance as ever; the client's
  time is gone from it.
- **The host takes a write that found no reader only while the guest waits or yields** (measured
  2026-12-23): on wasmtime 51 withdrawing it and writing again, or `waitable-set.poll`, moved
  nothing in 60 s without a `thread.yield`; on Spin 4.3.0 the withdrawal did. So a caller that
  goes on without awaiting (Clack's writer, `write0`) gives turns -- yield, out of the set, the
  synchronous `stream.cancel-write` (joined it traps), what is left written again: 1 or 2 mostly,
  30-60 us each; a first piece's worst was 41 to 150 (0.3-1.2 ms) at load 100, Spin's 244 (1.7).
  Hence at most 256 for an idle stream's first piece (a first chunk leaves when it is written, a
  handler computing on or not), 16 after a piece taken, 1 with one in flight. 20,000,000 octets to
  a client that takes them: 188-205 ms, 174-185 waiting on the stack. Both built-ins run on
  wasmtime 50.0.0 and 51.0.0, Spin 4.2.2 and 4.3.0 and wash 2.11.0.
- **What a caller that does not await is ahead by is memory, at most 16 MiB before a call, which
  then waits where it is** (`AHEAD_MOST`): 60,000,000 octets written at once to a client taking
  12,000,000 a second made a request beside it 2.95 s late (4.43 waiting in the wrapper), and none
  once 16 MiB were left; peak RSS 101 MB for 33. A caller that awaits the writer's answer holds
  neither (Clack's writer answers the future: `.kb/http-server.md`). **Trap**: a client that takes
  nothing until that caller is done waits for ever unless the sockets hold the rest. On loopback they
  hold 2.6 to 5.5 MB by default (2026-12-28), so 20,000,000 octets and one more call hung 2 of 51 runs,
  and each of 3 under a 512 KB `tcp_wmem`/`tcp_rmem`; 16,000,000 hung none of 62 and 38.
- **Not taken: Java's `write0` as a wait of a coroutine** (measured 2026-12-23, components at
  `--optimize`, raw / gzip): every method that reaches a write becomes one, +5,070 / +1,520
  (hello-config) to +15,834 / +3,846 (guestbook), spin-postgres +89,865 / +19,252 (8.5%), and
  `closed`, which has no coroutines, gains nothing.
- **A write after the reader has gone traps the instance** (`cannot write to stream after being
  notified that the readable end dropped`; every request on it answered 500), so the completion
  that says so latches the end and a later write answers 0 (`.kb/async-await.md`, "A DROPPED
  completion"). Callers: `http.lisp` ignores the short count (a client that left is no failure
  on any transport), `sockets.lisp` signals (`.kb/tcp-sockets.md`), the Java binding's
  `OutputStream` throws. An origin that answers and closes without reading a body of 8,000,000
  fails the send with `HTTP-protocol-error` in the host, whatever the guest does; 1,000,000 is
  answered 200, as both are on the JDK's client.
- Pins: `WasmLispCompilerIntegrationTest#httpHandlerServesResponseLargerThanIoChunkUnderWasmtimeServe`
  (a request beside a slow client of a body whole, in chunks, in chunks awaited and in chunks
  another request writes; a client that leaves), `java-http-server-spec.yaml`'s
  `a-client-that-reads-slowly-holds-up-nobody`, `#componentStreamReadLatches..` (`-write-behind` of two
  aliases at once, a reader that leaves), `fetch-spec.yaml`'s
  `a-large-body-arrives-whole-across-chunks`, `TcpOutputBufferFixture` (a peer that reads late,
  one that has gone), `JavaWitImportTest#everyKindOfValueCrossesWasmtimesOwnInterfaces`. A
  stream both of whose ends the program holds waits for its own read: write no more than the
  read pending takes.
- Sizes of it (2026-12-23, raw / gzip -9, before -> after, `--optimize`): served
  `examples/net/http-handler.lisp` 134,574 / 42,972 -> 133,171 / 42,786 (one `%serve-respond` for
  every response, the latch two shared functions), fetching and serving
  `examples/net/dog-fetcher.lisp` 303,041 / 83,853 -> 301,951 / 83,751, a program that only
  fetches +355 raw (the awaiting loop), one with sockets -86 to +50 raw and
  `examples/net/dexador-client.lisp` +268 (the signals); the Spring components of
  `examples/java` -59 to -334 raw, 0 to +122 gzip. Workers and components without a stream
  byte-identical. The queue in place of the awaiting loop and the waiting chunk: +123 to +852 raw,
  +179 to +416 gzip over the 29 served examples (a Java one +143 to +319), a program that only
  fetches +95 / +131, 77 other examples byte-identical; the state in conses that came with it is
  worth more ([http-server.md](http-server.md), "Clack's streaming writer").
- **No preopened directory is an ERRNO, not a trap**: `$ensure_preopens` caches `-1` for an
  empty preopens list and `$path_open` returns errno 76, so `probe-file` can answer nil. The
  adapter is compensating for the host; a host making an empty preopen list impossible retires
  the guard. Only visible WITHOUT `--dir`.

## Shared-memory map
One linear memory, three writers: the canonical-ABI allocator, the adapter's fixed scratch
(page 5: env/preopen buffers, stream/future handle cells, the 64-slot fd table), the core's
static data / intern table / heap.

- **The core's interned-string data starts at page 6** (`COMPONENT_DATA_BASE_OFFSET` =
  0x60000, component only; Preview 1 keeps 256, byte-identical). Otherwise interned data grows
  across the adapter's page-5 cells and the first blocking wait dies with "unknown handle
  index" inside `fd_write`.
- **`cabi_realloc` (mem.wat) bumps the core's own HEAP_PTR cell (address 84)** and grows the
  memory -- one shared monotonic allocator, so there is no fixed ABI window to outgrow; what a
  `%component-import` wrapper's call had lowered is popped with its staging. A ringed fixed
  window was tried and reverted: "every canonical-ABI allocation is per-call transient" is false
  (the free-listed 8 KB socket/stdin read buffers are retained).
- **An async-lowered call's answer goes through mem.wat's `async`, above a floor no pop
  crosses.** The host lowers the answer when the callee returns (CanonicalABI.md,
  `canon_lower`'s `on_resolve`), so inside whatever wrapper waits then -- a `:blocking` call, a
  stream write, a future read, another call's `-wait` -- and that wrapper's pop to its mark
  handed the bytes out again before the lift. Measured 2026-12-23 on wasmtime 51 (`run` and
  `serve`) and Spin 4.3.0, a composed Lisp provider answering 2,005 characters after 50 ms
  while a `:blocking` call of 300 ms waited, then a 3,000-character argument staged: the answer
  read back as Z's, awaited and waited for in two halves alike. A call whose result holds a
  string or a list (`AsyncCall.answerStagesMemory`) names `async`: `cabi_realloc`'s bump, then
  cell 172 raised to the new top -- the interned-symbol high-water, which a component's core
  never writes, and where every wrapper's pop already stops (`align8(max(mark, cell 172))`).
  Only such a call's lowering raises it; the others keep `cabi_realloc`, which they never call.
- **A `-wait` takes the floor down when no such answer is pending** (`countsAnswersPending`, a
  core `(mut i32)`, only in a module with a `-wait` of such a call): +1 at a start whose call
  is still running, -1 at the lift or the wait that reads its answer, and a wait leaving 0
  stores 0 in cell 172 before its pop. Without it a `-wait` kept every answer it lifted: 100,000
  `-start`/`-wait` calls answering 2,800 characters, max RSS 1,095 MB before the floor,
  1,373 MB with it alone, 1,096 MB with the count. A future's answer is lifted by the scheduler
  outside any wrapper, so nothing pops it either way (a scheduled call keeps its staging).
- **Which tasks run while a served wrapper waits: none** (measured 2026-12-23, wasmtime serve 51
  and Spin 4.3.0). `handle` is a callback lift, which holds the instance's exclusive lock for
  each turn of its event loop (CanonicalABI.md, `Task.needs_exclusive`, `canon_lift`); a
  `waitable-set.wait` or a sync lowering inside a wrapper is inside the turn. A request arriving
  during a `:blocking` call of 1 s, or during a body write the client left unread for 3 s,
  queued on the instance and ran after (same instance, the next hit); one arriving during an
  await, the scheduler back at the event loop, ran at once on the same instance. A stackful
  `run` holds no lock, but `wasmtime run` calls nothing of the instance beside it.
- Cost (2026-12-23, raw / gzip -9): the 111 component legs of `examples.yaml` -- 13 with such a
  call (sockets' `resolve-addresses`, `rontolisp:fetch`, the JDBC examples over sockets) +29 B /
  +11 to +22 B, 70 with an allocator -15 B / -3 to -17 B (mem.wat names no local, so no name
  section), 23 byte-identical; the ci-spec corpus -15 / -64; the size-report programs
  identical. A module counting: +75 B in all for a call bound in two halves (24,652 ->
  24,727), +125 B for one bound both ways (32,675 -> 32,800). Pins: `WitOracleE2eTest#aComponentCallsWhatAnotherExportsOverCompoundTypes` (the starter: an
  awaited answer and one waited for in two halves, 2,800 characters each, 6,000 bytes staged
  after the pop), `WasmComponentHelperModulesTest`.
- **A served component has the same module** (2026-11-26), raised to the 16 pages its preview1
  bridge imports (`WasmComponentBuilder.memModuleFor(pages, core)`). It had a window of its own
  from 0x10008, never grown, reset at the top of every `handle`: what one request lowered past
  ~320 KB overwrote static data (0x60000) and past 1 MiB trapped. Measured under Spin 4.3.0, a
  `spin:postgres` `query` of `generate_series` (int4, md5 text): 2,000 rows answered, 4,000 and
  6,000 read a garbled error text (an interned string overwritten), 8,000 and more trapped
  `realloc return: beyond end of memory`; after, 10,000 rows in 34-52 ms, 100,000 in 413 ms.
  The reset was also wrong under concurrent requests on one instance (wasmtime serve 51 reuses
  a p3 instance for 128 requests, 16 at once). Per-request growth: 3,000 requests each reading
  200 KB back (`wasi:keyvalue`) on one instance under `-W max-memory-size=4MiB` (the cap counts
  the GC heap too) hit no linear-memory trap. Pinned by
  `WasmLispCompilerIntegrationTest#httpHandlerCallsAUserWitImportUnderWasmtimeServe` (a 1.5 MB
  value read back).
- **Every memory module is sized for its core** (`WasmComponentBuilder.memModuleFor`): raised to
  the core's `"mem"/"memory"` import minimum when that is larger, never shrunk below the
  module's own (the serve bridge imports 16 pages). The core's minimum grows with
  its static data (`WasmLispCompiler.memoryMinPages`, since `1db4ba176`, 2026-08-28), and the
  serve builder embedded its 16-page module as shipped, so a served program past 16 pages --
  tiny-routes over lack-request asks 20 -- failed to load ("mismatch in memory limits") and
  `wasmtime serve` answered no bytes. Pins `WasmComponentHelperModulesTest`.
- **The serve preview1 bridge exports every `PREVIEW1_FUNCS` name**, stubbed (EBADF / errno
  76) where the service world has no counterpart: it is the instantiation argument the core's
  preview1 imports resolve against, so a missing one fails the whole component.
  `file_position_get`/`_set` joined the list with `0738287fc` (2026-09-19) and the bridge
  lacked them until 2026-09-24 -- ningle's served app, which names `file-position`, never
  started (`WasmComponentHelperModulesTest#theServeBridgeExportsEveryPreview1FunctionACoreCanImport`).

## Component-model function exports
`rontolisp:wasm-export` types: `:int`->`s32`, `:float`->`f64` (VT_F64 = 0x75; 0x74 is
`char`), `:bool`->`bool`, void, `:string`/`:s-expr`->`string`.
`WasmComponentBuilder.appendFuncExports` appends per-export alias/type/lift/export sections
after the `run` wiring (base: core func 23+ / type 24+ / component func 12+; http: 53/46/33;
sock: 34/31/19). Default is a **synchronous** `canonLift`, co-existing with `wasi:cli/run`.

A `:string`/`:s-expr` boundary lifts with `(memory 0) (realloc ...) string-encoding=utf8
(post-return ...)`. The realloc is NOT mem.wasm's (`$hp` is un-resettable and grow-unguarded):
`WasmLispCompiler` appends a core `cabi_realloc` delegating to `__ronto_alloc`, one retptr
shim per string-RETURNING export (MAX_FLAT_RESULTS = 1), one shared `cabi_post_*` per
flat-result signature. The post-return restores HEAP_PTR to a per-call snapshot (`CABI_MARK_*`
cells 160/164/168) **guarded by the runtime intern count**, so intern records never dangle.
Bodies in `WasmExportRuntimeBuilder`; kind mapping
`WasmExportCompiler.componentPostReturnKind`.

A canonical export (`:wit`, a world's compound types: `.kb/wit.md`, "Compound types across an
export") answers its pointer itself, with no retptr shim, and its post-return is keyed by its one
core result (`cabi_post_i32` / `_i64` / `_f64` / `_f32` / `_void`); its types are declared between
the alias and the canon sections, a shim component per interface behind the lifts.

Purely additive: an export-free or scalar-export-only program's component is byte-identical.
Export names must match the component `label` grammar (`COMPONENT_EXPORT_NAME`, fix with
`:as`); `"run"` is reserved. Documented, not statically checked: I/O inside a SYNC export only
traps on a host reporting BLOCKED, which `:async t` removes; `--invoke` does not run `run`
first, so defvar-reading exports see uninitialized globals.

## `:async t` I/O exports
Flips the export's component function type to the ASYNC form
(`ComponentWriter.asyncFuncTypeScalars`, tag 0x43 vs sync 0x40 -- the ONLY byte difference of
an export that touches no memory; core module unchanged), so its task may block, like `run`'s.
Explicit opt-in, NOT auto-detected: funcall/apply route through the arity dispatchers, so a
conservative call-graph analysis would flip nearly every export and break the sync
byte-identity guarantee.

**The lift is the SYNCHRONOUS one over an async function type** (`canon lift` without the
`async` option; the component model's "stackful async" is that option without a callback, which
this is not). So everything of a sync export holds (CanonicalABI.md, "canon lift", "If the
`async` canonopt is not specified" and `flatten_functype`): the core function answers its
result, in memory past `MAX_FLAT_RESULTS` (1); the post-return is called; the parameters are
flat up to `MAX_FLAT_PARAMS` (16) -- `MAX_FLAT_ASYNC_PARAMS` (4) is an async LOWER's. Measured
2026-11-26 on wasmtime 51 (`--invoke`, a `bindgen!` host) and jco 1.42.0: parameters of 9 flats
arrive flat, a record of 18 as the pointer, a list answered is read back and released
(`.kb/wit.md`, "Compound types across an export", "An `async func`").

**Which calls of one instance overlap** (measured 2026-11-26, wasmtime 51: a `bindgen!` host
with `run_concurrent`, and a composed caller; CanonicalABI.md, `Task.needs_exclusive` and the
note under `Task.enter_implicit_thread`):

- Two async-typed calls do NOT: the second starts when the first's task has returned (a 300 ms
  sleep, then a call with no wait, both answered at 300 ms).
- **A SYNC-typed export runs while an async-typed one's task waits** (answered at 51 ms of
  that 300): a plain func ignores the backpressure, and the spec leaves it to the bindings.
  `wasmtime run --invoke` makes one call and shows none of this.
- So the call's mark is not the cells' alone. `cabi_realloc` takes it once per call into one
  set of `CABI_MARK_*` cells; the sync call made meanwhile found it taken, and its post-return
  popped to the WAITING call's mark and cleared it -- below what that call still held. Measured:
  an async export waiting in its own async import (the place the answer is written into is
  staged above the mark), one sync call of a record meanwhile, and the answered string came
  back with its pointer pair written into its 17th byte ("invalid utf8 encoding"); a flat
  `:string` pair of exports the same, at its 25th.
  **An async export that touches memory holds its mark in three locals while its function
  runs** (`WasmExportCompiler.waitsOverMemory`, `emitBody`): cells to locals and the mark
  cleared on the way in, back on the way out before the result is staged, so a call made
  meanwhile takes its own mark at the heap top and pops to it. +56 B per canonical export, +75
  for a flat `:string` one (`examples/wit/world/analyzer.lisp` 24,757 -> 24,819 B); a sync
  export and an async one of scalars keep their bytes.
- **A print does not overlap a call made meanwhile on `wasmtime run`** (measured 2026-12-23,
  wasmtime 51): an async export printing 300,000 bytes into a pipe whose reader slept 1 s / 2 s,
  called by a composed command that then called a sync export of the same instance: the async
  call answered the command only after 980 / 1,946 ms -- the host's stdout write holds the
  store -- and the sync export ran after it; the output intact. So the core's print bytes above
  HEAP_PTR and the adapter's page-5 cells are one call's at a time there. `wasmtime serve` 51
  takes a print whole: a handler printing 2 MB into a pipe read after 4 s answered in 68 ms, a
  started call's answer lowered meanwhile and the print both intact. A host whose stdout
  answers BLOCKED and runs other calls meanwhile (an embedder of its own) is not measured.
  The other way round, what the call made meanwhile keeps: a sync export interning a new
  symbol (a keyword by `intern`, a symbol by `read-from-string`) while an async export waited
  inside a `:blocking` call, then 3,000 bytes staged after that wrapper's pop -- the symbol
  still found (wasmtime 51).
- **`--no-gc --component` pops to a floor** (`NoGcWasmComponentBuilder.heapFloor`): where a
  `:blocking t` import is reached and a sync-typed export has a post-return, a global floor
  (init: heap base) is what the post-return pops to. The import's wrapper raises it to the heap
  top around the call and puts it back after (no fold for that import); a `:string` answer is
  lowered through `cabi_realloc_wait`, which raises the floor past the block, because the answer
  is written when the callee returns (CanonicalABI.md, sync `canon lower`'s `on_resolve`), and a
  call made before the waiting one resumes must not pop below it (that ordering not measured).
  Without the floor, measured 2026-11-27: "invalid utf8 encoding" from the string's 9th byte.
  +77 B for the pinned waiter (1,269 -> 1,346), +19 for a scalar-answering import; a program
  lacking either half (all-async exports, a printing program) is byte-identical.
- Pins: `WitOracleE2eTest.aComponentCallsWhatAnotherExportsOverCompoundTypes` (three composed
  components, the sync call made while the async one waits; the waiter on wasm-GC and on
  `--no-gc`).

**`:async t` is permanent, not a workaround**: WASI 0.3 has no synchronous write BY DESIGN
(blocking is a property of the task), so on a pure-0.3 import surface an I/O-bearing sync
export can NEVER work; importing 0.2 stdio was REJECTED as a permanent 0.2 island. jco 1.25.2
transpiles but cannot run it, via **TWO DISTINCT upstream gaps -- do not collapse them**: (a)
EXPORT-LIFT, jco assumes callback-style async and misreads the flat result; (b) IMPORT-SIDE,
jco references `FutureReadableEnd`/`FutureEnd`/`FutureWritableEnd` and defines none, so any
`future<T>`-typed WASI import dies with `ReferenceError`. (b) fires FIRST, through
`wasi:cli/stdout.write-via-stream`, for anything that prints. jco 1.42.0 (2026-11-26): (a) no
longer reproduces -- a flat async export of a Lisp `--component` and of a Java `--component
--no-wasi` component answers under node; (b) not re-measured.

Preview 1 / `--no-wasi` ignore `:async`; `--no-gc --component` lifts it the same way
(`.kb/no-gc-scalar-wasm.md`, "An `async func`"). Pinned by `componentAsyncExport*` +
`componentSyncExportWithIoWorksWhenTheHostDoesNotBlock` in `WasmLispCompilerIntegrationTest`,
`componentFetchInsideAsyncExport` (opt-in `RONTOLISP_HTTP_E2E=1`), ci-spec
`wasm-export-directive-does-not-disturb-run`.

## Shapes that do NOT use this pipeline
- **`--component --no-wasi` (GC reactor)**: `WasmComponentBuilder.buildReactor` wraps the ONE
  core module with no import block, adapter, mem module or `wasi:cli/run`; only `wasm-export`
  functions are lifted, sync by default over the core's OWN memory/`cabi_realloc`
  (`.kb/wasm-export-no-wasi.md`). The ONLY component shape whose `--invoke`d exports see
  top-level `defparameter` state.
- **`--no-gc --component`**: `NoGcWasmComponentBuilder` wraps the core adapter-free into a
  run-less reactor component that `wasmtime run --invoke` runs with ZERO flags when it imports
  nothing. Same sync-lift wiring, every index a cursor from 0; `:long` -> VT_S64, `:string` ->
  VT_STRING (`WasmExportCompiler.componentValType`) lifted with
  `canonLiftMemoryReallocUtf8PostReturn` (options in wasm-tools order, byte-pinned) against
  shims appended by `NoGcWasmCompiler.assemble()`. The reached `rontolisp:wasm-import`s are
  its instance imports (scalar ones lowered ahead of the core; string-involving ones through a
  GENERATED shim/fixup pair, `am.ik.wasm.WasmShimModules`) -- such a component needs a host or
  a composition, since `--invoke` satisfies no user import. A PRINTING program additionally
  gets `import-block-nogc-print.bin` + shim/bridge/fixup core modules implementing `fd_write`
  over `write-via-stream`, so its exports lift ASYNC automatically (user `:async` stays
  rejected); the instantiation cycle is broken with the wit-component shim/fixup funcref-table
  pattern, keeping the printing core byte-identical to plain `--no-gc`, and the two shim pairs
  compose. fd 1 only. `.kb/no-gc-scalar-wasm.md`.

## `--emit-wit`
`-o out.wasm --component --emit-wit` also writes `out.wit`; without `--component` (or without
a `.wasm` output) it is a clear CLI error, and the flag is a `CliOptionTable` flag (the
--simd dead-flag lesson). Rendering is `codegen.wasm.WitEmitter` over the `am.ik.wit` document
model (`.kb/wit.md`); the FIXED part is the per-variant `WasiWitDefinitions` document
(`base`/`sockets`/`http-server`/`nogc`/`nogc-print`), GENERATED by the test-side
`WasiWitDefinitionsGenerator` from fixtures under `src/test/resources/.../component/wit/`.
Per-export items are `WitItem.ExportNamed` nodes printed by `am.ik.wit.WitPrinter`; parameter
names are the Decl's own (`p0`, ... by default, or `:param-names`, or the world's names) and
are the labels encoded into the lifted functype. `componentWit()` exposes the text.

Output is BYTE-identical to `wasm-tools component wit` (1.252.0; still so on 1.263.0,
`WitOracleE2eTest` 2026-11-22) for every non-http-server variant; the http-server fixture deviates DELIBERATELY by restoring the handler interface's
`use types.{request, response, error-code};` clause, which that tool drops. Regeneration is
three-phase: `regen.sh` -> rebuild the jar -> `src/wasm-component/regen-wit.sh` -> re-run
`WasiWitDefinitionsGenerator` + `spring-javaformat:apply`. Pinned by `WasiWitDefinitionsTest`,
`WitEmitterTest`, `WitOracleE2eTest`, `componentCompileRecordsTheWitText`, `RontoLispCliTest`.

**A user import's world (`WitImportWorldEmitter`) is the component's TYPE, not the tool's text.**
It keeps `type` aliases and fully-qualified `use` clauses; the tool expands aliases and INLINES
every non-resource type a user import `use`s, because `WitComponentTypeEncoder` declares it
structurally (only a resource is aliased in from its owner). Invariants: the walk is the
encoder's (provided resources, `distinctDecls`, then `distinctCalls` -- an async-lowered
`connect`/`send`/`resolve-addresses` is a member too), it descends into `stream`/`future`, the
owner's block defines every type a `use` clause names (fixpoint over the user imports), a
non-resource type whose owner is no USER import is defined in place (no `use` into the fixed
template), and a resource with no bound member prints `resource x;`. Pin:
`WitOracleE2eTest#aUserImportsWorldDescribesTheTypeTheComponentCarries` (per interface: the
function set and each signature with every type expanded, against the tool's text). Measured
2026-11-26 (wasm-tools 1.263.0): wasm bytes unchanged everywhere; the WIT of a sockets, TLS or
`rontolisp:fetch` program changes, of hello, `uiop:getenv`+`uiop:quit` and a served fetch not.

`(rontolisp:wit-export "world.wit" :world w)` makes the world the authoritative export list.
That does NOT make `--emit-wit` a consistency check of the export side -- re-emitting
reproduces the input world's exports by construction. What `--emit-wit` uniquely reports is
the IMPORT side, which `wit-export` never reads (`.kb/wit.md`, "the export side is a FIXPOINT,
not a check").

## Components in a browser (jco)
Measured on jco 1.25.2 / Chrome 149 / Node 22.16 / preview3-shim 0.2.0; re-measure only
against a newer jco. `--no-gc --component` has ZERO browser dependencies (no imports, so
`jco transpile` emits a single self-contained ESM; jco camelCases the kebab export name); a
PRINTING one no longer runs through jco, deliberately. wasm-GC `--component` LOADS AND
COMPUTES in Chrome and SYNC exports return correctly -- the blockers are neither wasm-GC nor
JSPI nor our lift. **`preview3-shim` HAS NO BROWSER BUILD** (0.2.0), so a GC component in a
browser needs a hand-written 0.3 shim; jco destructures exactly **9 names** at module top
level and throws if any is missing (`environment.getEnvironment`, `stdout.writeViaStream`,
`stderr.writeViaStream`, `stdin.readViaStream`, `monotonicClock.now`, `systemClock.now`,
`preopens.getDirectories`, `types.Descriptor`, `random.getRandomU64`) -- for a non-I/O export
they only have to EXIST. Node 22.16 has no JSPI. User half: `doc/{en,ja}/compiling/wasm.md`.

Re-measured 2026-09-12 on jco 1.33.0 / node 24.19 (Linux) for the IMPORT-bearing shapes: a
`--no-gc --component` with `:string` imports transpiles with `--map env=./env.js` and runs
against a plain JS module (`hostLog("module initialized")`, typed strings both ways) with NO
JSPI flag; the wasm-GC `--component` of the same WIT world transpiles but throws
`WebAssembly.promising is not a function` at instantiation until node gets
`--experimental-wasm-jspi`, because its fixed `wasi:cli/run` export is an async lift. So the
no-gc component is the JSPI-free typed-string component for a browser host, at 1,027 B against
2,650 B (`.kb/no-gc-scalar-wasm.md`).

## User WIT-interface imports (`canon lower`)
`rontolisp:wit-import` under `--component` becomes a component-level **instance import** whose
functions are `canon lower`ed into the core module (`appendUserImports`: instance type +
import + per-function alias + lower (memory 0 / realloc = mem.wasm's `cabi_realloc` = core
func 0 / utf8, exactly when the call touches linear memory) + one synthesized core instance
per interface; `WitComponentLevelTypes` owns the component-level type section and the
resource collection behind it). Every downstream hardcoded index shifts by the user-import
counts, so **zero imports = zero shift = byte-identical**.

**Serve (`build`) has NO serve adapter and ONE block**: http.lisp IS the HTTP glue, so its
`wasi:http/{types,client}@0.3.0` interfaces are the fixed surface, lowered FROM
`import-block-http-server.bin` (instances 0=clocks/types, 1=http/types, 2=http/client,
3=random, 4=system-clock, 5=monotonic-clock, 6=cli/types, 7=stdout, 8=stderr).
`WasmComponentBuilder.lowerFixedFromBlock` emits every `appendUserImports` member kind against
the block's instances; `appendUserImports` there carries only ADDITIONAL user interfaces
(`WasmServeComponentBuilder.additionalImports` partitions the list and is what `WitEmitter`
gets, so the fixed surface is not double-declared).

The builder lifts the core's `handle` wasm-export with `canon lift (memory, utf8, async)`
against `async func(request: own<request>) -> result<own<response>, error-code>`, built over
the block's NAMED aliases (`WasmComponentBuilder.T_HANDLE_FUNC`; anonymous
structural types in an exported functype fail validation), into `wasi:http/handler@0.3.0`; the
response is delivered mid-task via `canon task.return`. Serve+fetch selects the SAME block
(bindings merged by `WasmComponentImportCompiler.mergeByIface`, shared preview1 bridge
`adapter-http-server-p1.wat`). The serve core has no `cabi_realloc` of its own
(`componentStringAbi` is `component && !serve`) and needs none.

### A user import of an interface of the fixed surface
**Invariant (2026-11-28): on the base variant a `%component-import` of an interface the import
block declares (`BLOCK_INTERFACES`, the block's own: the sixteen of `wasi:cli`,
`wasi:clocks`, `wasi:filesystem`, `wasi:random`) is lowered FROM the block's instance
(`lowerFixedFromBlock`), never imported again: one instance import serves the adapter and the
program, one `descriptor` type both.**

- **What it binds is checked first** (`validateFixedMembers` -> `WasiSurfaceBindings`, in
  `build` and `wasiMembers` alike, ahead of any prune): each function is one the template
  declares (pinned equal to the block) and declared alike, `WitStructure` of both (async,
  parameter names and types, result, every type's structure, case for case). The host checks
  the block's type, never the program's, so this is the host's check made by the compiler: a
  trimmed `error-code` would read another case's discriminant. A drop names a resource the
  interface has; a task-return and an `exportUses` stay refused.
- A drop's resource and the resources an async type reaches join `FixedSurface.bound` (the
  pruned block must still export what they project), and the resources the base wiring
  projected (`descriptor` for `drop-desc`) are handed to `lowerFixedFromBlock`, so one is
  projected once.
- **Decided by measurement** (wasmtime 51.0.0, wasm-tools 1.263.0) against importing the
  program's WIT where the pruned surface lacks the interface: that premise fails for a program
  opening no file through the runtime -- `fd_close` keeps `wasi:filesystem/types` (`resource
  descriptor;`) in the pruned block, so a `create-directory-at` + `read-directory` + `stat`
  probe failed validation (`import name wasi:filesystem/types@0.3.0 conflicts`, 62,712 B),
  and `--optimize=off` keeps the whole block anyway. Bound from the block the probe is
  62,766 B and runs; beside `with-open-file` and `delete-file` 474,376 B, one import, runs;
  `--optimize=off` runs; `--emit-wit` is the tool's reading byte for byte.
- **The block declares every function** (`core.wat`), so a program may bind `get-type`,
  `sync`, `wait-until`, `get-random-bytes` ... too. Cost: every `--optimize=off` component
  +728 B (`(print "Hello World!")` 302,160 -> 302,888); a pruned one nothing: 23 components
  and their WIT byte-identical (hello, wait-for, getenv, async stdin, files, quit, a served
  wait-for, the sockets merge, `Hello.java`, the shop, `PageHits` in Java, Lisp and Clojure,
  page-hits-server, `Echo.java`, the Java HTTP server, Clojure demo and serve-html, Scheme
  queens, Starlark targets, safetensors-check, mnist-show, the resource app). The serve variant is
  unchanged: its monotonic-clock binding is checked against the serve template, its other
  surface interfaces still refused (`rejectAdapterImportCollisions`), and a served component
  has no filesystem, so there a program's `wasi:filesystem` is a user import as its WIT
  writes it (`httpHandlerReadsADirectoryAsAStreamOfValuesUnderWasmtimeServe`).
- Pins: `WasmComponentImportCompilerTest#anInterfaceOfTheWasiSurfaceIsBoundFromItAsItDeclaresIt`
  (one import; the refusals), `WitOracleE2eTest#anOptimizedComponentThatUsesEveryWasiInterfaceKeepsThemAll`
  (a binding beside the runtime's files, the world the tool's), `ComponentImportBlockTest`,
  `examples.yaml`'s `wit/filesystem/Notebook.java` (`get-type` and `java.nio.file` beside the
  binding; the interpreter, the JVM and `wasmtime run --dir .` alike).

Guest-side marshalling, the settled type tiers, the `result`-as-envelope design, the member
pruning that replaces the tree shaker on this path, and the `pointer not aligned` trap:
`.kb/wit.md` ("Component imports"). `examples/wit/keyvalue` runs against wasmtime's REAL
`wasi:keyvalue` host (`-S keyvalue=y`). Encoders pinned by `ComponentWriterTest`, E2E by
`WasmLispCompilerIntegrationTest`; limitations in `doc/{en,ja}/guides/wasm-component.md`.
