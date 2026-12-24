# An internal class, variable or datum is another symbol when its name is built with one colon

Difficulty: Medium

A compiled `intern` answers `PKG::NAME` for `PKG:NAME` where the program holds a function of that name
(`.kb/symbol-runtime-api.md`, "An internal function has one name"). For any other internal symbol the
one-colon spelling is a symbol of its own. Two things follow.

**Answers.** Probed 2026-12-24, a package `GEO` of the program's own, `(sym s)` a defun that interns:

| form | interpreter | JVM and wasm |
| --- | --- | --- |
| `(symbol-value (sym "GEO:*UNIT*"))` | the value | `unbound-variable` |
| `(boundp (sym "GEO:*UNIT*"))` | `T` | `NIL` |
| `(assoc (sym "GEO:DATUM") '((geo::datum . 1)))` | the pair | `NIL` |
| `(eq (sym "GEO:SHAPE") 'geo::shape)`, a class | `T` | `NIL` |

**Size.** A class is still found, because every table of class designators holds both spellings
(`LispMacroExpander.addDesignatorSpellings`, `.kb/clos.md`, "A RUNTIME class designator"). Measured
2026-12-24 on `e19dc27f9` with the one-colon ones left out of the tables, raw / `gzip -9 -n`:

| module | now | without |
| --- | --- | --- |
| hello-ningle's Worker | 1,207,955 / 481,024 | 1,204,436 / 479,401 |
| hello-tiny-routes' | 642,964 / 272,046 | 640,757 / 271,000 |
| hello-clack's | 614,988 / 259,480 | 612,829 / 258,591 |
| hello-servlet's | 207,823 / 99,041 | 207,793 / 98,994 |
| `examples/java/http/Server.java`'s | 162,311 / 77,405 | 162,299 / 77,417 |

Plan:

1. The rows of the first table into the ci-spec case `symbol-runtime-api`, which holds the functions'.
2. Wasm: `emitOwnSpelling` (`WasmSymbolApiRuntimeBuilder`) asks whether `_intern` answered
   `PKG::NAME` out of the compile-time strings (an address below the run-time ones) in place of
   `_lookup`. The program then holds that symbol, whatever it names, and a module without `_lookup`
   answers too. This is right only once no table of the program spells the one-colon name, so 3 belongs
   to the same change.
3. `addDesignatorSpellings` keeps the canonical spelling alone.
4. JVM: `_ownSpelling` has no table of the strings to ask. The internal names among
   `Ctx.spelledLiterals`, in segments as `_lookup`'s, are one.
5. **The gate.** The own-spelling body is some 70 bytes, and a module whose tables lose one or two names
   (hello-servlet's lose 30 bytes) must not get it for them. The tables are made at the expansion, the
   gate of the intern after Pass 2: decide both on what the expansion knows (a symbol builder or a
   reader, and an internal function or class of the program's own).

The typep tables hold a class's bare member name as a third spelling. See whether anything still needs
it once an interned name is canonical.

Exit: the four rows answer as the interpreter on the four backends, no representative module larger, the
sizes in `.kb/optimize-dead-code-elimination.md`, "The names of the functions, one list".
