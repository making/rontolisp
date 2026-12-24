# The class designator's type tests are written out at each site on wasm

Difficulty: Low

`%class-designator` expands to its chain of type tests at every site (`LispMacroExpander.expandClassDesignator`,
`expandClassOf` over it): 175 B at `--no-wasi --optimize=size`. A program evaluating forms it reads holds three
(`type-of`, `class-of`, `%printed-type-name`; 412,055 B raw, 2026-12-25), so about 350 B of it.

Plan:

- One runtime function per module, called by each site; the inliner takes a single caller's body back
  (`inlineLast`), so a program with one site should stay as it is. Measure first the programs with one site and the
  outliner's part: at `--optimize=size` it shares runs of the chain already.
- The gates the expansion reads (hash tables, synonym streams, the layouts in the program) are the module's, so the
  function's body is one.

Exit: no program larger (size-report, the Lisp Workers, the ci-spec corpus), the outputs the same on all four
backends.
