# Printing control (the pretty print dispatch, a list laid out by the printer, a stream's column)

Difficulty: High (the printing operators are per-backend primitives on the hottest path; a
column on standard output touches every write primitive on four backends)

**Status:** a logical block is laid out: `pprint-logical-block`, `pprint-newline` (all four
kinds), `pprint-indent`, `pprint-tab`, `pprint-fill` / `pprint-linear` / `pprint-tabular`,
`*print-right-margin*` / `*print-miser-width*` / `*print-lines*`, and `format`'s `~<...~:>`,
`~_`, `~I`, `~T` in a block, `~:@>` fill, justification padding with `~:;`, and `~W` reading
`*print-escape*` / `*print-readably*` -- one Lisp engine on all four backends, SBCL's text
(`.kb/pretty-printer.md`, "The layout of a logical block"; `.kb/format.md`). ANSI printer chapter on
wasm, 2026-12-25 (suite `ca06bd9`): 2,278 of 2,439 pass, the interpreter alike; of the 161 left,
`format`'s are `.todo/001`'s and the rest are the rows below.

## Still open

- **The ordinary printing operators lay nothing out.** `print`, `prin1`, `princ`, `pprint`,
  `write` and `~A` / `~S` write a list on one line however long, where SBCL's `*print-pretty*`
  printer lays a data list out fill-style (and code with its own layouts), nested lists as
  nested blocks -- inside a logical block too, where `write` of an element is flat text here.
  This is the same seam as **`*print-pprint-dispatch*`**, which the operators do not consult
  (an entry fires only where the program calls it): `%print-object-str` / `%print-cased`
  widened once more, gated on a surface fact so every other program stays byte-identical.
  The block, `pprint-fill`, the markers and the layout are there to build on.
- **A stream's column.** A block opened on standard output, a file or a socket starts at
  column 0 (CLHS 22.2.1.5's left margin); a string output stream's column is read from its
  text, O(length) per outermost block. A count kept where the line-start bit is kept
  (`.kb/standard-output-redirect.md`) would give both; `%pp-column` is the one place that asks.
- **Columns restart in a composite format directive**: `~T`, `~&` and `~:;` inside `~(`, `~[`,
  `~{` or `~?` measure from where the composite starts (`.kb/format.md`); CLHS's own `~:;`
  example sits in a `~{`. A base column threaded into `%fmt-run`, with the static path's `~&`
  following (`FormatRendererTest.staticAndRuntimeRenderingAgree`).
- **`*print-level*` against a block**: SBCL prints `#` for a block deeper than it, and for a list
  `write` prints inside one (`pprint-logical-block.9`/`.10`/`.13`). `~:W` and `~@W` bind nothing
  (binding the two in the expansion would route every such program through `%print-cased`).
- **`*print-circle*` t** is not read: no `#1=` labels, for a list, a vector, an array, an uninterned
  symbol met twice or `~<...~:>` (`print.cons.5`-`.7`, `print.vector.circle.1`, `print.array.circle.1`,
  `pprint-fill.14`, `pprint-linear.14`, `pprint-tabular.13`, `pprint-logical-block.17`, `pprint-pop.7`/`.8`,
  `format.logical-block.circle.1`/`.2`: 13). A circular list ends in `#`.
- **`*print-level*` restarts in a `print-object` method**: what the method prints counts from 0,
  where SBCL continues the depth of the instance (2026-12-24, all four alike). Under level 1, a list
  holding an instance whose method prints `(:a)` by `~a` is `(:C <K (A)>)` here, `(:C <K #>)` there.
- **Arrays, 47 rows, the largest group** (`print.array.*`, `print.vector.unreadable.*`,
  `print.bit-vector.2`/`.4`). `*print-array*` nil is not read (SBCL: `#<(SIMPLE-VECTOR 2) {...}>`).
  `*print-length*`, `*print-level*`, `*print-base*`, `*print-radix*` and `*print-case*` do not reach the
  elements of an array of rank != 1: under base 16 `#2A((10 20))` prints as itself, SBCL `#2A((A 14))`.
  The same holds for a symbol nested in a structure, a CLOS instance or a hash table: their rendering
  is a runtime form. A dimension after a zero one is dropped: `(make-array '(2 0))` prints `#2A()`,
  wanted `#2A(() ())`, which reads back as another array.
- **A symbol that `*print-base*` makes a number is not escaped**: under base 16 `(prin1 'face)` writes
  `FACE`, SBCL `|FACE|`; the reader makes 64206 of it (`print.backquote.random.*`,
  `print.symbol.random.3`/`.4`, about 15).
- **`readtable-case` is not read when a symbol is printed** (`print.symbol.1`-`.12`, `prin1.symbol.1`): with
  `:invert`, `(prin1 'abc)` writes `ABC`, SBCL `abc`.
- Single rows: `(prin1 #\Space)` writes `#\Space`, SBCL `#\ ` (`print.char.4`/`.10`); an external symbol
  outside its package prints with `::` (`print.symbol.prefix.9`); a `~<...~:>` or
  `pprint-logical-block` whose prefix is no string ends a wasm run with a cast failure
  (`pprint-logical-block.7`, `.error.1`-`.3`, 7 rows). `write-to-string.4` is `.todo/p46`'s.
- Not planned: SBCL's XP measures a section tab after a closed nested block from that block's
  start while the line fits, and prints an ended block's per-line prefix on later lines of an
  enclosing one; neither has a CLHS basis (`.kb/pretty-printer.md`, the fuzz numbers).
