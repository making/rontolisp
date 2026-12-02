## What is measured

[`programs/`](../programs) holds the benchmarks. Each is one file of portable
ANSI Common Lisp -- no library, no implementation-specific form -- that defines
`bench`, declares the types its inner loops run on, and ends with the same
four-line footer: read the clock, call `bench`, read the clock, print
`result=<answer> ms=<elapsed>`.

| Benchmark | What it exercises |
| --- | --- |
| [`fib`](../programs/fib.lisp) | 18 million calls of a two-line recursive function: call overhead and small-integer arithmetic, nothing else |
| [`mandelbrot`](../programs/mandelbrot.lisp) | A 400x400 grid at 200 iterations: `double-float` arithmetic in a tight loop, no arrays |
| [`matmul`](../programs/matmul.lisp) | 200x200 `double-float` matrix multiply: the same arithmetic, plus two-dimensional `aref` on every operand |
| [`sieve`](../programs/sieve.lisp) | Eratosthenes to 2,000,000, three times: element access on a general vector |
| [`sort`](../programs/sort.lisp) | `sort` over a 400,000-element vector: a built-in sequence function and the 8 million predicate calls it makes |
| [`hash`](../programs/hash.lisp) | 1,600,000 `gethash` writes then as many reads: table growth and lookup |
| [`string`](../programs/string.lisp) | 30,000 rounds of building an 880-character string through `with-output-to-string` and `search`ing it |
| [`clos`](../programs/clos.lisp) | 5 million calls to a two-method generic function: dispatch, with method bodies small enough to disappear |
| [`bignum`](../programs/bignum.lisp) | 48 runs of 3000!, which passes 32,000 bits: arbitrary-precision multiplication |
| [`list`](../programs/list.lisp) | 240 rounds of cons / `mapcar` / `reverse` over a 20,000-element list: the allocation-heavy one, where the garbage collector shows up |

The sizes were chosen so that SBCL lands between 90 ms and 460 ms on each: large
enough that process noise does not dominate, small enough that the slowest
implementation in the table still finishes. The declarations moved SBCL's
floating-point rows well below that floor (`matmul` around 20 ms, `mandelbrot`
around 30), so those two cells are now small enough that a few milliseconds of
machine noise is a visible fraction of them -- read them as "an order of
magnitude under the JVM backend", not as a ratio.

**Every benchmark's answer is the same integer on every implementation**, and
the harness refuses a run that prints a different one. That rules out the
classic way a cross-implementation benchmark goes wrong -- one implementation
being fast because it did less -- and it is why nothing here calls `random`
(every implementation seeds and steps its own differently) or prints a float.

## Reading the numbers

**The run-time number comes from inside the program**, between two
`get-internal-real-time` calls around `bench`, so it holds no process startup,
no image load and no compilation. `internal-time-units-per-second` is 1000 on
rontolisp and ABCL and a million on SBCL and ECL, so the footer normalises to
milliseconds rather than reporting the raw count.

**Startup is its own row**, measured as the wall clock of a program that
computes nothing. It is the number that decides whether an implementation suits
a short-lived process, and it is not part of any other row.

**Every implementation runs a compiled artifact.** Loading a benchmark as
source would measure ECL's bytecode interpreter (`fib` in 3,030 ms rather than
the 397 ms its C-compiled output takes) and ABCL's evaluator (10,181 ms rather
than 1,606 ms) -- modes nobody deploys. So the harness compiles first and
times the load of the result:
`.fasl` on SBCL, `.fas` on ECL, `.abcl` on ABCL, a `.class` or a `.wasm` on
rontolisp. The rontolisp interpreter is the deliberate exception, because
interpreting the source is what that mode IS.

**Best of N, not the mean.** A slow run is contention or a garbage collection
that a faster run shows was avoidable; the fastest run is the one the machine is
actually capable of. Under CI, treat a change under ~10% as noise.

**Every number is a property of the machine at the top of this file** -- the OS,
kernel, architecture, CPU and RAM the run had -- as much as of the
implementation. The header records them for the one comparison this report
cannot otherwise support: two tables measured on different hardware are not
comparable at all, and without the block a reader diffing them would read a
faster runner as a faster compiler. Compare rows within one table freely, and
across two tables only when their machine lines match.

**`timeout` is a result.** A cell that cannot finish inside the per-run budget
is reported as `timeout` rather than dropped, and it is not retried. It means
what it says: on that implementation the benchmark is slower than the budget, by
an unknown factor.

**Declared, and the same declarations on every implementation.** Every
benchmark opens with `(declaim (optimize (speed 3) (safety 0) (debug 0)))` and
declares the types of the variables its inner loops run on. That is ONE source
read by all six columns and not a hand-tuned variant per implementation: it is
how performance-sensitive portable Common Lisp is written, and every word of it
is something an implementation is allowed to trust. What each column DOES with
it is where they differ -- rontolisp's interpreter and JVM backend ignore
declarations entirely, and its wasm-GC backend reads them only to pick a rank-1
array accessor (`.kb/declarations-type-checks.md`), so the rontolisp columns
measure almost the same code they measured undeclared and the other three do
not.

The same programs with every declaration removed, measured on one machine on
2026-08-29 (a 64-core Linux box -- not necessarily the machine at the top of
this file, so read this table against itself and against the run-time table
above only for direction, not for ratios):

| Undeclared, ms | fib | mandelbrot | matmul | sieve | sort | hash | string | clos | bignum | list |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| sbcl | 130 | 542 | 325 | 208 | 161 | 223 | 139 | 100 | 105 | 110 |
| ecl | 526 | 3,296 | 2,177 | 787 | 411 | 894 | 859 | 1,485 | 193 | 742 |
| abcl | 1,848 | 211 | 2,623 | 654 | 1,601 | 739 | 924 | 2,239 | 256 | 423 |
| rontolisp (jvm) | 85 | 112 | 93 | 468 | 406 | 468 | 231 | 130 | 309 | 390 |
| rontolisp (wasm) | 274 | 1,077 | 989 | 1,263 | 538 | 743 | 270 | 667 | 862 | 227 |

Three rows changed hands when the declarations went in. Undeclared, rontolisp's
JVM backend held `fib`, `mandelbrot` and `matmul`; declared, SBCL takes all
three -- with ECL within a millisecond of it on `matmul` -- by unboxing float
and integer arithmetic rontolisp still boxes. That lead was never over SBCL's
float code; it was over SBCL's float code with the types withheld, and SBCL now
leads every row in the table. The closest rontolisp cell is `clos`, where no
declaration here says anything about the dispatch and the two columns land
inside each other's run-to-run noise. The one rontolisp cell a
declaration does move is wasm `sieve` (1,263 ms undeclared): `flags` is declared
`simple-vector`, so every `aref` on it emits one accessor instead of the
four-way dispatch chain. ABCL is the one column a declaration can also COST --
it reads them, and its `mandelbrot` is slower declared than undeclared.

**The quality setting is not what does it.** With the `optimize` proclamation
alone and no type declarations, SBCL runs fib / mandelbrot / matmul in
105 / 508 / 315 ms against the 130 / 542 / 325 above -- a few percent. The types
are what unbox.

**A `fixnum` is 31 bits wide on ABCL** and 62 on SBCL, so a declaration that is
true on one is a lie on the other, and at `(safety 0)` nothing diagnoses a lie.
`sieve`'s inner `j` starts at `(* i i)`, which passes 2^31 at this limit:
declared `fixnum` it wrapped negative on ABCL and the inner loop never ended --
a `timeout` cell rather than an error. Every variable here that outgrows 2^31
carries the range it really has, or plain `integer`.

## The comparison

SBCL compiles to native code ahead of the run and is the reference column
because it is the fastest free Common Lisp, not because it is the most
comparable: it and rontolisp target different machines.

ECL compiles through C: `compile-file` shells out to the system C compiler,
which costs it about twenty times SBCL's build column and buys it a run column
in the same range as SBCL's. ABCL's build column is the slowest of the six
anyway, and for an unrelated reason -- most of it is the JVM starting up, the
same seconds its `startup` row reports.

ABCL and rontolisp's JVM backend are the pair that share a machine: both emit
JVM bytecode and both run under the same `java`. Differences between those two
columns are mostly differences in code generation and runtime representation,
with the platform held fixed. Since the declarations went in, ABCL acts on all
of them (most of what moved its `fib` from 1,848 ms to under 110) and
rontolisp's JVM backend acts on the float type declarations (`mandelbrot`'s
accumulators live in raw double slots); the integer declarations rontolisp
still ignores on purpose -- its integer paths infer the same representation
untold.

They do NOT pay the same JIT warm-up, and one row says so. Each benchmark is
timed on a single cold run, so a row whose work is a JDK library -- `bignum`,
which is `BigInteger.multiply` and almost nothing else -- measures how warm that
library already was. ABCL spends 1.6 seconds starting its image before the
benchmark begins (its `startup` row), and that image is itself Java exercising
the same JDK code; rontolisp's compiled class starts in 67 ms and meets a cold
`BigInteger`. On `bignum` rontolisp's first run costs what the identical loop
hand-written in Java costs on ITS first run, and its third run is twice as fast
as ABCL's steady state -- the column is measuring the tax the fast startup does
not get to amortise, not the arithmetic. The float rows are the same story
measured from the other side: `mandelbrot` and `matmul` on the JVM backend
reach 21-26 ms and 13-18 ms by their third in-process run -- ahead of SBCL's
declared 30 and 20 -- so most of what their cells report is the cold run
executing pre-JIT tiers, not the emitted code
(`.kb/jvm-double-arithmetic.md` has the tier-by-tier numbers).

**A JDK 25 AOT cache would move two of those rows, and the table does not use
one.** JDK 25 can persist a program's method profiles between runs
(`-XX:AOTMode=record` on a training run, `-XX:AOTMode=create`, then
`-XX:AOTCache=` on every run after), which is the JVM's answer to paying warm-up
once. Measured on a 64-core Linux box on 2026-08-29, the JVM backend's ten
benchmarks compiled to `-o Bench.jar`, cold in-program milliseconds, best/median
of five alternated runs each:

| ms | fib | mandelbrot | matmul | sieve | sort | hash | string | clos | bignum | list |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| no cache | 73/82 | 82/96 | 90/94 | 438/506 | 427/452 | 491/512 | 229/242 | 88/101 | 303/307 | 357/401 |
| AOT cache | 71/74 | 48/56 | 48/57 | 426/460 | 393/399 | 436/460 | 224/244 | 85/94 | 305/310 | 369/375 |

`mandelbrot` -42% and `matmul` -39%; the other eight sit inside the ~10% this
report calls noise. That is the same finding from the other direction -- only a
row that was mostly warm-up has warm-up to give back.

It is left out of the table because the training run has to BE the workload. The
cache holds a profile, not compiled code, and a profile only exists if the
training run itself got warm: the same `mandelbrot` jar trained on a quarter-size
grid (32 ms of work) buys the full run nothing, and only a training run past
~60 ms buys all of it. So "train the JVM column" means "run each benchmark at
full size first and optimize the measured run from its own profile" --
profile-guided optimization that SBCL, ECL and ABCL do not get here, in a table
whose only purpose is comparing them. It would also mean moving the JVM column's
artifact from a `.class` to a `.jar`, because the cache cannot be trained on a
directory classpath at all -- changing how the measurement is taken in order to
improve one column. The run-time table keeps timing one cold run of a compiled
class, which is what a person running the program gets.
`.kb/jvm-aot-cache.md` has the rest, including what it does to `rontolisp`'s own
startup.

rontolisp's wasm column runs under wasmtime, and its interpreter column walks
the AST. Neither has a counterpart among the other three; they are in the table
because they are what rontolisp also is.

## Held-out programs

[`heldout/`](../heldout) holds four programs (`queens`, `collatz`, `tak`, `words`) that
were written after the performance work and not used while tuning: backtracking over
vectors, a fixnum loop, a call-heavy recursion over a special variable, and string and
alist work. They are reported in their own tables, with the same footer and the same rule
that the answer is the value SBCL prints. Judge a change on both groups. The JVM backend
sits at 1.5x to 8.7x SBCL on the held-out four and 1.2x to 7.3x on the ten it was tuned
against, so the tuned numbers are not an artifact of fitting; the one gap that grew is
`words`, string and list work, where `string` is also the weakest of the ten. ABCL's
`collatz` is a `timeout`: the 120 s budget, not a wrong answer.
