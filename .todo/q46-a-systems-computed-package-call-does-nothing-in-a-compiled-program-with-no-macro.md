# A system's computed package call does nothing in a compiled program with no macro

Difficulty: Low

A package call that computes an argument, at a system's top level, governs what the program reads after the
load on the interpreter. A compiled program runs it while it compiles only if something else opens the macro
pass. Measured 2026-12-28 (`e16de89447`, unchanged after the literal calls became one rule):

```lisp
;; the system
(defpackage :sh-app (:use :cl))
(in-package :sh-app)
(defun run () :run)
(export (list (intern "RUN")))

;; the program
(require :asdf)
(asdf:load-asd "/path/to/shsys.asd")
(asdf:load-system :shsys)
(print (sh-app:run))
```

- interpreter, SBCL: `:RUN`.
- JVM, P1, component: `The symbol RUN is not external in the SH-APP package`, a compile error.
- With `(defmacro id (x) x)` in the program, right on all four.

A computed `(shadow (list "TWICE"))` there is silent: `(eq 'twice 'sh-lib:twice)` in the system is true on the
compile paths, false on the interpreter and SBCL.

## Where

`UserMacroExpander.expand` answers the program as it is unless one of its activations holds; a computed package
call in a spliced system is none. Once the pass is open, `replayLibraryTopLevel` runs the call
(`.kb/packages.md`, "The compile image's packages").

## Plan

1. One more activation: a call of a package function that `PackageResolver.isLiteralPackageCall` does not take,
   between a system's `%begin-system` and `%end-system`. The program's own computed calls stay as they are.
2. Pin it in `UserMacroExpanderTest#aSplicedSystemReplaysAtMacroTimeButNotAComponentItsLoadLeavesUnrun` with a
   program of no macro.
3. Programs with no such call are byte-identical; count the size-report rows and the Workers that have one.
