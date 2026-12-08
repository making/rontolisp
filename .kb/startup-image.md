# A Java program's start-up run where it is compiled (`eval/StartupImage`, 2026-12-08)

**Invariant: with `-Drontolisp.startup-image=true`, a lowered Java program compiled to a
`--no-wasi` core module at `--optimize=closed` (`Features.ONE_THREAD`) has its top-level
forms, static initialization and `main` run in the interpreter at the end of
`CompileFrontend.expand` (after the pruner, before the exit splice), and the module starts
from the heap they left: the definitions, every global the program defines set from
`startup-image.lisp`'s decoder, what the start-up wrote written again in order. A start-up
that reads its host, or leaves a value the image cannot make again, is not run there: the
program compiles as it came (`StartupImage.Outcome.declined`, printed under
`-Drontolisp.startup-image.debug=true`).** Off by default: on `hello-mvcfn-spring` the module
is larger with the image ("Measured"). Its purpose is the next step, folding the reads of what
the frozen heap holds and no later code writes
(`.todo/o06-spring-worker-toward-the-lite-size-a-closed-world-optimize-value.md`).

## The run

- The interpreter evaluates the module's own forms (`evalTopLevel`, no `BuiltinMacroLowering`:
  it copies forms and the interpreter lowers built-ins itself), with the module's answers where
  the two differ: `mutex-acquire`/`mutex-release` are nothing (both wasm backends compile them
  so; the interpreter's own refuse a release on another Java thread); `%host-getenv` and
  `%host-environ` answer no environment (a `--no-wasi` module's `environ_sizes_get` stub
  reports none). Output goes to two recorders (`Environment.recordProcessError` for handle 2).
- **Barriers** (`StartupImage.Run`): `%local-time-offset`, `get-*-time`, entropy (`random`,
  `make-random-state`), `sleep`, the working directory, input, files, `load`/`eval`/`compile`,
  `make-thread`, `%host-exit`; an undefined function (a host import) ends the run too. A
  barrier is an `Error` and a flag, so a program's `handler-case` cannot swallow it.
- **The clock is the build machine's (decided by the user, 2026-12-08)**: `%nano-time` and
  `%unix-nano-time` answer one reading of its epoch clock (milliseconds, as nanoseconds) for
  the whole run -- the `--no-wasi` clock is the epoch nanoseconds its host set before the call,
  for both, and does not move inside `_initialize` -- so a later reading where the module runs
  is later, as on a JVM started at the build and suspended until the request. The instance
  replays the build's time in what start-up logged. **Trap**: the image holds that time, so two
  builds of one program are no longer one module.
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
  definition's value, so the backends may fold it; an object is `(setq g (%startup-value))`, a
  top-level form of its own (one function setting 2,995 globals through `svref` held 2,763
  locals, and V8 took most of `_initialize`'s 88 ms compiling it).
- **Encoding**: a bare `(unsigned-byte 8)` literal (made at the call, dropped after), numbers
  seven bits a byte, low first; a value's two low bits say an object (by its distance from the
  object named before, zigzag: an object's parts mostly follow it), an integer (zigzag), an atom
  (a quoted vector: symbols, characters, doubles, bignums) or nil / t / a standard stream.
  Objects in order: the literal strings, the strings made of them, kinds and sizes, closures
  last each after those it captures, then contents, the hash tables' entries last (`equal` keys
  complete first).
- **Strings**: one the program's literal is (`LispString.sourceLiteral`, a symbol's name too)
  is that literal, made at a top-level site (`_str_build`, its id the text's place, so `eq` to
  every literal of the text, as in the module without the image; the interpreter compares two
  literals by text). One the start-up made is a run-time string of a literal's text: a copy, or a
  head and a literal tail joined (`%string-concat`; the head a literal, else one several strings
  share: the class tags' `%struct-`), else a copy of a literal of its own. The image holds no
  text of its own.
- **Kinds**: cons, simple vector, vector with a fill pointer, literal / copied / joined string,
  string with a fill pointer or adjustable (its content a literal), instance of a `defstruct`
  (`%startup-new` makes the K-th tag's with `(%obj-new 'tag)`, an `if` over halves: a lambda
  per tag cost `_dispatch_0` 10 KB), hash table, packed `(unsigned-byte 8/16/32)` vector,
  double-float vector, bit / single / double vector, closure, named function. Declined:
  displaced or multi-dimensional arrays, CLOS instances, streams but the three standard ones,
  uninterned symbols, anything else.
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

## The fold (`eval/StartupFold`)

**Invariant: with the image, what the module runs after its start-up is analyzed over the
frozen heap, and only three rewrites follow: an `if` arm no run takes becomes
`(rontolisp::%startup-unreached)` -- an error by name, never another answer --, the rest of a
body after a form that never returns becomes that trap too, and a function of the Java program
no reached code calls is dropped where no kept form names it (`StartupImage.Image.fold`: a
syntactic fixpoint from every kept form, quoted data included, and the strings' texts where the
program builds symbols); a global no kept form or kept closure names is left out of the image,
unbound.** `-Drontolisp.startup-image.fold=false` turns it off;
`-Drontolisp.startup-image.fold.trace=true` makes each trap an error naming the test it decided.

- **The model**: values are bounded sets of immediates, the heap's objects by identity,
  instances made after the start-up by class, containers made after it by site, functions and
  closures by code; past 24 objects a value is widened to their classes, past 96 elements to
  anything. A slot of a heap object is what the start-up left there joined with what reached
  code writes to it (per object, per class, per slot name for an unknown receiver); a type test
  of a variable refines it in each arm; dispatchers (`...%v`, `%equals`, `%hash`, `%string`)
  are evaluated where called; a call whose argument never has a value is none. Flow- and
  context-insensitive otherwise, a worklist of what each function read; 60 s budget, past it
  nothing is decided.
- **Soundness traps found on the Spring Worker** (each a request answering 500 through a
  trap): `%obj-which` answers the index of the first of SEVERAL tag lists, not a test of one;
  a BOA constructor's arguments are slot writes, and a slot's default is its initform, not
  nil (`Consumer%lambda`'s function slot looked nil, the dispatch "never returned", and the
  rest of a body became a trap); a `return-from` in a lambda exits the block of the code that
  made it; a closure of the heap may be called through a path the walk loses (an element read
  of anything): every one is walked as called with anything, and what a container holds
  escapes.

## Measured (2026-12-08, `hello-mvcfn-spring`, node 24)

- **The start-up's heap after `main`**: 13,721 objects reached from 2,995 program globals (3,033
  closures, 2,923 of them the class objects' instance tests the top-level forms make), 2,068
  hash entries; 7,300 strings, 4,489 of them program literals (280,379 characters), the rest the
  class tags (`%classes-by-tag`, 1,959, 129,897 characters) and some 850 more. The run 2.9-3.5 s
  in the interpreter; only `%host-getenv "PORT"` is read of the host.
- **Answers**: the base module's to ten requests (`/`, a 404, `HEAD`, `POST`, `OPTIONS`, a query,
  `//`), and its log but the timestamps.
- **Size, the image of `main`**: the base module 5,664,817 B (gzip -9 1,595,673); the image as
  digits and texts 5,997,764 (1,687,899: 162,218 digits, 426,099 characters of strings, the
  assignments' 121 KB function); as bytes and literals 5,776,159 (1,637,033): 84,310 bytes for
  14,135 objects -- instances' slots 25 KB, vectors' elements 19 KB, closures 9 KB, joined
  strings 12 KB, hash entries 7 KB --, `%startup-new` 11 KB, the literals' sites and the
  makers about what the dropped top-level forms were. `main`'s code is reached from the
  requests anyway (the program compiled without its entry form is only -73 KB of code).
- **With `DispatcherServlet`'s initialization** (`loadOnStartup(1)`, the example's since
  2026-12-08): 18,570 objects, 135,647 bytes; the module 5,848,605 (gzip 1,659,943), +184 KB /
  +64 KB over the base module, whose code it still holds.
- **Time** (a fresh node process, instantiation and `GET /`, three runs each): the base module
  269-305 ms wall, 542-562 ms process CPU; the image with the servlet initialized 240-251 ms
  wall, 669-776 CPU (`--single-threaded` 285 ms / 492 CPU against 374 / 593: the extra CPU is
  V8's background threads). Of its main thread: the decoder 35 ms (a value 1-2 generic calls a
  byte at `closed`, which declines the unboxed locals), the request 63 ms (it compiles the request
  path `main` compiled in the base module). The image as digits: instantiation 225-240 ms,
  `subseq` of the strings' text 26 ms of the decoder's 47.
- A small served program (the one "Pinned by" names: 196 objects, 167 globals) is smaller with
  the image, 345,827 -> 337,342 B: its start-up's code (the server's set-up) is the start-up's
  alone.
- **The fold** (same day, the servlet initialized at the build): 119,406 walks, 37 s; 18,788 of
  20,040 functions reached, 716 of 17,613 tests decided, 572 functions dropped, 1,727 of 2,995
  globals kept. The module 5,657,234 B (gzip -9 1,615,705): code 3,494,636 -> 3,367,675,
  data 2,076,591 -> 2,204,042 against the base module -- the fold's -127 KB of code is the
  image's 133,570 bytes of data again. First request 230-262 ms wall (base 250-306), process
  CPU 711-782 ms (544-602). It reaches 94% of the functions; the chains traced to CGLIB, ASM
  and SpEL pass through dispatchers whose receiver is many classes or anything
  (`Runnable.run()%v` of what `ThreadPerTaskExecutor.execute`'s lambda captured, `%equals` of
  what `ArrayList.remove` was handed) into the bean factory's creation paths. Not kept,
  measured no better -- so those receivers are made inside the reached code itself: each
  function of at most 400 conses walked once per calling place and each closure once per maker
  (826,009 walks in 118 s, 18,620 reached); each method walked once per heap object it is
  called on (18,788); the heap's closures not walked as called by anything (unsound, a
  measurement: 18,541).
- Where the first request's time goes without the image: instantiation 110 ms (`main` 52 --
  `RouterFunctions.<clinit>` 24, `StaticWebApplicationContext.new()` 13 --, the eager
  initializations 8, the top-level forms 4), `DispatcherServlet`'s initialization 62, the
  request 22 ([webmvc-fn-lite.md](webmvc-fn-lite.md)).

## Pinned by

`StartupImageTest`: the heap a start-up left made again from the image on the interpreter,
global by global with one object for each (closures' code but the fold's traps), the writes in
order, the globals no handler code reads left out; the flag the start-up set deciding the
handler's test into a trap; a start-up reading the clock frozen with the build's time, one
drawing entropy declined. The module's side was checked by hand (2026-12-08): a served program whose start-up
leaves maps by string and by identity, closures over `main`'s locals and a static field's,
arrays of every element type, a builder, an enum, a record and one string twice answered as a
JDK does, twice in a row, under node; Spring's hello world as above. Turning the image on needs
`FetchSpecE2eTest#javaHttpServer`'s `closed` leg to run with it.
