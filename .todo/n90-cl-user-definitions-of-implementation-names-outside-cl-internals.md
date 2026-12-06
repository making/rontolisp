# cl-user definitions of implementation names outside CL_INTERNALS

Difficulty: Medium

A `cl-user` definition of a `cl` implementation-internal name is refused on every backend
(`PackageResolver.clUserInternalDefinitionRefusal`), but only for `PackageRegistry.CL_INTERNALS`.
The implementation claims more bare `%` names (measured 2026-12-06 from `LispNames` and the
Lisp sources): 259 `%` constants of `LispNames` outside `CL_INTERNALS` that no library
defines (dispatcher operators and run-time names such as `%check-string`, `%check-symbol`),
and about 620 `%` helpers only Lisp libraries define. A program defining one in `cl-user`
collides by spelling:

- `(defun %check-string (x y) (list :mine x y))`, `(print (%check-string 1 2))`: interpreter
  `(:MINE 1 2)`, JVM `The value 1 is not of type STRING`, wasm and component `1`.
- A library-only helper the program defines is not spliced (`programDefines`), so the
  library's other definitions call the program's.

## Plan

- Find which of these names the expansions and dispatchers emit as calls; decide per class
  whether they belong in `CL_INTERNALS` (refused in `cl-user`, the package's own elsewhere)
  or the refusal reads a wider set. The set must be available without reflection over
  `LispNames` (native image, Web Image).
- Byte-identical output for programs defining none of them; pin in
  `ClRedefinitionWarningsTest#aClUserDefinitionOfAnImplementationInternalIsRefusedOnEveryPath`.
