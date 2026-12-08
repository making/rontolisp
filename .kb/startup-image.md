# A Java program's start-up run where it is compiled (`eval/StartupImage`, 2026-12-08)

**Invariant: with `-Drontolisp.startup-image=true`, a lowered Java program compiled to a
`--no-wasi` core module at `--optimize=closed` (`Features.ONE_THREAD`) has its top-level
forms, static initialization and `main` run in the interpreter at the end of
`CompileFrontend.expand` (after the pruner, before the exit splice), and the module starts
from the heap they left: the definitions, every global the program defines set from
`startup-image.lisp`'s decoder, what the start-up wrote written again in order. A start-up
that reads its host, or leaves a value the image cannot make again, is not run there: the
program compiles as it came (`StartupImage.Outcome.declined`, printed under
`-Drontolisp.startup-image.debug=true`).** Off by default: on `hello-mvcfn-spring` the image
is larger and slower than the start-up it stands for ("Measured"). Its purpose is the next
step, folding the reads of what the frozen heap holds and no later code writes
(`.todo/o06-spring-worker-toward-the-lite-size-a-closed-world-optimize-value.md`).

## The run

- The interpreter evaluates the module's own forms (`evalTopLevel`, no `BuiltinMacroLowering`:
  it copies forms and the interpreter lowers built-ins itself), with the module's answers where
  the two differ: `mutex-acquire`/`mutex-release` are nothing (both wasm backends compile them
  so; the interpreter's own refuse a release on another Java thread); `%host-getenv` and
  `%host-environ` answer no environment (a `--no-wasi` module's `environ_sizes_get` stub
  reports none). Output goes to two recorders (`Environment.recordProcessError` for handle 2).
- **Barriers** (`StartupImage.Run`): the clock (`%nano-time`, `%unix-nano-time`,
  `%local-time-offset`, `get-*-time`), entropy (`random`, `make-random-state`), `sleep`, the
  working directory, input, files, `load`/`eval`/`compile`, `make-thread`, `%host-exit`; an
  undefined function (a host import) ends the run too. A barrier is an `Error` and a flag, so a
  program's `handler-case` cannot swallow it.
- **Time is a barrier by decision (2026-12-08)**: a value read at build time would be the
  build machine's. A JDK could give it (a JVM started then, suspended until the request), and
  the `--no-wasi` clock is epoch nanoseconds for both `%nano-time` and `%unix-nano-time`, so
  answering both from the build machine's epoch clock would keep later readings consistent;
  not made, as the instance would log the build time. It is what keeps `DispatcherServlet`'s
  initialization out: `FrameworkServlet.initServletBean` reads `currentTimeMillis`, and every
  `java.util.logging` record its instant.
- **Entropy is a barrier for good**: every instance would draw one sequence.
- Java's identity hashes are program state (`%java-identities`, an `eq` table, and its LCG
  count): frozen as they are. So are a weak or soft reference (the library's `Reference`: no
  collector of any target clears one, a collector may keep what it could reclaim) and a
  `ThreadLocal`'s values (kept by the `Thread` object, which is in the heap). A Lisp `eq` table
  is made again by insertion, so its wasm `_ihash` slots are assigned anew; `maphash` walks
  insertion order on all four backends.
- The interpreter's own globals: one the run changed that the program does not define
  declines, except one its lazily loaded library defined and left nil (`%pos-defaults`, the
  printer's).

## The image

- **The forms**: the definitions stay (`defun`, `async-defun`, `defstruct`, `defclass`, the
  directives ..); the top-level forms the image stands for are left out, and only assignments
  and lets over them may be such -- another kind before the entry, or one holding a definition,
  declines. The forms after the entry must be definitions.
- **Program globals**: the names top-level `defvar`/`defparameter` forms define before the
  entry. An immediate value (nil, t, an integer, a character, a double, a symbol) becomes the
  definition's value, so the backends may fold it; an object `(setq g (svref vals i))` after the
  decoder runs.
- **Encoding**: digits from `#\0`, five bits each, low first; a value's two low bits say an
  object index, an integer (zigzag), an atom (a quoted vector: symbols, characters, doubles,
  bignums) or nil / t / a standard stream. Objects in order: kinds and sizes, closures
  last each after those it captures, then contents, the hash tables' entries last (`equal` keys
  complete first).
- **Kinds**: cons, simple vector, vector with a fill pointer, string (cut from one text),
  adjustable string, instance of a `defstruct` (made by `(%obj-new 'tag)` and filled by
  `%obj-set`), hash table, packed `(unsigned-byte 8/16/32)` vector, double-float vector, bit /
  single / double vector, closure, named function. Declined: displaced or multi-dimensional
  arrays, CLOS instances, streams but the three standard ones, uninterned symbols, anything else.
- **Closures**: a closure's lambda form is found through the interpreter's site of the form as
  it RESOLVED it (`evalTopLevel`'s consumer; `PackageResolver.resolve` copies), walked beside
  the program's form. A form a definition holds becomes `rontolisp::%startup-closure-N` of the
  variables it captures, called where the form was; one only the dropped top-level forms held
  moves into the makers. Declined: a captured variable assigned in its top-level form, an exit to
  a block or tag outside the form (the iteration macros are a nil block), a call of a local
  function outside it, two closures of one closed dropped form.
- **Trap**: `LispHashTable`'s test codes are EQUAL 0, EQUALP 1, EQL 2, EQ 3 -- the decoder's are
  eq 0, eql 1, equal 2, equalp 3; read as the same, `%classes-by-tag` came back an `eq` table and
  every `getClass()` of a request refused.

## Measured (2026-12-08, `hello-mvcfn-spring`, node 24)

- **The start-up's heap after `main`**: 13,721 objects reached from 2,995 program globals (3,033
  closures, 2,923 of them the class objects' instance tests the top-level forms make), 426,099
  characters of strings, 2,068 hash entries; the run 2.9-3.5 s in the interpreter, the image's
  digits 162,218. Only `%host-getenv "PORT"` is read of the host. The image is deterministic (two
  compiles, one module).
- **Answers**: the base module's to ten requests (`/`, a 404, `HEAD`, `POST`, `OPTIONS`, a query,
  `//`), and its log but the timestamps.
- **Size**: 5,664,407 -> 5,997,310 B (gzip -9 1,595,682 -> 1,687,881): code +33 KB (3,494,225 ->
  3,527,432: `main`'s code is reached from the requests anyway -- the program compiled without its
  entry form is only -73 KB of code -- and the makers and assignments are 121 KB), data +305 KB
  (the digits and the strings' text; the start-up's literals are gone, but much of the text is
  also code's). The heap's strings the code spells made atoms instead: code +37 KB, data -40 KB.
- **Time**: instantiation 124-126 -> 225-240 ms wall, the first request 298-307 -> 463-528 ms
  (three runs each, in turn). The decoder is 47 ms (`subseq` and its string conversion 26,
  `char` of the digits' text 6); the one top-level function that holds the makers and the 2,995
  assignments is 121 KB, and V8 compiling it as `_initialize` calls it is most of
  `_initialize`'s own 88 ms.
- A small served program (the one "Pinned by" names: 183 objects, 167 globals) is smaller with
  the image, 345,827 -> 340,810 B (gzip -9 117,999 -> 116,873): its start-up's code (the
  server's set-up) is the start-up's alone.
- Where the first request's time goes without the image: instantiation 110 ms (`main` 52 --
  `RouterFunctions.<clinit>` 24, `StaticWebApplicationContext.new()` 13 --, the eager
  initializations 8, the top-level forms 4), `DispatcherServlet`'s initialization 62, the
  request 22 ([webmvc-fn-lite.md](webmvc-fn-lite.md)).

## Pinned by

`StartupImageTest`: the heap a start-up left made again from the image on the interpreter,
global by global with one object for each, the writes in order; a start-up reading the clock
declined. The module's side was checked by hand (2026-12-08): a served program whose start-up
leaves maps by string and by identity, closures over `main`'s locals and a static field's,
arrays of every element type, a builder, an enum, a record and one string twice answered as a
JDK does, twice in a row, under node; Spring's hello world as above. Turning the image on needs
`FetchSpecE2eTest#javaHttpServer`'s `closed` leg to run with it.
