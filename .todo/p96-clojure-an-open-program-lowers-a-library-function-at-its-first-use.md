# Clojure: an open program lowers a library function at its first use

Difficulty: High

A program that requires `clojure.core.async` starts in half a minute on the interpreter, the
oracle in 11.5 s. A go block's expansion is the macro-time image's speed, no pass an outlier
(`.kb/clojure-frontend.md`, "core.async and tools.analyzer.jvm (g87)"), so what is left is
running less of it: the namespace's own 20 go blocks and every other function of the 62
namespaces lower before the program starts, and the program calls few of them. Such a program
is open (tools.reader calls `eval`), so the interpreter keeps the lowering for its run
(`ClojureRunTime`) and can lower a function's body when something first looks it up.

**A prototype does it** (`.todo/artefacts/p96-clojure-an-open-program-lowers-a-library-function-at-its-first-use/prototype.patch`,
for `src/` of commit 9826b72fe; not built for keeps). In the open pass of an interpreted
program, a first plain `defn` of a required file lowers its header (the var, its metadata,
its arities) and leaves the body to `ClojureLowering.Later`, held by a
`(rontolisp::%clojure-define-later 'later 'name ...)` form. Evaluating that form registers the
names with `Environment.defineLazyFunction`, in the program's evaluator and in the image
alike; the first look-up lowers the body once, in the namespace, file and reader it was read
in, and evaluates the same forms in each.

Measured 2026-12-25 (load 70-95, alternating runs, `1` and the 12 lines printed as the
oracle's):

| | before | prototype |
|---|---|---|
| one-line probe: lowering thread | 30.7 / 36.6 s CPU, 7.5 GB | 15.3 / 13.3 s, 2.4 GB |
| one-line probe: process | 108 / 115 s CPU, 40 / 47 s wall | 75 / 64 s, 23 / 14 s |
| 12-line probe: lowering thread | 36.1 / 40.3 s CPU, 9.6 GB | 27.3 / 26.0 s, 5.7 GB |
| 12-line probe: process | 121 / 132 s CPU, 51 / 64 s wall | 112 / 109 s, 53 / 43 s |

735 definitions of the open pass are deferred, 135 of them lowered while it runs (the macros'
helpers; 222 for the 12-line probe, which has go blocks of its own).
`ClojureProjectNamespacesTest` passes with it (42 tests), and so do small libraries exercising
`with-redefs`, `alter-var-root`, `binding`, `extend-type`, `reify`, `future` and a value
reading of a deferred function; the clojure-spec corpus was not run.

What the prototype leaves, each to be settled with a failing test first:

1. **A miss found after the pass.** A deferred body that redefines a function whose calls
   already lowered direct (`with-redefs`, computed by a macro or not, in a program that opened
   before the library loaded) is refused as it lowers: `with-redefs of lib.core/helper: an
   earlier input defined it as a function called directly; define it ^:redef to redefine it`.
   A pre-scan names the plain uses only. The way that costs nothing where none happens: give
   the var its value cell then, and point the function cells its earlier calls name
   (`ClojureLowering.repointed`) at a function that reads the value cell and calls what it
   holds. That lifts the same refusal of a session (`ClojureControlLoweringTest`) and of a
   datum lowered at run time. Ask the other misses of the whole-program loop
   (`ClojureLowering.lowerWhole`: walks, guards, setters, binders, captured dynamics) the same
   question; an open pass takes most of them open already.
2. **What the late body carries.** A runtime it is the first to need, and the namespaces and
   hoisted rows it loads, must run once, in the program's evaluator, before anything that
   lowers after it -- also when the image forces the body first. The prototype evaluates them
   with the definition, in whichever evaluator asks (in the pass itself they go ahead of the
   `define-later` form, which is right).
3. **The stack.** The body lowers on the stack of the call that finds it, a macro's expansion
   included; the threads core.async's pool makes have the JDK's default stack, the main
   thread `SizedThread`'s.
4. **The locks.** `Environment.defined` runs a pending definition under one lock for all of
   them, and the body then takes the lowering's: a lock per definition keeps two threads from
   waiting for each other.
5. **Names as of the definition's place.** A macro, an alias or a refer the file makes below
   the function is in reach when its body lowers late. Nothing of the probes' libraries does
   it; lower the pending bodies that name it before such a change, or remember the scope.
6. **A body that does not lower** is reported at its first use, with its file and line, where
   the whole program was refused before it started. A compiled program still refuses it.

A JVM class that lowers as it runs could do the same (its `-o` form is 15.6 MB for the
one-line probe, 42 class files), after the interpreter.

Two shapes cost a pass more whatever is deferred, both found by the lowering where a pre-scan
could: a `^:dynamic` var declared below a `bound-fn*` or a `future`
(`ClojureLowering.capturedDynamics`; reading every capture through the frame function
`c%thread-bindings%frame` takes the pass and changes the size of a compiled program by its
capture sites: measure wasm), and an `(alter-var-root (f) g)` over a program function that
answers a var a site names (`ClojureLowering.mayBeFreshVar`).

Done when the interpreter starts the one-line probe within the prototype's times, with the
library probes of `.kb/clojure-frontend.md` and the clojure-spec corpus unchanged, and compiled
output byte-identical.
