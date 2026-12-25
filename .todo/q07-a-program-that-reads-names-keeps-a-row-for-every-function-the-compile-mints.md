# A program that reads names keeps a row for every function the compile mints

Difficulty: Medium

A program with `eval`, `read`, `read-from-string` or a run-time `load` has a registry row for every function it can
know (`.kb/optimize-dead-code-elimination.md`, "A name no program is told of has a row only where a constant spells
it"). A function a pass of the compile names itself still counts as the program's: a condition's maker or signaller
lifted out of its site (`%ERROR-RT-N`, `%SIGNAL-RT-N`, `%WARN-RT-N`), `%MOP-FILL-N`, `%MMI-N`, `%ER-N`, `%SR-N`,
`%RD-...-E`, a class's constructor (`PKG::%MAKE-<CLASS>`), the two halves of a lowered built-in with methods
(`...--builtin`, `...--dispatch`). The row keeps the function alive and its parameters boxed. Of the rows no constant
spells they are 282 of hello-ningle's 885 and 110 of `console/roman.lisp`'s 117.

## Measured (2026-12-26)

Every `%` name the program's source does not write taken for such a name, raw / gzip -9: hello-ningle 733,736 /
348,715 -> 730,293 / 346,342, hello-clack 351,061 / 174,060 -> 350,194 / 173,368, `console/roman.lisp` 1,088,459 /
318,582 -> 1,077,626 / 316,018. The modules were not run. That rule is wrong: a program knows the accessors of its own
`(defstruct %point x y)` and what its macros name (`%POINT-X` is written nowhere), so these are upper bounds.

## Plan

1. Know a minted name by who made it, not by its shape: the pass that mints it says so (a set beside the names a
   lowering returns, or one predicate next to the prefixes in `LispNames`, as `LispMacroExpander.genericOfMethodFunction`
   is for a method's body), and `DesignatorSpellings.arrivesUnspelled` asks. A constructor is `ClosRegistry`'s to name.
2. First find what calls one by a name held as data: `make-instance` of a class named at run time,
   `make-condition` and `error` of a computed type, `slot-definition` readers, `change-class`.
3. A row of `DesignatorSpellingsTest#aProgramThatReadsNamesAsksForTheFunctionsItIsToldOf`; the ci-spec corpus and its
   standalone cases that read or evaluate, on the four backends.

Exit: hello-ningle, hello-clack and `console/roman.lisp` smaller by what the minted names account for, no program
larger, outputs the same on the four backends.
