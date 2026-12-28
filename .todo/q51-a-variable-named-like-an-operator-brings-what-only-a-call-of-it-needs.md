# A variable named like an operator brings what only a call of it needs

Difficulty: High

CLHS 11.1.2.1.2.1 lets a program bind `load`, `read` or `intern` as a lexical variable. Most whole-program scans ask
whether a NAME occurs (`SymbolCensus.holds`, `LispMacroExpander.usesSymbol`), so the variable brings the machinery of
the operator. The scans for a signal, the renderer and an instance read code positions already
(`CallSiteWalk.anyCall`, `.kb/error-handling.md`).

Measured 2026-12-28, Preview 1, raw / `gzip -9`, `(defun f (NAME x) (if NAME (print x) (print 1))) (f nil 2) (f t 3)`,
672 / 494 for a name that is no operator's; 569 of 735 names cost that, the most expensive of the others are:

| parameter | raw / gzip -9 |
|---|---|
| `load` | 227,924 / 112,153 |
| `find-method`, `compute-applicable-methods` | 173,575 / 68,407 |
| `add-method`, `ensure-generic-function`, `method-qualifiers`, `remove-method` | 171,632 / 67,872 |
| `apropos`, `apropos-list`, `do-all-symbols`, `find-all-symbols` | 34,013 / 28,576 |
| `with-package-iterator`, `do-symbols` | 29,400 / 24,583 |
| `make-package`, `delete-package`, `rename-package`, `do-external-symbols` | 25,184 / 21,124 |
| `write`, `pprint` and its kin | 12,898 / 6,328 |
| `find-symbol`, `intern`, `gentemp` | 6,957 / 5,531 |
| `class-of`, `find-class`, `slot-missing`, `slot-unbound` | 5,384 / 3,512 |
| `read`, `read-from-string`, `subtypep` | 4,259 to 4,654 |
| `compile`, `coerce`, `typep`, `symbol-function` | 3,049 to 3,658 |
| `describe`, `abort`, `continue`, `handler-bind`, `slot-value`, `open`, `eval` | 955 to 2,137 |

`define-method-combination`, `define-setf-expander`, `define-symbol-macro`, `defpackage`, `defsetf`, `defstruct`,
`in-package` and `load-time-value` do not compile as a parameter at all.

Used as a variable, in 279 Quicklisp projects (projects / uses): `abort` 16 / 32, `open` 7 / 21, `read` 6 / 15, `load`
6 / 10, `intern` 5 / 11, `slot-value` 4 / 6, `continue` 3 / 5, `symbol-function` 3 / 3, `write` 2 / 6. No Lisp program
of `examples/` names one so.

## Plan

1. A failing test of the eight names that do not compile, then the fix.
2. Count what the libraries the Workers and the size report load would lose; when it is nothing, close this after 1.
3. Rename the lexical bindings of the names a scan asks for apart, once, ahead of the scans:
   `compiler/SpecialDeclarationScoping` does that for the names a local special declaration names. A `&key`
   parameter, a `with-slots` entry, a BOA constructor's parameter and what prints a lambda list keep their spelling.
   The alternative, turning every mention scan into a walk of code positions, costs a walk a scan and leaves the next
   scan to repeat the mistake.
4. Pin with `LispMacroExpanderTest#aNameThatIsNoCallIsScannedAsAnyOther`: its operators are the ones read by position
   now.
