# Printing control (the pretty print dispatch, a list laid out by the printer, a stream's column)

Difficulty: High (the printing operators are per-backend primitives on the hottest path; a
column on standard output touches every write primitive on four backends)

**Status:** a logical block is laid out: `pprint-logical-block`, `pprint-newline` (all four
kinds), `pprint-indent`, `pprint-tab`, `pprint-fill` / `pprint-linear` / `pprint-tabular`,
`*print-right-margin*` / `*print-miser-width*` / `*print-lines*`, and `format`'s `~<...~:>`,
`~_`, `~I`, `~T` in a block, `~:@>` fill, justification padding with `~:;`, and `~W` reading
`*print-escape*` / `*print-readably*` -- one Lisp engine on all four backends, SBCL's text
(`.kb/pretty-printer.md`, "The layout of a logical block"; `.kb/format.md`). The character
input operators and `#'write-to-string` with keywords are done too. ANSI printer chapter on the
interpreter: 1,683 -> 1,911 of 2,437 passing (2026-12-05).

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
- **`*print-level*` against a block** (SBCL prints `#` for a block deeper than it, and for a
  list `write` prints inside one), **`*print-circle*` t** (`#1=` labels, also in `~<...~:>`),
  **`*print-array*` nil**; `~:W` and `~@W` bind nothing (binding the two in the expansion would
  route every such program through `%print-cased`).
- **`*print-level*` restarts in a `print-object` method**: what the method prints counts from 0,
  where SBCL continues the depth of the instance (2026-12-24, all four alike). Under level 1, a list
  holding an instance whose method prints `(:a)` by `~a` is `(:C <K (A)>)` here, `(:C <K #>)` there.
- **A printer-control variable inside a container whose rendering is a runtime form** -- a
  symbol nested in a structure, a CLOS instance, a hash table or an array of rank != 1 keeps
  its stored spelling, and such a container's elements are never truncated or re-based.
- Not planned: SBCL's XP measures a section tab after a closed nested block from that block's
  start while the line fits, and prints an ended block's per-line prefix on later lines of an
  enclosing one; neither has a CLHS basis (`.kb/pretty-printer.md`, the fuzz numbers).

## Related

- `[[038-symbol-and-package-extensions]]` (symbol printing)
