# h77. Readtables: what a compiled read refuses, the JVM's size, the interpreter's speed

Difficulty: Medium

Done (`.kb/readtables.md`, `.kb/read-load-streams.md`, `.kb/defmacro-backquote.md`): one run-time
reader in the prelude on all four backends (2026-12-04); `#n(`, `#nA` and `#P` in front of any
object, the two SBCL differences of the plain readers, the wasm size of a program that changes a
readtable, backquote templates and a computed `load` at run time, escapes, `#` syntax and invalid
constituents under other characters in source, suppressed and recursive reads of a reader macro
function, the REPL (2027-01-02). ANSI `reader`, 2027-01-02: 667 of 674 on the interpreter, 588 on the
JVM and wasm (639 and 558 before it). Of the interpreter's seven, three are item 9's, three are
decided and one is the printer's (`with-standard-io-syntax.23`, a pprint dispatch on symbols).

What is left:

1. **An evaluated `intern` or `find-symbol` with one argument ignores `*package*`** on the compile paths
   (a silent wrong answer): `(eval '(let ((*package* (find-package "TY"))) (intern "Q1")))` interns in
   CL-USER, and `find-symbol` does not find what `read-from-string`, which asks `*package*`, interned
   there. 74 ANSI rows on each path, `set-syntax-from-char-trait-x-*`, and perhaps the other five the
   interpreter passes and they do not (`read-symbol.21`, `syntax.escaped.1`, `.2`, `.4`, `.5`).
   `CurrentPackageIntern` spells the default out in the user program only; the function value an
   evaluated form calls is injected behind it and keeps the bare call
   (`BuiltinFunctionWrappers.findSymbolWrapper`). `#'intern` in code is right.
2. **A compiled `#.` reaches only what the program names elsewhere** (a silent wrong answer).
   `EvalReferences.Scan` counts no `#.` as evaluating, so where the text is not a literal argument of
   `read-from-string` and the program names no `eval`, the operators behind the `#.` get no reference:
   with `(defun try (s) (read-from-string s))`, `"#.(make-array 2 :initial-contents '(a b))"` is
   `#(NIL NIL)` and a `push` in a `#.` is an undefined function (ci-spec
   `runtime-read-labels-and-read-time-evaluation` fails for it when it is run alone). Hold the string
   literals that spell a `#.` as text the program reads (`Scan.held`) and set `evaluates`, not
   `reads`: a program that reads and evaluates is given every operator (`(eval (read))` is 651,465 B
   of wasm, `(read-from-string "#.(string \"q\")")` 259,394).
3. **Under a readtable that is not plain a compiled program refuses** a `#S`, `#C`, `#nA` or `#.`
   holding a character the readtable changes, or a letter the case converts another way
   (`%rtr-sharp-datum` hands the text to the emitted reader; the interpreter reads it with its own),
   and a label defined outside such a datum and referenced inside it. `%rtr-inner` can read the parts;
   what builds the object then costs the gated program its size. Start with `#.`, where a program that
   has `%rd-evaluate` only needs the object; `%rd-build` is there for `#nA` in a program that spells
   one.
4. **`#+#.(f)` in a run-time read of a compiled program** is an error, "unknown operator in feature
   expression: (%RD-EVAL ...)": `%rd-featurep` gets the mark. `"#+#.(cl:car '((:and))) 1"` is 1 on the
   interpreter and SBCL.
5. **The JVM keeps every built-in of two and three arguments callable by name** in a program that
   changes a readtable and reads (460,050 B for the smallest one): wasm drops them by the flow
   analysis of `.kb/readtables.md` ("Cost"), the JVM's ladders have none.
6. **Source**: SWANK and the playground's compile buttons read a whole text by the standard syntax
   (`CommonLispSwank.readUntilError`, `SourceLanguage.readStrict`); `#.` under another character in a
   text that spells no `#.` is refused, and a circle written with `#` under another character
   overflows (both are decided by scanning the text: `usesReadEvalMarkers`, `LABEL_DEFINITION`); `#`
   less a standard sub-character still reads it.
7. **On the interpreter the prelude's reader is interpreted**: 1 ms for a 50-character list against
   0.1 ms through the source reader, which only a `read-from-string` of a text the readtable changes
   nothing of takes. The source reader now leaves the whitespace behind a recursive read's datum and
   reads every entry, so `readsThroughThePrelude` could hand it a string stream's `read`; re-check the
   2026-12-04 list there first (the stop index after a reader macro: `"[1 2]z"` was 3, not 5).
8. The compile paths' image is a second macro-time pass over the program (24.1 s vs 23.3 s for the
   ci-spec corpus, 2026-10-31, not re-measured): worth removing only if a readtable-heavy library makes
   it show.
9. Found beside it, 2027-01-02: `(intern ":")` and `(find-symbol ":")` answer `:||`, not the symbol
   `\:` reads (ANSI `read-symbol.11` to `.13`), on all four; `(load ".")` answers T on `--component`
   (the other three signal a `file-error`); an array of dimensions `(1 0)` prints as `#2A()`, which
   reads as `(0 0)` (SBCL prints `#2A(())`), on all four.
