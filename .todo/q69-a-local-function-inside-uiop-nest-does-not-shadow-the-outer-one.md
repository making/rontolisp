# A local function inside `uiop:nest` does not shadow the outer one

Difficulty: Low

`(uiop:nest a b c)` is `(a... (b... c))`, so a `flet` among its forms binds in every form after it. The walks read
the forms side by side. Interpreter, JVM, Preview 1 and component alike, 2026-12-29:

```lisp
(flet ((m (x) (list :o x)))
  (uiop:nest (flet ((m (x) (list :i x)))) (m 1)))
```

SBCL 2.2.9 answers `(:I 1)`; here `(:O 1)`, the outer function.

## Plan
1. `CallSiteWalk.byUiopShape` has no row for `nest`. Walk its expansion (`LispMacroExpander.expandUiopNest`, which
   `CallSiteWalk` may not refer to: `PackageCycleTest`), or thread `Rewriter.binding` from one form to the next. Probe
   a macro and an iterator of the name too.
2. A row in ci-spec `uiop-utility-helpers`. A program without a `nest` keeps its bytes.
