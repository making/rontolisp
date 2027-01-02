# h77. Readtables: what a compiled read refuses, the JVM's size, the interpreter's speed

Difficulty: Medium

Done (`.kb/readtables.md`, `.kb/read-load-streams.md`, `.kb/defmacro-backquote.md`): one run-time
reader in the prelude on all four backends (2026-12-04); `#n(`, `#nA` and `#P` in front of any
object, the two SBCL differences of the plain readers, the wasm size of a program that changes a
readtable, backquote templates and a computed `load` at run time, escapes, `#` syntax and invalid
constituents under other characters in source, suppressed and recursive reads of a reader macro
function, the REPL (2027-01-02). ANSI `reader`, 2027-01-02: 667 of 674 on the interpreter, 588 on the
JVM and wasm (639 and 558 before it). Of the interpreter's seven, three are the last item's, three are
decided and one is the printer's (`with-standard-io-syntax.23`, a pprint dispatch on symbols).

Done 2027-01-02 (`.kb/packages.md`, `.kb/read-load-streams.md`): an evaluated one-argument
`intern` / `find-symbol` reads `*package*` on the compile paths (the injected wrappers behind
`CurrentPackageIntern`, through `leavesClUser` from `CompileFrontend.Result` to the backend
builders); a string literal spelling `#.` is held text whose operators are referenced without
setting `reads`; the stop index of a computed `read-from-string` comes from the datum read
(`%rd-evaluate-end`, kept by text identity), so a `#.` there evaluates once. ANSI `reader`,
2027-01-02: interpreter 667, JVM and wasm 588 -> 662 (+74 each). Size 2027-01-02,
same worktree path, base jar against current: every `size-report` wasm row byte-identical
(raw and gzip -9); Worker rows hello-clack 132,748 / 75,227 and httpbin 63,644 / 33,004
byte-identical; rows loading cl-ppcre changed a few bytes (raw / gzip: full tiny-routes
213,031/114,093 -> 212,989/114,151 and 223,518/119,061 -> 223,433/119,011, hello-ningle
455,489/235,062 -> 455,509/235,044, httpbin-ningle 457,453/236,331 -> 457,547/236,334)
because `leavesClUser` is true for their loaded library sources and the wrappers stay
through `with-package-iterator`; the spring-boot-webmvc Worker row did not build
(central-snapshots download) in either run.

What is left:

1. **Under a readtable that is not plain a compiled program refuses** a `#S`, `#C`, `#nA` or `#.`
   holding a character the readtable changes, or a letter the case converts another way
   (`%rtr-sharp-datum` hands the text to the emitted reader; the interpreter reads it with its own),
   and a label defined outside such a datum and referenced inside it. `%rtr-inner` can read the parts;
   what builds the object then costs the gated program its size. Start with `#.`, where a program that
   has `%rd-evaluate` only needs the object; `%rd-build` is there for `#nA` in a program that spells
   one.
2. **`#+#.(f)` in a run-time read of a compiled program** is an error, "unknown operator in feature
   expression: (%RD-EVAL ...)": `%rd-featurep` gets the mark. `"#+#.(cl:car '((:and))) 1"` is 1 on the
   interpreter and SBCL.
3. **The JVM keeps every built-in of two and three arguments callable by name** in a program that
   changes a readtable and reads (460,050 B for the smallest one): wasm drops them by the flow
   analysis of `.kb/readtables.md` ("Cost"), the JVM's ladders have none.
4. **Source**: SWANK and the playground's compile buttons read a whole text by the standard syntax
   (`CommonLispSwank.readUntilError`, `SourceLanguage.readStrict`); `#.` under another character in a
   text that spells no `#.` is refused, and a circle written with `#` under another character
   overflows (both are decided by scanning the text: `usesReadEvalMarkers`, `LABEL_DEFINITION`); `#`
   less a standard sub-character still reads it.
5. **On the interpreter the prelude's reader is interpreted**: 1 ms for a 50-character list against
   0.1 ms through the source reader, which only a `read-from-string` of a text the readtable changes
   nothing of takes. The source reader now leaves the whitespace behind a recursive read's datum and
   reads every entry, so `readsThroughThePrelude` could hand it a string stream's `read`; re-check the
   2026-12-04 list there first (the stop index after a reader macro: `"[1 2]z"` was 3, not 5).
6. The compile paths' image is a second macro-time pass over the program (24.1 s vs 23.3 s for the
   ci-spec corpus, 2026-10-31, not re-measured): worth removing only if a readtable-heavy library makes
   it show.
7. Found beside it, 2027-01-02: `(intern ":")` and `(find-symbol ":")` answer `:||`, not the symbol
   `\:` reads (ANSI `read-symbol.11` to `.13`), on all four; `(load ".")` answers T on `--component`
   (the other three signal a `file-error`); an array of dimensions `(1 0)` prints as `#2A()`, which
   reads as `(0 0)` (SBCL prints `#2A(())`), on all four.
