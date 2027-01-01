# h77. Readtables: the plain readers, the source reader, what a compiled read refuses

Difficulty: Medium

Done 2026-12-04 (`.kb/readtables.md`, "The run-time reader"): a run-time read under a
readtable that is not plain is one prelude definition on all four backends; the emitted
readers refuse a backquote where a datum starts; a failed feature guard skips a reader
macro's datum in source; rutils runs on all four.

Done 2026-12-08 (`.kb/read-load-streams.md`): an undefined `#` sub-character, `#` before
whitespace or `)`, and Backspace/Rubout outside an escape are `reader-error`s in the three plain
readers and the prelude's; `#C`/`#P` read their object behind whitespace; the four printers
escape a name holding `#`, Backspace or Rubout. ANSI `reader`: interpreter 574 -> 581, JVM and
wasm 504 -> 511 (wasm against the committed report). What is left:

1. **`#n(`, a vector of a stated length** (CLHS 2.4.8.3; ANSI `syntax.sharp-left-paren.9`,
   `#10(a)` under `*read-base*` 2 is ten `A`s): refused by all three plain readers since
   2026-12-08, a misread before. `LispLexer` (a length on `Token.VectorOpen` or a token of its
   own), JVM `_readArrayN`, wasm `FUNC_RD_ARRAYN`; fewer elements repeat the last, more signal.
   `#P#.(...)` (`syntax.sharp-p.5`) is refused too: only the interpreter evaluates `#.`.
2. **What a compiled program's run-time read refuses** under a readtable that is not plain:
   a `#S`, `#C`, `#nA`, `#.` or backquote template holding a character the readtable
   changes (or a letter the case converts another way) -- the interpreter reads these with
   its own reader. A label defined outside such a datum and referenced inside it. A
   backquote template under ANY readtable (the emitted readers expand none; the prelude's
   reader could, the expansion written in Lisp to match `LispReader`'s). A computed `load`
   (`_load` reads by the emitted reader).
3. **A program that changes a readtable and reads carries every built-in of two and three
   arguments callable by name** (wasm 40 KB -> 418 KB for the smallest one, numbers in
   `.kb/readtables.md`): the reader's `funcall` of a macro function is a `funcall` of a
   run-time value in a program that reads. A call form whose callee is a function object or a
   name the program spells -- never a name out of `read` -- would leave the ladders as a
   program without `read` has them. Both backends' funcall-dispatch gates.
4. **The source reader** (the interpreter's, and the compile paths' image): escape syntax
   under another character is a constituent; a whitespace character made a constituent is
   no `reader-error`; `#` syntax under another character is refused
   (`set-syntax-from-char #\$ #\#`); a read a reader macro function makes while a failed
   guard skips its datum is not suppressed (an unknown package inside signals); a
   recursive read inside a reader macro function takes the whitespace behind its datum;
   inside a skipped list the walk is raw; the REPL and playground read a whole buffer. Its run-time
   twin has none of these, so `LispReader.Forms` could hand a datum under such a readtable
   to the prelude's reader, or `LispLexer` learn the entries.
5. The compile paths' image is a second macro-time pass over the program (24.1 s vs 23.3 s
   for the ci-spec corpus, 2026-10-31, not re-measured): worth removing only if a
   readtable-heavy library makes it show.
6. On the interpreter the prelude's reader is interpreted: 1 ms for a 50-character list
   against 0.1 ms through the source reader, which only a `read-from-string` of a text the
   readtable changes nothing of still takes. A `read` off a string stream could take it
   too once the source reader's recursive read leaves the whitespace behind its datum
   (item 4), and a read with a reader macro in it once that reader answers the stop index
   SBCL does (`"[1 2]z"` was 3, not 5, before the prelude took the read).
7. Under the standard readtable, against SBCL 2.2.9 (2027-01-02): the emitted readers take `` ` `` and
   `,` inside a token (``(read-from-string "a`b")`` is ``|A`B|`` and 3, not `A` and 1; the interpreter
   is right), and the interpreter's second value of `read-from-string` counts the datum behind a radix
   number that `(` or `"` ends (`"#x10(1)"` 7, not 4; the emitted readers are right).
