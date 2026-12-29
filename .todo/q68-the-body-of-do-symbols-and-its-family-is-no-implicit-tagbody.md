# The body of `do-symbols` and its family is no implicit tagbody

Difficulty: Low

CLHS gives the body of `do-symbols`, `do-external-symbols` and `do-all-symbols` as `{tag | statement}*`. The
interpreter, the JVM, Preview 1 and the component read a tag there as a variable (2026-12-29):

```lisp
(defpackage :p (:use) (:export "A" "B"))
(let ((n 0)) (do-external-symbols (s :p) (incf n) (when (> n 1) (go out)) out (print s)) n)
```

SBCL 2.2.9 prints both symbols and answers 2; here `The variable OUT is unbound`.

With no package given, a program that mentions `*package*` nowhere does not compile: `(do-symbols (s) (when (eq s
'car) (print s)))` is `Cannot compile symbol: *PACKAGE*` on the three compile paths, `CAR` on the interpreter and SBCL.

## Plan
1. Wrap the body as `do`, `dolist` and `dotimes` do: `LispMacroExpander.iterationBody` in `expandDoSymbols` and
   `expandDoAllSymbols`, and in the interpreter's `evalDoSymbols` (`.kb/do-return-block.md`, "`tagbody`/`go`").
   A body without a tag keeps its expansion, so its programs keep their bytes.
2. Rows in ci-spec `iteration-bodies-are-implicit-tagbodies`.
3. Have the scan that defines `*package*` (`LispMacroExpander.injectMvSpillGlobal`) count a `do-symbols` or
   `do-external-symbols` with no package as a mention of it.
