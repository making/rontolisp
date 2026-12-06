# h77. Readtables: the plain readers, the source reader, what a compiled read refuses

Difficulty: Medium

Done 2026-12-04 (`.kb/readtables.md`, "The run-time reader"): a run-time read under a
readtable that is not plain is one prelude definition on all four backends; the emitted
readers refuse a backquote where a datum starts; a failed feature guard skips a reader
macro's datum in source; rutils runs on all four. ANSI `reader` by passing names, none lost:
interpreter 562 -> 573, JVM and wasm 478 -> 490; what the backends still miss against the
interpreter was the 87 trait tests an `eval`ed macro builds (closed 2026-12-06, `.kb/eval-runtime.md`, "A macro of the program"), nothing else. What
is left, measured the same day:

1. **An undefined `#` sub-character under a plain readtable is a symbol** (`"#!x"` is `#!X`
   on all four, `"#c (1 1)"` the symbol `#C`; CLHS 2.4.8 wants a `reader-error`, and the
   prelude's reader signals one under any other readtable). The readers cannot refuse it
   before the printers escape such a name: `(prin1 (intern "#FOO"))` prints `#FOO` on all
   four (`|#FOO|` on SBCL), so `prin1`/`read` would stop round-tripping. Four printers (the
   interpreter's, the JVM's, wasm's `needsPipes` scan, the prelude's `%print-cased`), then
   three readers (`LispLexer`'s last `readSymbol` arm, JVM `_readAtom`, wasm `_read_expr`);
   a skipped datum must stay lenient (`#+ccl (#_foo)` reads today). Nothing depends on the
   symbol: `.kb/read-load-streams.md` has the Quicklisp census. The doc states the deviation
   (`guides/read-load-limitations.md`, ci-spec `runtime-read-symbol-parity-and-comments`).
   `#L` is the interpreter's native syntax and a symbol compiled: one rule for both.
2. **Backspace and Rubout in a token** read as constituents on all four, under any
   readtable (ANSI `syntax.backspace.invalid`, `syntax.rubout.invalid` and the two trait
   tests; SBCL signals). The prelude's reader follows the plain ones on purpose
   (`.kb/readtables.md`), so all change together: `LispLexer`, both emitted readers,
   `%rtr-token-text`.
3. **What a compiled program's run-time read refuses** under a readtable that is not plain:
   a `#S`, `#C`, `#nA`, `#.` or backquote template holding a character the readtable
   changes (or a letter the case converts another way) -- the interpreter reads these with
   its own reader. A label defined outside such a datum and referenced inside it. A
   backquote template under ANY readtable (the emitted readers expand none; the prelude's
   reader could, the expansion written in Lisp to match `LispReader`'s). A computed `load`
   (`_load` reads by the emitted reader).
4. **A program that changes a readtable and reads carries every built-in of two and three
   arguments callable by name** (wasm 40 KB -> 418 KB for the smallest one, numbers in
   `.kb/readtables.md`): the reader's `funcall` of a macro function is a `funcall` of a
   run-time value in a program that reads. A call form whose callee is a function object or a
   name the program spells -- never a name out of `read` -- would leave the ladders as a
   program without `read` has them. Both backends' funcall-dispatch gates.
5. **The source reader** (the interpreter's, and the compile paths' image): escape syntax
   under another character is a constituent; a whitespace character made a constituent is
   no `reader-error`; `#` syntax under another character is refused
   (`set-syntax-from-char #\$ #\#`); a read a reader macro function makes while a failed
   guard skips its datum is not suppressed (an unknown package inside signals); a
   recursive read inside a reader macro function takes the whitespace behind its datum;
   inside a skipped list the walk is raw; the REPL and playground read a whole buffer. Its run-time
   twin has none of these, so `LispReader.Forms` could hand a datum under such a readtable
   to the prelude's reader, or `LispLexer` learn the entries.
6. The compile paths' image is a second macro-time pass over the program (24.1 s vs 23.3 s
   for the ci-spec corpus, 2026-10-31, not re-measured): worth removing only if a
   readtable-heavy library makes it show.
7. On the interpreter the prelude's reader is interpreted: 1 ms for a 50-character list
   against 0.1 ms through the source reader, which only a `read-from-string` of a text the
   readtable changes nothing of still takes. A `read` off a string stream could take it
   too once the source reader's recursive read leaves the whitespace behind its datum
   (item 5), and a read with a reader macro in it once that reader answers the stop index
   SBCL does (`"[1 2]z"` was 3, not 5, before the prelude took the read).
