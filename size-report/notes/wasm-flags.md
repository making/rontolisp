## What is measured

[`programs/`](../programs) holds the programs, which exist only to be measured:

| Directory | Program |
| --- | --- |
| [`programs/hello_world/`](../programs/hello_world) | Write `Hello, World!` to stdout, and nothing else |
| [`programs/pi_approx/`](../programs/pi_approx) | Approximate pi with the Leibniz series, 1,000,000 terms, to 15 decimal places |
| [`programs/dom_reactor/`](../programs/dom_reactor) | A browser-facing reactor: four host DOM imports, four exports a page calls, a recursive `fib`. No stdout, no `_start`, nothing to print -- the shape a module takes when the host is a web page |
| [`programs/zlib/`](../programs/zlib) | Read gzip data from stdin, decompress it -- the Lisp program with [chipz](https://github.com/froydnj/chipz) 0.8, the Java one with `java.util.zip` -- and write the octets to stdout |

Each is written twice, in Common Lisp and in Java (`(Java)` in the table): the
same program, checked by the same line. A `.java` file is the Java program, and a
JDK runs it to the same output -- `java HelloWorld.java`, `java PiApprox.java`,
`java Zlib.java`, and [`JdkPage`](../programs/dom_reactor/JdkPage.java) for
`dom_reactor`, whose page a JDK does not have.

The two micro programs follow
[wado-lang/wado `wasm-size/`](https://github.com/wado-lang/wado/tree/main/wasm-size),
a cross-language Wasm size comparison, so the rows can be read next to C, Rust,
Zig, Moonbit and Wado. `dom_reactor` follows
[kanryu/hike-lang `examples/browser/main.hike`](https://github.com/kanryu/hike-lang/blob/main/examples/browser/main.hike);
it is the same page, import for import and literal for literal.

**Which programs have a `-nogc` companion, and why.** `--no-gc` takes only
`(defun ...)`, `wasm-import` and `wasm-export` at top level and has no `format`,
so the two micro programs need a second source. `zlib` gets no `--no-gc` row at
all -- that backend has no arrays, so a deflate library cannot be expressed
there. `dom_reactor` needs no companion for the opposite reason: it is already
inside the subset, so ONE source measures both lowerings of the same program and
the two rows differ only in the backend. It has no `--component` row either --
its import names are the page's (`js_set_text`), and the component model wants
lower-kebab-case. A Java program has a companion where the Lisp one has: `--no-gc`
takes a class of public static methods and no `main`, and has no `printf`.

**`dom_reactor` in Java declares its imports in WIT**, the way a Java program
imports anything: [`dom.wit`](../programs/dom_reactor/dom.wit), the interface
[`Page`](../programs/dom_reactor/Page.java) over it, and a `ServiceLoader` lookup.
So its imports are `page:dom/env`'s `js-log` where the Lisp ones are `env`'s
`js_log`, and [`host.mjs`](../programs/dom_reactor/host.mjs) answers either.

**`zlib` is the same program as its upstream namesake**, down to the 8192-byte
input buffer the C and Zig versions use: read all of stdin, inflate, write the
octets to stdout. Nothing is embedded and nothing is reported.

**The Java row is a decompressor written for this**: rontolisp's own
`java.util.zip` over a streaming decoder in its runtime, whose input and output
are a buffer at a time where the Lisp program holds both whole.

**The Lisp row is a third-party library**: an inflate state machine over typed bit
buffers, the Huffman tables, a 32 KB window and CRC32, compiled in from its
unmodified sources. It also **carries the runtime, not just the library**: chipz calls
`apply`, which turns the embedded `eval` runtime on, and uses `catch`/`throw`,
which puts the module in EH mode -- hence the exception-handling flag at run time
and why the unoptimized row is hundreds of KB rather than the ~100 KB the inflate
code alone would be. Both are properties of the library's source, not of how the
program was written. chipz is `ql:quickload`ed from the live Quicklisp dist, so
the row tracks whatever version the dist serves; the pinned copy `ChipzE2eTest`
runs against is `src/test/resources/chipz/`.

**Every module is checked before it is measured**, or a module that stopped
working would be reported as a smaller number:

| Program | How it is checked |
| --- | --- |
| `hello_world`, `pi_approx` | Must still print the right answer under `wasmtime` |
| `zlib` | Prints nothing, so the check is stronger: gunzip 65,536 octets (8 distinct 64-byte lines x 128, so the first block runs the literal and short-match paths and the rest runs long back-references through the window) and require the output to equal the original byte for byte |
| `dom_reactor` | `wasmtime` cannot run it at all -- its imports come from a host page's `env` module, which no WASI runtime supplies. [`host.mjs`](../programs/dom_reactor/host.mjs) stubs the four DOM calls, drives the four exports, and pins the WHOLE transcript: every string the module hands out, not just the two integers it returns. A module that loses a literal, reads the wrong length or folds a branch away still instantiates and still returns the right integers; only the text catches it. Without `node` on PATH these rows are measured but not run |

## Reading the numbers

**`Module` and `WASI` are read out of the artifact**, not restated from the
flags. `core` vs `component` is the wasm header; `command` starts itself
(`_start`, or an exported `wasi:cli/run`), `reactor` waits for the host to call a
named export, which is what `--no-gc` emits. A component embeds a Preview 1
adapter; the column reports what it imports from outside, not that.

**One name per WASI generation.** Preview 1 carries no version -- it is the
import module `wasi_snapshot_preview1`; later generations version each interface
(`wasi:cli/stdout@0.3.0`). The tables fold those back: WASI 0.3 is Preview 3.

**`--optimize` is on by default; the baseline opts OUT with `--optimize=off`.**
Without it a module carries the whole prelude -- ~124 KB for `hello_world`, 99.6%
of which nothing in the program reaches. `--optimize` is the dead-code
tree-shaker, and it is what turns that into a few hundred bytes. Only tree-shaken
numbers are worth comparing, which is why the baseline rows spell themselves
`--optimize=off` rather than leaving the flag cell empty -- an empty cell now
means "default", which since the flip is the optimized build.

**The unoptimized micro rows ARE the prelude**, so they move when it does: they
grew by ~2.3 KB when `fill` joined it, and `--optimize` takes both back to the
same bytes as before.

**`--optimize=size` only shows up on a big program.** On both micro programs it
measures the same as plain `--optimize` -- there is nothing left to trade once the
tree-shaker has run. On `zlib` it was another 23% when first measured (551,644 ->
425,815), because there the fused integer trees and unboxed locals it drops are
spread over a whole library rather than a dozen forms.

**`--component` costs about 1.1 KB.** It re-frames the module as a Preview 3
component; the canonical-ABI adapters and the type section are the whole
difference. Its imports are then stated as a WIT world rather than as `fd_write`.

**wasm-GC modules are not like-for-like with C or Zig.** rontolisp's default WASM
backend is wasm-GC: strings and objects are host-managed GC types, so the module
ships no allocator, no `malloc` and no linear-memory bookkeeping, while every
Preview 1 row from a linear-memory language carries its own heap. The comparable
rows are the `--no-gc` ones, which emit a plain MVP core module.

**Raw and compressed bytes do not move together.** Duplicate text is what a
compressor collapses for free, so a change that removes redundant strings moves
the raw number and barely the gzipped one -- the Worker table, which counts gzip,
has shown raw down on every row and gzip within a percent either way.
`.kb/size-measurement.md` has the other two ways "smaller" splits into numbers
that disagree.

## What made the `zlib` rows smaller

Each stage below is a compiler change measured on this row, newest understanding
first in each pair of numbers (`before -> after`). Percentages are of the
`--optimize=size` row unless stated. They are a log, not a chain: they were
measured as they landed, so the numbers do not form one continuous sequence.

| Stage | What it removes | `--optimize=size` | Written down in |
| --- | --- | --- | --- |
| Dead-branch pruning | chipz ships a whole bzip2 decoder a gzip program never reaches; the `case`/`typecase` arms anchoring it fold, and the condition-runtime narrowing drops the format renderer and the unreachable seeded-condition arms | (why the rows sit far below chipz's source size) | `.kb/library-defun-pruning.md`, `.kb/error-handling.md` |
| Duplicate-body fold | A `defstruct`/`define-condition` accessor compiles to the same bytes as its siblings; 362 bodies of which 48 were byte-for-byte copies | **-4.9%** (137,430 -> 130,658) | `.kb/optimize-dead-code-elimination.md` |
| A named function is not a function value | `(mapcar #'f xs)` compiles to the direct call, so a dispatcher's fan-out stops keeping dead-path callees reachable (`STRING=`, 2,449 B, was one) | **-2.8%** (130,658 -> 127,026); -2.2% at `--optimize` | `.kb/optimize-dead-code-elimination.md` |
| Lazy signal messages | An uncaught condition is a bare trap here and a typed throw's payload has no reader, so no signal site compiles its message render; where no code can HOLD a condition, the report renderer and `:report` lambdas go too | **-7.8%** (127,026 -> 117,118) | `.kb/error-handling.md` |
| One generic `length` | An unpinned `length` site used to inline the whole sequence-type ladder, ~300 bytes each, 66 copies here = 13.6% of the module. Now one shared `_seq_len`, matching the JVM backend | **-8.1%** (105,393 -> 96,834) | `.kb/length-runtime.md` |
| Dispatchers list only selectable branches | `decompress` is a defgeneric with 18 method variants; the program's one call can select two. The other sixteen and the pathname/stream helpers only they called shake out | **-14.0%** (96,834 -> 83,269); -16.1% component, -10.6% JVM | `.kb/optimize-dead-code-elimination.md` |
| Per-slot value sets | chipz picks the state machine off a slot READ (`(ecase (inflate-state-data-format state) ...)`), so the caller-constant fold stopped one hop short. Tracking each slot's value set deletes the zlib/deflate arms; the labels lowering then stops building closures for unreferenced state functions | **-7.0%** (83,269 -> 77,444); -7.3% at `--optimize`, -6.9% component, -9.1% JVM, and the no-flag module moves too (298,934 -> 294,968) | `.kb/library-defun-pruning.md`, `.kb/flet-labels.md` |
| Constant tables cost their own bytes | ~700 elements of `(coerce '(...) '(vector (unsigned-byte 16\|32)))` used to be built cons cell by cons cell at startup, ~11.8 B/element; now baked into static data at the element width, 4 B/element | **-15.6%** (191,872 -> 161,976) -- more than the tables, since a specialized vector also stops boxing and unpins the general-array and cons paths | `.kb/pure-builtin-fold.md`, `.kb/packed-integer-vectors.md` |
| Declarations drive the array accessors | chipz declares `(simple-array (unsigned-byte 8) (*))` nearly everywhere and those used to be parsed no-ops: every rank-1 `aref` carried the full representation dispatch, 196 B a site, 21% of instruction bytes | **-8.0%** (161,976 -> 149,054); -5.4% at `--optimize` | `.kb/declarations-type-checks.md` |
| Symbol names stop being shipped three times | Once for the `_lookup` registry, once as a single-colon alias nothing could address, once inside a `"No applicable method: X on "` sentence per generic; plus interning a layout's print name as a view into its own tag | -1.2% (2,235 bytes), and it is the DATA section, not code | `.kb/symbol-runtime-api.md`, `.kb/instance-syntax.md` |
| Byte-only sequence I/O skips the character arm | `read-sequence`/`write-sequence` used to pick bytes vs characters off a runtime `(stringp seq)` test even for a visibly byte vector, carrying the `read-char` runtime (649 B) dead | **-657 B** (125,738 -> 125,081); -1,009 B on a print-free byte-loop micro program | `compiler/SequenceIoNarrowing` |

Two things those numbers do NOT mean. Only code is shared by the duplicate-body
fold, never identity: `(eq #'f #'g)` stays `NIL` for two identically-bodied
functions. And the `%string-concat` half of the sequence-I/O work pays -46% on a
print-free concat micro program but nothing here, because chipz keeps the printer
reachable through its own `princ-to-string` uses and the `apply`-pulled `eval`
runtime.

Every module still gunzips the fixture byte-for-byte on all four backends after
every one of these.

## Cross-language context

`hello_world`, `pi_approx` and `zlib` are quoted from the upstream README
(measured there on 2026-08-03 with wasi-sdk 25.0, rustc 1.97.1, Zig 0.15.2,
Moonbit 0.1.20260803) -- **not** re-measured here, so read them as context rather
than as a controlled benchmark. Each language is built with its own
size-optimization flags, and the rontolisp rows are the table at the top of this
file. `dom_reactor` is the other kind: one program against one other language,
measured here, section by section.

### hello_world

| Language | WASI | Size (bytes) |
| --- | --- | ---: |
| wado | Preview 3 (component) | 1,974 |
| c | Preview 1 | 3,829 |
| zig | Preview 1 | 4,449 |
| moonbit | Preview 1 | 9,227 |
| rust | Preview 1 | 40,365 |

### pi_approx

A float-PRINTING program carries the shortest-round-trip digit selection
(Schubfach; `.kb/format.md`): the default level and `--optimize=off` recompose
the powers of ten from a 523-byte table (about 1 KB for a program that prints a
float), `--optimize=size` makes the products in a 272-byte window of linear
memory instead. The `--no-gc` rows print the digits it selects. The GC rows
render 15 places: Lisp's `~,15F` rounds the scaled value and needs the
selection for a large one only, Java's `%.15f` rounds the selected digits half
up.

| Language | WASI | Size (bytes) |
| --- | --- | ---: |
| wado | Preview 3 (component) | 6,034 |
| zig | Preview 1 | 10,608 |
| c | Preview 1 | 18,105 |
| moonbit | Preview 1 | 22,986 |
| rust | Preview 1 | 59,753 |

### zlib

Same program in every row -- gzip on stdin, decompressed octets on stdout -- with
one thing worth keeping in view: the rontolisp row in Lisp is a dynamic language's
whole runtime plus a library that pulls in `eval` and exceptions, where the others,
the one in Java too, are a decompressor and nothing else.

| Language | WASI | Size (bytes) | What it does |
| --- | --- | ---: | --- |
| wado | Preview 3 (component) | 16,237 | stdin + gzip decompress (`core:zlib`) |
| zig | Preview 1 | 20,072 | stdin + gzip decompress (`std.compress`) |
| c | Preview 1 | 34,484 | stdin + gzip decompress (zlib 1.3.1) |
| rust | Preview 1 | 89,069 | stdin + gzip decompress (zlib-rs) |

### dom_reactor

Against
[hike-lang](https://github.com/kanryu/hike-lang/blob/main/examples/browser/main.hike)
at `e5e568c`, a hand-written non-GC toolchain emitting the same page: same four
imports, same four exports, same eleven literals, which is why this program's
literal text is written to fixed lengths. Section by section rather than total
against total, because a total is decided by things neither compiler is being
judged on.

| Section | hike | rontolisp `--no-gc` |
| --- | ---: | ---: |
| total | 1,490 | **847** |
| `gzip -9` | 932 | **609** |
| code | 299 | **191** |
| data | 451 | **440** |
| imports | 78 (4) | 78 (4) |
| exports | 378 (24 entries) | **69 (5)** |
| types | **31 (6)** | 36 (7) |
| globals | 56 | **none** |
| custom (`target_features`) | 148 | **none** |

**The total is the least informative row**, and here it is mostly a build flag.
hike's build line carries `-Wl,--export-all`, so its export section is every
internal function plus the linker's own symbols -- 378 bytes for 24 entries where
the page calls four -- and exporting everything also keeps its thin wrappers and
its globals reachable, so they cannot be inlined or dropped. Rebuilding it with
only those four exported was **measured at roughly 30% off the module**, most of
it outside the export section; its 148-byte `target_features` section -- a record
of the wasm features its objects were built with -- is strippable metadata on top
of that. Read `code` first.

Two rows are worth reading past their totals:

- **data, 440 against 451, of which the literal TEXT is 433 against 443.** This
  backend packs literals with no NUL terminator and no alignment padding, and a
  literal that only ever crosses to a host import carries no `[len]` header
  either -- such a site is lowered as two compile-time constants, so the header
  would be four bytes nothing reads (`.kb/no-gc-scalar-wasm.md`). Eleven
  literals, 44 bytes.
- **types, 36 against 31 -- the only section still larger.** Not a deduplication
  failure: seven entries, all used, none duplicated. The extra one is `fib`'s
  `(i64) -> (i64)`. Integers here are i64, exact to 2^63, so `fib` cannot share a
  type with the `(i32) -> (i32)` export the way a 32-bit implementation's can.
  That is the value model's price, and it is five bytes.

The same discipline in the other direction:
`.kb/optimize-dead-code-elimination.md`, "What an external optimizer still
finds", on why a residue is neither a ceiling nor a measure of what is left.

## Flags

| Flag | What it does |
| --- | --- |
| `--optimize` | Dead-code-eliminate: keep only what `_start` and the exports reach |
| `--optimize=size` | The above, plus trade speed for size -- drops fused integer trees and unboxed locals. Costs up to 6x the runtime on integer-heavy code |
| `--component` | Emit a Preview 3 component instead of a Preview 1 module |
| `--no-gc` | Emit a plain MVP core module: no wasm-GC, numeric subset only, exports rather than `_start` |
| `--no-wasi` | No WASI imports at all; a reactor with `_initialize` instead of `_start` |
