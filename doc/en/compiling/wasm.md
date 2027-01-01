# Compile to WASM

Give `rontolisp` an output path ending in `.wasm` with `-o`, and it compiles the
source to a WebAssembly binary instead of interpreting it. As with the JVM
backend, the output extension selects the target, and the binary is emitted by
hand without a third-party assembler. Examples below assume
[wasmtime](https://wasmtime.dev/) 50+, which enables wasm-GC and
exception-handling by default:

```bash
echo '(print (+ 1 2))' > hello.lisp
rontolisp hello.lisp -o hello.wasm
wasmtime run hello.wasm
```

```lisp
(print (+ 1 2))
```

```
3
```

An older wasmtime is not a substitute. Releases before 48.0.4, and 49.0.0 and
49.0.1, can lose a value held across a call that exits by a condition or a
`throw`, and the program then traps or reads another object
([GHSA-hw8m-q44c-ggrf](https://github.com/bytecodealliance/wasmtime/security/advisories/GHSA-hw8m-q44c-ggrf)).
A host that embeds wasmtime needs the fix too: Spin has it from 4.2.2 on, and
wasmCloud's `wash` from 2.11.0 on.

## Choosing an Output

Two independent choices determine the shape of the output:

- **Value model.** By default, values live on the WebAssembly **GC heap**
  (integers as `i31ref`, boxed as a signed 64-bit struct past the fixnum
  range and as a limb-based big integer past that, floats boxed in a struct), which supports the **full
  language** but requires a wasm-GC capable runtime (wasmtime 50+, Node 22+,
  current browsers). `--no-gc` instead lowers a **pure-compute subset** of the
  language onto unboxed `i64`/`f64` scalars and linear-memory strings — the
  result is a plain MVP module that runs on **any** WebAssembly engine and is
  orders of magnitude smaller.
- **Packaging.** By default the output is a **WASI Preview 1 core module**.
  `--component` wraps it as a **component**: on the GC path a WASI 0.3
  component with full I/O over the async canonical ABI, on the `--no-gc` path a
  compact typed reactor component that runs with no host flags at all.
  `--no-wasi` drops the WASI imports, turning either packaging into a
  pure-compute library ("reactor"): a Preview 1 module a host instantiates
  with no import object, or — with `--component` — a **reactor component
  that imports nothing** and runs its top-level forms at instantiation.

Crossing the two axes gives the six shapes:

| Output shape | Flags | Language | Runs on | Details |
| --- | --- | --- | --- | --- |
| WASI command module | (none) | full | wasm-GC engine with WASI Preview 1 (`wasmtime run`) | [wasm-GC core module](../guides/wasm-gc-module.md) |
| Library (reactor) module | `--no-wasi` | full (pure-compute exports) | any wasm-GC engine, no imports needed (Node 22+, current browsers; `--host-random` and `--host-output` add one host import each, `--host-fetch` two, `--host-sockets` the socket functions, `--host-timer` up to four that only a JSPI host answers) | [`--no-wasi` reactor mode](../guides/wasm-gc-module.md#no-wasi-reactor-mode) |
| WASI 0.3 component | `--component` | full, plus component-only I/O (`rontolisp:fetch`, TCP sockets) | wasmtime 50+ or another component host with wasm-GC | [WASI 0.3 component](../guides/wasm-component.md) |
| Reactor component | `--component --no-wasi` | full (pure-compute exports) | any component host with wasm-GC, empty import object | [Reactor components](../guides/wasm-component.md#reactor-components---component---no-wasi) |
| Plain core module | `--no-gc` | numeric/string [subset](../guides/wasm-nogc.md#eligible-subset) | **any** WebAssembly engine, even without wasm-GC or SIMD | [Non-GC output](../guides/wasm-nogc.md) |
| Compact typed component | `--no-gc --component` | numeric/string [subset](../guides/wasm-nogc.md#eligible-subset) | any component host, **zero flags** | [Compact component output](../guides/wasm-nogc.md#compact-component-output---no-gc---component) |

Rule of thumb: pick the **value model** by what the code needs — the full
language means the GC heap; a numeric/string kernel that fits the subset gains
universal portability and a hundreds-of-bytes binary from `--no-gc` — then pick
the **packaging** by the host: a component host gets `--component`, a plain
engine or JavaScript embedder gets a core module.
To ship the WASI command module as one executable that needs no wasmtime, see
[Compile to a Native Executable](native.md).

On the wasm-GC outputs a call in tail position is a WebAssembly tail call
(`return_call`), so a loop written as tail recursion runs at any depth: a direct
call, a call through a function value or `apply`, a call in the tail of a `cond`,
`case`, `when`, `flet`, `labels` or another built-in macro or of an inline
`((lambda ...) ...)`, and the value of a `return-from`/`return` that leaves the
function, from a loop body too. A call inside a special binding,
an `unwind-protect` or a `handler-case` keeps its frame. The engine must support
tail calls (wasmtime, Chrome 112+, Firefox 121+, Safari 18.2+).

## Host Boundaries

Two complementary directives declare what crosses the module/host boundary:

- [**`rontolisp:wasm-export` / `rontolisp:wasm-import`**](../guides/wasm-host-boundary.md)
  spell out the boundary by hand, in rontolisp's own type designators (`:int`,
  `:float`, `:string`, `:s-expr`, ...). The same directive compiles into four
  different host contracts depending on the output shape (raw core function,
  typed component-model export, ...). Under `--no-wasi`,
  [`--emit-js-glue`](../guides/wasm-host-boundary.md#generating-the-host-glue---emit-js-glue)
  writes the JavaScript half of that boundary from the same declarations, and
  `--emit-worker-entry` a Cloudflare Worker's `index.js` over it.
- [**WIT contracts (`wit-export` / `wit-import`)**](../guides/wit-contracts.md)
  drive the boundary from a `.wit` file — one contract, checked on every
  backend, with per-backend implementations (typed component-model exports
  under `--component`, provider callbacks on the interpreter and the JVM, and
  under `--no-wasi` [canonical-ABI imports the glue answers](../guides/wasm-host-boundary.md#wit-interfaces-beyond-the-flat-set),
  `wasi:keyvalue` over Workers KV, `wasi:config` from a Worker's env and
  `wasi:blobstore` over its R2 buckets included).
  Also covers [`--emit-wit`](../guides/wit-contracts.md#emitting-the-wit-world---emit-wit)
  and [`--scaffold-wit`](../guides/wit-contracts.md#scaffolding-an-implementation---scaffold-wit).

## Running a Component in a Browser

`jco transpile` turns a component into plain JavaScript that runs in a page:
see the [browser guide](../guides/wasm-browser.md) for what works today (a
`--no-gc --component` needs nothing at all, a wasm-GC `--component` loads and
computes but cannot yet print) and, at the end, a complete Node + browser
walkthrough for calling a `--no-wasi` / `--no-gc` reactor module by hand.

## Cross-Cutting Flags

### Optimize (Tree Shaking)

Compilation drops every function unreachable from the module's roots (its
exports and the `_start`/`_initialize` entry) and renumbers the survivors.
Unused WASI imports are removed too, so a pure-compute reactor module is a
handful of functions:

```bash
echo "(defun fact (n) (if (<= n 1) 1 (* n (fact (- n 1)))))
(rontolisp:wasm-export 'fact :params '(:int) :returns :int)" > fact.lisp
rontolisp fact.lisp --no-wasi -o fact.wasm
wasmtime run --invoke fact fact.wasm 5      # => 120, from a ~1.8 KB module
```

Pass `--optimize=off` and the module instead embeds the **entire** runtime
(printer, rational, string, reader and `eval` helpers, the WASI import slots, …)
regardless of what the program actually uses, because function indices are then
held fixed: the same `fact` module is ~155 KB rather than ~1.8 KB.
The shaking is behavior-preserving: it walks the call graph from
the actual `call` instructions, so anything reachable (including code an
embedded `eval`/`load` dispatches to) is kept. It applies on **every** output
shape, `--component` included. The
same levels also dead-code-eliminate the [JVM output](jvm.md).

Reachability is only the first cut. The optimizer then decides every runtime
type test the module can answer for itself: a wasm-GC value can only be what
the module's own constructors built, so in `fact` -- whose numbers enter as an
`:int` and never become a float or a ratio -- the generic arithmetic's float and
rational arms are proved dead and dropped, the helpers that only those arms
called go with them, and a call that merely forwards its arguments to another
function is redirected past the hop. What stays is what the program can reach:
`fact` keeps the exact-integer promotion past 64 bits, because its product can
overflow and the answer must not wrap.

The dead functions take their baggage with them: the WASI imports only they used,
the type definitions nothing left names, and the static string data no surviving
code still addresses — a printed literal's module is a few hundred bytes rather
than the whole runtime's string table. Inside the functions that stay, the code no
path reaches (what follows a branch, a `return` or a trap in the same block) goes
too, as does a block no branch jumps to; its instructions stay. And the locals of a
function whose values are never needed at the same time share one slot: the module gets
smaller, its gzipped size by four to six times the bytes its raw size loses, and a large
function compiles faster in an engine that compiles each function at its first call, as
node's V8 does.

What static data survives is stored compressed where that saves 16 KiB or more:
the module's start function writes it back into linear memory before anything
else runs, a few milliseconds for a megabyte. A large program's module loses
about a fifth of its bytes that way (the Spring example's, 5.8 MB to 4.7 MB),
while its gzipped size grows a little, since compressed data compresses no
further. A `--no-wasi` module (a Worker) stores it compressed too: raw bytes are
what its size is asked in, and gzip moves only a few percent either way. A `wasmtime serve`
component keeps its data as it is, because it would decode it once per instance.

Definitions that compile to byte-for-byte identical bodies — typically the
accessors a `defstruct` or `define-condition` generates — are emitted once, with
every call redirected to the shared body. Only the code is shared: each function
keeps its own identity, so `(eq #'f #'g)` stays `NIL`.

Naming the function outright helps here. `(mapcar #'double xs)`, `(reduce #'+ xs)`,
`(sort xs #'<)` and `(funcall #'double x)` compile to the same direct call
`(double x)` does, rather than making `double` a first-class value and calling it
through the runtime's per-arity dispatcher. Two things follow: the call itself is
cheaper, and a function nothing else reaches stops being reachable through that
dispatcher — which is often what keeps whole swathes of a library in the artifact.
Pass the same function as a computed value (a variable, a `lambda`, a designator
built at run time) and the dispatcher comes back, as it must.

That floor does not depend on how the program spells the write. A constant text
is rendered at compile time and emitted as bytes, so `print`, `princ` + `terpri`,
`write-string`, `write-line` and `(format t "Hello, ~a!~%" "World")` all leave the
runtime printer behind and land within a few dozen bytes of each other (under 600 B
as a core module, under 1.8 KB as a component). What is left of the static data is
only what the program itself writes: the printer's own fixed strings — `NIL`, the
list punctuation, the float specials, the character names — go with the printer.
Print a computed value and both come back, as they must.

A value the compiler can work out for itself is not a computed value, though. A
call to a **pure built-in whose every argument is a literal** — `(* 6 7)`,
`(/ 1 3)`, `(length "Hello World!")`, `(concatenate 'string "Hello" " " "World!")`,
`(string-upcase "hi")` — is evaluated at compile time and the call is deleted, on
every backend that compiles (the interpreter still evaluates it at run time, which
is the same answer). That happens before the printer fold above, so
`(princ (* 6 7))` reaches the very same floor as `(princ 42)` and
`(format t "~a~%" (length "abc"))` the same as `(format t "~a~%" 3)`; a ratio
folds like an integer, so `(print (/ 1 3))` is `(print 1/3)`. Redefine one
of those names — a `defun`, a `defmethod`, an `flet` — and your definition wins:
the compiler stops folding that name anywhere in the program. `--dynamic` turns
the whole thing off, since every name there resolves at run time.

A literal lookup table is folded the same way, and there the saving is the table
itself: `(coerce '(0 #x77073096 …) '(vector (unsigned-byte 32)))` and
`(make-array n :element-type '(unsigned-byte 8) :initial-contents '(…))` become
the specialized vector they build, which the module carries as static data at the
element width instead of building a list of boxed integers at startup — around 4
bytes an element for a 32-bit table rather than 12. Each evaluation of the form
still yields a fresh, independently mutable vector, exactly as the call did. An
element that does not fit the declared width is not folded; the run-time builder
masks it, as it always has.

On the `--component` path the **wrapper shrinks with the core**, not just the core
itself. Which WASI 0.3 interfaces a component imports follows from what the program
can actually reach: `(print "Hello World!")` compiles to a component importing
`wasi:cli/types` and `wasi:cli/stdout` and nothing else — no `wasi:filesystem`, no
`wasi:clocks`, no `wasi:random`, and not even `wasi:cli/stderr`, since nothing in
that program can write to standard error — while a program that opens a file, reads
the clock and draws random bytes keeps them all, and one that calls
[`warn`](../reference/macros/warn.md) or writes to `*error-output*` gets
`wasi:cli/stderr` back — and so does one that uses a condition-handling form
([`handler-case`](../reference/macros/handler-case.md) and friends), because the
report an uncaught condition prints before it traps goes there too. The same holds
inside an interface: a program that only writes a file imports `wasi:filesystem/types`
with the functions and types that takes, without `stat` or `rename-at`. `--emit-wit` prints the world the component really has, so
the emitted `.wit` shrinks with it.

```bash
echo '(print "Hello World!")' > hello.lisp
rontolisp hello.lisp --component -o hello.wasm                       # ~1.7 KB
rontolisp hello.lisp --component --optimize=off -o hello-full.wasm   # ~165 KB
```

At `--optimize=off` a component always declares the full fixed WASI surface, which
is what makes the two builds comparable byte-for-byte across releases.

Tree shaking also decides how much of a **loaded library** it can reach. A
compiled program calls most functions directly, but a `funcall` needs a dispatch
table, and a function listed there counts as reachable whether or not anything
ever calls it that way. So a function is listed only when your program can
actually obtain it as a value — `#'name`, a quoted `'name` designator, a
`lambda` — and everything else becomes ordinary dead code the shaker
removes. A `lambda` counts only while code that survives the shake makes it: a
closure made only inside a function nothing calls goes with that function. A
`#'name` makes the function a value, not its name a designator: a symbol finds a
function at run time only when the program spells that name as a constant, or a
package walk (`do-symbols`, `apropos-list`, ...) hands the symbol back, so a
function taken as a value only inside a function nothing calls goes with it as
well. On a
program that loads `md5` and calls one function, that is the difference between
about 1.1 MB and 582 KB.

A program that holds a symbol **builder** — `intern`, `find-symbol`,
`make-symbol`, `uiop:symbol-call` — keeps the listing, and instead widens it: a
string or keyword constant the module carries can become a designator at run
time, so the compiler probes those spellings of each function's name as well.
That is what lets a Worker whose handler discovery is `(find-symbol "RUN" pkg)`
still shake out everything it calls only directly.

The listing is all-or-nothing, and what switches it off is a program that can
name a function out of data this compile never sees: any use of `eval` or a
runtime `load`, and a `read` or `read-from-string` in a program with a call that a
symbol can come to, such as `(funcall (read) 1)`, or one that makes a function of a
name it computes, such as `(symbol-function name)` or `(coerce name 'function)` —
including one inside a library you loaded, but not one inside a function the shaker
removes. A program that reads data and calls only functions it writes out,
like `(mapcar (lambda (x) ...) (read))` or `(sort rows #'< :key #'second)`, keeps
the listing. The compiler follows a function through local variables and through
the parameters and keyword arguments of the functions you define, and of a local
function (`labels`, `flet`, a `lambda` in a variable) the program does nothing with
but call; what comes out of a global variable, a list, a structure, a hash table or
the value of a call may be a symbol. With the listing off, a function the
implementation keeps to itself — an
[internal `%` name](../reference/packages.md#external-and-internal-symbols) of a
built-in package — is still reachable by name only where the program spells it. When
the build does not shrink as much as you expected, ask the compiler which operator it
was, and which calls a symbol may come to:

```bash
rontolisp -Drontolisp.debug.dispatchgate=true app.lisp -o app.wasm
# => [dispatch-gate] every function stays dispatchable because of: READ
# => [dispatch-gate] a symbol may arrive at  (GETHASH NAME *HANDLERS*)  in  DISPATCH  ...
```

It prints `no name keeps a function: no symbol arrives at a call` where there is no
such call.

A `~/name/` directive in a format control string counts as well, because it
names its function at run time — but only a control string the compiler can see
brings it in, so a program that spells no such directive is unaffected (see
[`format`](../reference/macros/format.md)).

`--dynamic` switches it off too, by design: late binding resolves any name at
run time.

One carve-out follows from that: a designator assembled at run time
out of **computed** pieces — `(funcall (intern (concatenate 'string "gre"
suffix)))` — is no constant the compiler can read, so the call signals the
ordinary "undefined function" error, whether or not the program also takes that
function as a `#'name` value. `--dynamic` is the way back, and
`--optimize=off` is not: the listing is not part of what the level switches, so
declining the optimizer does not bring such a name back.

For a much smaller module still, the same `fact.lisp` compiled with
[`--no-gc`](../guides/wasm-nogc.md) lowers `fact` to unboxed `i32` and drops
the whole GC runtime that made the 2.5 KB (the condition hierarchy, cons cells,
the printer):

```bash
rontolisp fact.lisp --no-gc -o fact.wasm
wasmtime run --invoke fact fact.wasm 5      # => 120, from a ~108 byte module
```

The source is unchanged — `wasm-export` works identically on both value models
— and the resulting module also drops the wasm-GC engine requirement.

Independently of the level (and on every output mode, `--component`
included), compilation always tree-shakes the program: your own definitions, a
`load`ed file's included, and the libraries it splices in -- the bundled
Lisp-source ones (`linalg:`, `vec:`, JSON, URL, `equalp`/`string<`) and every
system loaded with
[`asdf:load-system` / `ql:quickload`](../guides/asdf-systems.md). A function,
variable or constant that no reachable code mentions by name anywhere in the
source, quoted symbols included, is not compiled into the module. A string
literal that spells the name counts only where the program can make a name out of
a string as it runs (`intern`, `find-symbol`, `read`, `eval`).

Your own unreachable definitions are still checked: the compile reports their
errors and warnings as if they were called. One stays when its form does
something as it is loaded (a `defvar` whose value prints), and all of them stay
when the program can make a name as it runs (`eval`, `read`, `intern` of a
computed string).

Classes, generic functions, methods, conditions, structures and a library's
types (`deftype`) are pruned by the same rule: a class nothing references leaves
together with its methods, and a method on a generic your program does call is
still dropped when no reachable code can create an instance of the class it
specializes on. Methods on the standard protocol names (`initialize-instance`,
`print-object`, `close`, ...) follow their class alone, since those calls are
implicit.

The one consequence: a library function whose name is only assembled at runtime
from computed strings and called through `eval`/`apply` signals the usual
"undefined function" error. Compile with `--no-prune` (or `--dynamic`) to keep
every definition in that case.

The flag takes an optional level. `--optimize` and `--optimize=default` are the
same thing — everything above, and what an absent flag already selects — and the
bare spelling keeps that meaning permanently; `--optimize=size` is that plus the
trades in the next section; `--optimize=closed` is `size` plus what it assumes of the
program ([No Thread Switch Inside a Function](#no-thread-switch-inside-a-function---optimizeclosed))
and what it runs of it where it compiles
([The Start-Up Run Where the Program Is Compiled](#the-start-up-run-where-the-program-is-compiled---optimizeclosed));
`--optimize=off` is none of it, and emits what a build before the flag was on by
default emitted.

`--optimize=off` exists for two jobs, and neither of them is making a program
work: comparing a module against one built before a compiler change, and
bisecting a suspected tree-shaker bug by asking whether the unshaken module
behaves differently. A program whose functions are reached only through a name
the compiler cannot read needs `--dynamic` — the funcall dispatch listing above
is not part of what the level switches, so `off` does not bring such a name
back.

### Optimizing for Size (`--optimize=size`)

Twelve wasm-GC emissions and one trade of the WASM float printers deliberately
spend bytes to gain speed, and all thirteen are on at `--optimize=off` and
`--optimize=default` alike:

- an integer expression tree like `(logand (+ (ash x 7) i) #xFFFFFFFF)` compiles
  **twice** — once as a single unboxed `i64` computation, and once through the
  generic helpers, as the fallback a float, a ratio or an overflow into bignum
  territory takes;
- a `let` binding whose assignments are integer arithmetic gets an unboxed
  `i64` slot beside its ordinary boxed one, where its body computes with it or
  assigns it such arithmetic;
- a `car` or `cdr` — and the walk `apply` performs over its argument list for a
  function it resolves at run time — spells its nil-passing read inline, 17
  bytes a site, instead of calling one shared reader;
- a one-subscript `aref` or `(setf aref)` of an array whose representation
  nothing declares first asks, inline, whether it is a general vector with
  storage of its own and the subscript inside it, and reads or stores the
  element there — about 60 bytes a site — ahead of the checks and the dispatch
  over every array representation that anything else still takes;
- `vector-push-extend` with no extension argument stores into a general vector
  that has room the same way, about 115 bytes a site, ahead of the push that
  checks, grows and reports;
- `length` of a value declared a general vector — `(vector t)`,
  `simple-vector`, a `defstruct` slot of that `:type` — reads its fill pointer
  or its size inline, about 60 bytes a site, ahead of the shared length;
- a call of a `defstruct` predicate or slot reader is the type test or the slot
  read its definition is, 25 to 35 bytes a site more than the call (a reader
  handed anything but an instance still calls the definition, which reports);
  a test or a read of a variable the function has tested or read on every path
  there, and not assigned since, takes what that one found, about 3 bytes more
  than the call;
- a comparison of two values neither of which is a literal compares two
  fixnums inline, about 40 bytes a site, ahead of the generic comparison;
- a `position` or `find` with neither `:test` nor `:key`, where it may be asked
  for a character of a string, first calls a function that compares the
  string's bytes where they stand — about 250 bytes, held once, and 60 for the
  call, which the sites of a program that has two or more share — ahead of the
  walk that reads an element at a time; a program that never looks for a
  character, or never in a string, has neither;
- a `dotimes` in a function whose count is not a literal counts in a bare
  `i64`: a count whose integer range the compiler knows is unboxed once, and
  any other count is tested where the loop starts, a short body compiling
  **twice** — the second copy the ordinary loop a count that is no fixnum
  takes;
- in a program that catches errors, a generic helper that may reject an
  operand — arithmetic or a comparison past the fixnum fast path — runs with
  its operator stored for the type error it would raise, set and cleared
  around the call, 10 bytes a site;
- a Java member reached through a reference that may be `null` tests it
  inline, ahead of the member: about 9 bytes a site, or 4 where the tests of a
  function share the code that reports the `null`;
- a float printed on either WASM backend (`--no-gc` included) selects its
  shortest-decimal digits with the products recomposed from a 523-byte table of
  powers of ten, where `--optimize=size` makes each product exactly in a
  272-byte window of linear memory, a pass of ten a multiplication. The table
  costs about 1 KB for a program that prints a float and is several times
  faster on random bit patterns (`.kb/format.md`).

`--optimize=size` declines all thirteen — the operator table and the `null`
report each become one shared function — except where the first is the smaller
code:
the compiler measures each integer tree both ways and keeps it unboxed when that
is fewer bytes — a tree with nothing to fall back from, such as a Java `int`
operation over declared operands, is one `i64` instruction there and a call into
the generic helpers otherwise. A declared integer binding read only in
comparisons, when enough of them pay for its one unboxing, also keeps its
unboxed `i64` value there, so each comparison is one `i64` compare instead of a
call into the generic comparison wrapper. It also compiles a run of instructions that
several functions repeat once, as a function each of its places calls: some 15
to 30% of a large module (`--optimize=default` does so only where the run is on
the way to an error, runs once as the program starts, or is what an inline path
falls back to for a value of another type than it expects); and functions that
differ only in integer constants
once, as a function taking those constants as arguments. A dispatch whose every
case ends its function — a `case` over integers in tail position, a Java
`toString()`, `equals` or `hashCode()` over the classes of a large program — is
one call through a table of functions where that is the fewer bytes, each case
a function: an engine that compiles a function when it is first called then
compiles the cases a run takes, where it compiled them all. A call of a function
value — `funcall`, `apply`, a Java lambda or method reference — reaches a
function of a fixed parameter count through the same table, by the function's
own number, where it selected among every function value of the program; a
wrong argument count is reported as before. The table is the module's only one
and holds at most 20,000 functions, the size of table `wasmtime serve` accepts
with its defaults. Nothing the program
computes changes, nor
the order its output and errors happen in — the fast paths only ever existed as
alternatives to what stays, and a shared run does what it did in its place — but the
arithmetic now runs through the generic helpers, every `car`/`cdr` and
every shared run is a call, and such a dispatch and a call of a function value
are indirect ones, so the price is
real, and how much you pay depends
on what the program's hot loop is made of (the shared reader alone costs 1-3% on
a list-traversal loop):

| program | `--optimize=default` | `--optimize=size` | run time |
| --- | --- | --- | --- |
| ironclad SHA-256/HMAC/PBKDF2, 4096 rounds | 1,258,137 B | 476,851 B (**-62.1%**) | 0.35 s -> 5.5 s (**15.5x**) |
| a `vec:`-kernel neural-net training loop | 45,027 B | 21,898 B (-51.4%) | 0.62 s -> 0.82 s (+33%) |
| a float MLP training loop (no `vec:`) | 30,987 B | 19,025 B (-38.6%) | 3.3 s -> 5.8 s (+78%) |
| `cl-postgres` hello world (`--component`) | 2,743,301 B | 912,385 B (-66.7%) | — |
| the `hello-clack` Cloudflare Worker (`--no-wasi`) | 1,378,753 B | 639,070 B (-53.6%) | — |

(wasmtime 51, best of five runs.) The run-time price follows what the hot loop
is made of: a crypto round is integer arithmetic throughout and pays on every
operation, while a float loop pays on its loop counters, its array accesses and
the calls its shared runs became.

So reach for it when the module has to travel — an edge deploy, a browser
download, a registry with a size limit — unless the program's hot loop is
integer arithmetic (hashing, crypto, bit twiddling), where the same win costs
ten times the run time or more.

At this level, and at `--optimize=closed` below, the module's initial memory —
its data segments, when it packs them — is compressed in whichever of two ways
makes the raw module smaller: LZ4; or LZ77 tokens over the whole memory in
canonical Huffman codes that change every few thousand tokens, which make of a
large module's data less than two thirds of what LZ4 does (the 3.2 MB of memory of
[a Spring Boot application](../java/spring-mvc.md#a-spring-boot-application)'s
Worker: 1,319 KB as LZ4, 828 KB in Huffman codes). Their decoder is 1.3 KB
where LZ4's is 0.3 KB, so a small module whose LZ4 stream is already small
keeps LZ4. Decoding takes a little longer where the module starts: that
Worker's memory, under node 24, in some 18 ms where LZ4 takes 12, and the same
time as LZ4 under wasmtime. The compile looks for the cheapest coding, some
seconds for megabytes of memory. The program behaves the same.
`--optimize=default` keeps LZ4. A component that serves requests at
`--optimize=closed` is packed by the same choice, and each of its instances
decodes its memory as it starts.

The level is accepted on every backend, so a build script need not know which
one it targets, but only the WASM backends have anything to trade: wasm-GC
(Preview 1 and `--component`) the twelve above, and
[`--no-gc`](../guides/wasm-nogc.md) the float printer's table. The
[JVM](jvm.md) output is byte-for-byte what `--optimize=default` produces.

### No Thread Switch Inside a Function (`--optimize=closed`)

`--optimize=closed` is `--optimize=size` plus an assumption about the program: that no
thread has to leave a function in its middle for another thread to run. A program the
assumption does not hold for stops with a message where it runs; it never answers
differently.

The assumption changes a Java program that starts threads or serves requests, compiled to
a Preview 1 module, a `--component` or a `--no-wasi` module. Under the other levels the
threads of such a program take turns on the module's one stack, so every function a thread
can wait in is compiled twice, the second time as a body that can be suspended in its
middle and resumed ([Threads](../java/deviations.md#threads)). Under `closed` no function
is suspended: a thread the program starts runs, to its end, where the thread running waits
-- in `join`, `wait`, `sleep`, a lock, `yield` -- or ends, the one started first first, and
no function is compiled twice. A request runs on the host's call, with the threads it
starts, until its response has ended. A pool's thread with nothing to do --
an `ExecutorService`'s worker, the one `CompletableFuture`'s `...Async` methods and
`HttpClient.sendAsync` run on, a scheduled pool's or a `Timer`'s thread -- does not wait
where it is: its run ends, the thread does not, and it runs again, as the same thread,
where a task, a shutdown, an interrupt or its time wakes it. A thread that would wait for
one below it, which cannot go on before it has ended, stops the program with a message and
the status 1: two threads handing work back and forth, a task waiting for what the thread
that handed it over does next.

| program (`--no-wasi`, Spring Framework 7.1's `spring-webmvc`) | `--optimize=size` | `--optimize=closed` |
| --- | --- | --- |
| `hello-mvcfn` | 4,090,877 B (gzip -9 1,482,822) | 652,913 B (394,756), **-84.0%** |
| `mvcfn` | 4,234,478 B (1,530,805) | 1,336,932 B (735,745), **-68.4%** |

**A served component's instance takes one request at a time under `closed`.** A request
that arrives while another's threads run or wait is answered after them: a handler that
sleeps a second holds back, for that second, the requests its host hands the same instance.
Under `wasmtime serve --max-instance-concurrent-reuse-count 1` no two requests in hand share
an instance: the host starts one more for each. Nothing waits for ever for a request the
instance cannot take:

- A thread waits for a reply of `java.net.http.HttpClient`, and for a socket's connect,
  accept and read, holding the instance, the threads it started running first. A reply or
  a socket's bytes not there thirty seconds after the request began to run -- what a
  request to the same instance would give, which cannot come in -- stop the instance with
  a message. So does a thread below the one waiting, which cannot go on before it,
  reaching its time limit (`sendAsync(..).get(700, MILLISECONDS)` beside a slower origin)
  or waiting thirty seconds to go on (a thread reading from a connection what the thread
  below it has yet to ask for).
- A thread that waits where no thread of the instance is left to end the wait stops the
  instance with a message, and the host starts another. So does a wait for another thread
  whose limit lies past thirty seconds from where the request began to run, and any wait
  begun after them; a `Thread.sleep` begun before sleeps its time.

A served component of any language grows the engine's heap by the size of its code as its
instance starts, at every level (1 to 64 MiB; a small program stays at 1 MiB), and packs its
data at `closed` as every other module does.
[A Spring Boot application](../java/spring-mvc.md#a-spring-boot-application) under
`wasmtime serve` is 3,714,073 B (gzip -9 1,931,227) against 12,859,015 B (3,953,383) at
`size`, and answers its first request in 1.1-1.3 s against 2.5-2.6.

Where the host has events of its own to hand among the threads -- `--native`,
`--host-timer`, `--host-sockets` -- the threads keep their turns, and `closed` emits what
`size` does; so it does for a program that starts no thread and serves nothing, and on the
JVM and `--no-gc`. One thing differs on a `--no-wasi` core module: at `closed` it does not
allocate the array that grows the engine's heap when the instance starts. wasmtime's
collector wants that room; a JavaScript engine, which runs such a module, only pays for
zeroing it (`hello-mvcfn`'s Worker under node 24: its first request in 270-318 ms, 335-383
with the array).

### The Start-Up Run Where the Program Is Compiled (`--optimize=closed`)

At `closed` the compiler itself starts a Java program that starts threads or serves
requests and is compiled to a `--no-wasi` core module or to a component: its static
initializers and `main` run where the program is compiled, and the module begins from the
objects they left -- a server's routes, a framework's context and its beans -- and writes
what they wrote. What those objects decide for every run is compiled so: a branch no run
takes and a method no run calls are not in the module. With the start-up left to the module, the two modules of
the table are 2,076,722 B (gzip -9 993,706) and 2,140,823 B (1,020,873); `hello-mvcfn`'s
Worker spends 332 ms of CPU time on its first request under node 24 where that one spends
459, and the same program on [`webmvc-fn-lite`](../java/webmvc-fn.md) is 258,179 B
(113,367) against 307,828 B (134,143).

The start-up reads the build's clock: the compiling machine's, at one reading, or the time
`SOURCE_DATE_EPOCH` names, the
[reproducible builds](https://reproducible-builds.org/specs/source-date-epoch/) convention:
a count of seconds since the epoch (a value that is no such count fails the compilation).
The [Maven plugin](maven-plugin.md#wasm) reads the project's `project.build.outputTimestamp`
in its place. A time read after the start-up, where the module runs, is later.

**How much of its host a start-up may take is its level**: `-Drontolisp.startup-image` for
the command line, `-Drontolisp.startupImage` and the plugin's
[`startupImage`](maven-plugin.md#wasm) for one execution. `auto` is the default; `off` and
`all` are also what `false` and `true` meant before.

| Level | Environment, arguments, files, zone | Clock |
| --- | --- | --- |
| `auto` | a component's: the run ends at a question of one, and the start-up is left to the module; a `--no-wasi` module's: none (the table below) | kept where a second run shows the image depends on it at most through values the module makes again of its own reading as it starts |
| `config` | the build's: answered as by a host granting nothing (the table below) | as `auto`: an image depending on it otherwise is left to the module, with a warning naming where |
| `all` | as `config` | as `auto`, and an image depending on it otherwise is kept, with a warning naming where; the start-up run's module is used whatever its size, compiled once |
| `off` | no start-up runs where the program is compiled | |

`config` and `all` ask for it, so a start-up left to its module all the same is a warning of
the build, whatever left it there -- what the start-up asked for, the clock, the size of the
module at `config`, a flag or an output that has none:
`warning: the start-up runs where the module starts, not where it is compiled: ` and why.
`auto` says so where the clock left it there.

**Under `auto`, `config` and `all`, a start-up that read the clock runs a second time where it
is compiled**, at another reading that differs in every calendar field -- year, month, day,
weekday, hour, minute, second, millisecond -- and in its microseconds and nanoseconds, is more
than a year later and past 2038-01-19 (what 32 bits count in seconds), and differs in the
monotonic clock; the two heaps are compared without the recorded output (the log lines the
start-up wrote). Equal heaps: the clock reached only the output, and the image is kept. A value
the two runs leave apart by exactly the two readings' difference in nanoseconds, milliseconds
or seconds -- in 32 bits for an `int` -- is the reading in that unit plus a constant:
`System.currentTimeMillis()` or a deadline made of it, `System.nanoTime()`, an `int` of
seconds, in a field, a static field or a `Long`. In an `Instant` of the reading
(`Instant.now()`, `Instant.ofEpochMilli(System.currentTimeMillis())`) the seconds are the
reading in seconds, and the nanoseconds are, in each run, the nanoseconds of the reading's
second -- at the reading's precision, its microseconds' or its milliseconds'. The module writes
each such value again as it starts, from one reading of its own, so an `Instant`'s two fields
are of one time, and nothing compiled rests on the value; the image is kept. The start time
Spring Framework's context keeps is such. **A value the start-up made of a reading by integer
operations alone** -- additions, subtractions, multiplications, shifts, masks, a division by
a constant, `Math.max`, `min` and `abs`: a count of minutes, the seed of a table of hashes
(`((int) ms + (int) (ms >>> 32)) | 1`, Jackson's) -- is such a value too where both runs made
it by the same operations and compared it with nothing, nor what it is made of: the module
computes it again of its own reading by those operations. **A `GregorianCalendar` of a
reading is made again**: where the second run's calendar, given the first run's instant by
`setTimeInMillis`, is the first run's and nothing else has changed, the module sets the
calendar's instant again as it starts, after the readings, and the library computes its
fields of it (the calendar Jackson's date format copies is one). Any other difference -- a
date formatted, a reading divided as a floating-point number, an `Instant` a constant away
from the reading, a value the start-up compared (`if (seed == 0)`), a calendar with a field
set, what the time decided -- names the first objects that differ by the global they are
reached from and the classes and fields of the path to them, and the image is declined under
`auto` and `config`, kept with a warning under `all`, nothing written again. The second run
starts with the first, on a thread of its own, before the first is known to read the clock;
of a start-up that reads no clock it is left to end by itself and nothing of it is read.
What a comparison two readings pass alike decided is not seen: the second reading is far from
the first for that. `-Drontolisp.startup-image.debug=true` names every difference, every value
written again and every calendar made again.

**A component's host does answer, so under `auto` a component's start-up that asks is left to
it.** One that reads an environment variable, its arguments or whether a file is there runs
where the component starts, so the component reads its host as at every other level;
`hello-servlet`'s asks for `PORT`, Spring Boot's for a dozen variables and files. Under
`config` and `all` the start-up runs here all the same, as under a host that grants nothing,
and **what it is answered then stays in the component, whatever the host it runs under
grants**:

| What the start-up asks for | What it is answered, for good |
| --- | --- |
| an environment variable, the arguments | none is set, there are none |
| whether a file or a directory is there, the working directory | it is not, there is none |
| the host's time zone | UTC |
| `System.currentTimeMillis()`, a date | the clock of the compilation, as above; a value that is the reading in a unit or made of it by integer operations, an `Instant` of it and a `GregorianCalendar` of it are the instance's, made again as it starts |
| `System.nanoTime()` | 1: every later reading is later; a value that is the reading is the instance's, as above |
| a file opened, entropy, a sleep, a socket, a WIT interface's function | nothing: the start-up is left to the module, with a warning saying what it asked for |

A component whose program reaches a socket on a request -- a JDBC `DataSource` whose
handlers connect -- still has its start-up run where it is compiled as long as the start-up
itself makes no socket: the flush of buffered socket output that ends the program stays,
and the socket run time is not folded away. A start-up that makes a socket (connects or
listens) is left to the module, as one that calls a WIT interface's function.

The same answers are a `--no-wasi` module's at start, at every level `auto` included -- no
environment variable, no argument, no working directory, and no file where it asks whether one
is there, whatever the compiling machine has: the module has none of them whatever its host, so
those are the answers where it runs too. Whatever the level, one that draws entropy
(`Math.random()`, a `SecureRandom`'s draw, `UUID.randomUUID()`, a `Random` made with no seed:
every instance would draw the same), opens a file, reads a socket or standard input, calls
`System.exit` or a function of an imported WIT interface is left to the module, where it runs
as at `size`. So is one that has not ended within 60 million function calls and loop steps --
about a minute's run, counted rather than timed, so that a busy machine compiles the module
an idle one does --, and one that leaves an object a module cannot begin with (an open stream).

So a setting a program reads as it starts under `config` or `all` -- Spring Boot's
`SERVER_PORT` or `SPRING_APPLICATION_JSON`, a database's address -- is the build's and not the
deployment's: it has to be in what is compiled (`application.properties`). What a request's
handler reads, `System.getenv` included, is the running host's answer as ever.

Under `auto` and `config` the objects a start-up left are bytes of the module too, so the
compiler compiles such a program both ways, at once on two threads -- less time than one after
the other, the memory of two --, and keeps the smaller module: a start-up that leaves many
objects and decides little of the code after it is left to its module. The measure is the
module as it is stored. Compressed, the objects take more than the code they stand for, so the
two modules are nearer there, and the module kept can be the larger one:
[`rest-controller`](../java/spring-mvc.md)'s Worker is 1,504,046 B (gzip -9 832,575)
with its start-up run where it is compiled, and spends 658 ms of CPU time on its first
request under node 24, against 1,713,300 B (899,722) and 720 ms with it left to the
module.
`rontolisp -Drontolisp.startup-image.debug=true ...` says on standard error what came of a
start-up, whether it read the clock and what the second run found, and the two modules' sizes,
stored and deflated.

`all` keeps the module of the start-up run here whatever its size, compiled once: for the
time of an instance's first request, and for a start-up whose heap depends on the clock other
than through readings written again.
`rest-controller`'s Worker under `@EnableWebMvc` is then 1,675,041 B (gzip -9 939,657)
against 1,882,920 B (990,342) with its start-up left to the module, and answers its first
request under node 24 in 279-345 ms where that one takes 602-668. [A Spring Boot application](../java/spring-mvc.md#a-spring-boot-application)'s
Worker is 3,247,312 B (1,865,615) against 3,583,842 B (1,889,164), and spends 623 ms of
CPU time on its first request against 5,289; its component is 3,356,388 B (1,902,513) against
3,714,073 B (1,931,227), and answers its first request under `wasmtime serve` in 0.09-0.14 s
against 1.1-1.3. The Maven plugin's `wasm` goal takes any level for one execution, as its
[`startupImage`](maven-plugin.md#wasm) parameter.

Measured on the examples (2026-12-22, raw / gzip -9; before: the day before, the levels
just in): a `--no-wasi` Worker's start-up that asks for `PORT` runs where it is compiled at
`auto` -- `hello-servlet` 256,619 / 110,417 -> 220,172 / 94,753 B (the bytes `config` gave),
`hello-mvcfn` on `webmvc-fn-lite` 307,520 / 134,277 -> 258,188 / 113,391, `hello-session`
292,060 / 126,266 -> 258,230 / 111,047, `uploads` 374,995 / 163,174 -> 314,637 / 136,712,
`hello-blobstore` 219,482 / 92,392 -> 203,751 / 85,700, and on Spring Framework `mvcfn`'s
Worker, which reads no clock, 2,134,176 / 1,021,099 -> 1,846,305 / 918,441. The start time
Spring Framework's context keeps (`StaticWebApplicationContext.startupDate`,
`GenericWebApplicationContext.startupDate`) is written again where an instance starts, so the
poms ask for `config` for a component and the default for a Worker, where they asked for
`all`, and the modules are `all`'s plus the 35-36 B that write it: `hello-mvcfn -Pspring`
940,403 / 504,950 and its Worker 926,035 / 503,181; `rest-controller` 2,206,137 / 1,080,048 and
its Worker 2,137,532 / 1,059,007; `spring-proxies`'s Worker 2,673,357 / 1,308,783.
`hello-mvcfn`'s component on `webmvc-fn-lite` reads no clock and is the same bytes at `config`
(272,823 / 120,354). Spring Boot's start-up keeps 60 values that are written again where an
instance starts -- logback's start time and its status entries' times, the `Instant`s of its
property caches, the context's start time, the seed Jackson's symbol table makes of the
time --, the calendar Jackson's date format copies, made again, and one value no rule makes:
the date logback formatted last (a cache whose key is the time it formatted: written again
alone, the key would have a log line of the instance's first millisecond print the build's
date). So
`config` and `auto` leave it to the module (5,531,050 / 2,518,621 and its Worker 5,369,016 /
2,476,889), and its pom asks for `all` (5,153,858 / 2,495,843 and 5,011,998 / 2,458,065, the
same bytes as before, every time the build's). The modules of this measurement that start
from their objects are smaller since, most of it by what makes the objects again where an
instance starts: `hello-servlet`'s Worker 218,817 / 94,407, `hello-mvcfn -Pspring` 932,351 /
503,833 and its Worker 904,843 / 492,211, `rest-controller` 2,189,554 / 1,077,236 and its
Worker 2,121,563 / 1,055,348, Spring Boot's 5,106,571 / 2,484,388 and 4,965,841 / 2,446,996.

A program that makes a Jackson mapper as it starts and has no such cache keeps its image at
`auto`, its seed and calendar the instance's (2026-12-22, Workers, raw / gzip -9; before, its
start-up was left to the module): a `static final JsonMapper` and a handler writing a record
1,178,806 / 565,268 -> 974,390 / 490,302 B; `rest-controller` with Spring's
`JacksonJsonHttpMessageConverter` in the place of tiny-json's 3,487,316 / 1,623,570 ->
3,004,090 / 1,440,478. Making the seed and the calendar again is some 330 B of each.



### Uncaught Condition Locations (`--report-locations`)

When nothing catches a condition, the interpreter and a compiled JVM program print
where it happened under the `Unhandled condition:` line
([`error`](../reference/macros/error.md)). A wasm-GC module prints the same lines
when compiled with `--report-locations`:

```console
$ rontolisp app.lisp -o app.wasm --report-locations=line
$ wasmtime run app.wasm
Unhandled condition: parse-integer: junk in string "x"
  at app.lisp:5 in APP::PARSE
```

- `line` names the innermost form of the program's files that the condition
  passed through and the named function holding it, as the interpreter does,
  including the `in NAME (async), awaited at FILE:LINE` line of each `await`
  that rethrew it.
- `function` names the function and the line its definition starts on: fewer
  bytes, a coarser answer.

It works on Preview 1, `--component` and `--native` alike, and is off by
default. A program without a catching form (`handler-case`, `ignore-errors`,
`unwind-protect`, ...) otherwise stops on a bare trap with no report at all;
the option gives it the `Unhandled condition:` line as well, and with it the
exception-handling proposal a catching form needs, except under
`--no-wasi`, whose standard error goes nowhere. It adds nothing to a program
given with `-e`, which has no file to point into. Each file is named by its simple
name (no directory), as a JDK stack trace names a source file, so the module does not
depend on where the sources live. Tail calls into the program's own functions, directly
or through a function value, run in constant stack under the option as well.

Every function read from a file catches the condition on its way out, and
under `line` every form that starts a new line records it:

| module (`--optimize=size`) | off | `function` | `line` |
| --- | --- | --- | --- |
| `zlib` (chipz gunzip) | 82,883 B | 87,715 B (+5.8%) | 93,315 B (+12.6%) |
| 100 three-line functions | 3,142 B | 8,525 B (+171%) | 9,019 B (+187%) |
| `hello_world`, no catching form | 484 B | 574 B | 585 B |
| `(print (read))`, no catching form | 70,639 B | 80,086 B | 80,099 B |

That is about 55 bytes per function, and 2 to 3 more per line under `line`.
Without a catching form the report itself comes on top: the text of every
condition the program can signal, which is what grows the last row.
Run time is unchanged on V8 (Node 24). On wasmtime 51 (x86-64) the catch costs a
call-heavy function more: under `function` a recursive `fib` runs about 1.3x
slower, while the other benchmark programs stay within 0-25%.

### SIMD Acceleration (`--simd`)

`--simd` is the one acceleration switch shared by every backend: it lowers the
vectorizable [`vec:` and `linalg:` kernels](../guides/simd-acceleration.md) to
real vector instructions. On WASM it is orthogonal to the value model:

- **wasm-GC + `--simd`** lowers the kernels to native fixed-width SIMD
  (`f64x2`/`f32x4`) over GC-managed lane-group arrays — packed float arrays
  stay ordinary GC objects, and memory behaves exactly as without the flag.
  Composes with `--component` and every `--optimize` level; run as usual with
  `wasmtime run` (wasmtime enables the SIMD proposal by default).
- **`--no-gc` + `--simd`** lowers the same kernels to `v128` over the packed
  linear-memory blocks. Without `--simd`, `--no-gc` emits plain scalar loops
  instead — a v128-free MVP module that also runs on a runtime lacking the
  SIMD proposal.

The full story — which kernels vectorize, precision rules for single-float
reductions, measured effects, and the `linalg` interception — lives in the
[SIMD acceleration guide](../guides/simd-acceleration.md).
