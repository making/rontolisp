# `merge-pathnames` takes the file name as a whole

Difficulty: Medium

Common Lisp fills a missing name and a missing type from the defaults one at a time (CLHS
`merge-pathnames`). Ours takes the file, what follows the last `/`, from one side or the other, as
its reference page says. Measured 2026-12-25, the same on all four backends, against SBCL 2.2.9:

| form | SBCL | ours |
| --- | --- | --- |
| `(merge-pathnames "z" "d/y.txt")` | `d/z.txt` | `d/z` |
| `(merge-pathnames (make-pathname :type "x") "d/y.txt")` | `d/y.x` | `d/.x` |
| `(merge-pathnames "z.q" "d/y.txt")`, `(merge-pathnames "e/" "d/y.txt")` | `d/z.q`, `d/e/y.txt` | same |
| `(make-pathname :type "x" :defaults "d/y.txt")` | `d/y.x` | same |

The second row is how portable code names a file beside its source.

## Plan

- First row: the prelude defun (`LispPreludeLibrary`) splits at the last `/` only; take the type from the
  defaults where the file has none, with `%pathname-split`, which already tells a leading dot from a type.
- **Second row: a flat namestring cannot hold a type without a name.** `(make-pathname :type "x")` is
  `.x`, name `.x` and no type, so the merge cannot tell it from the file `.x`. Decide what represents it
  before touching the merge.
- `CompileTimePathnameFolder` folds `uiop:merge-pathnames*` and `enough-namestring` is the inverse
  (`.kb/pathnames.md`, "The algebra over the flat namestring"): the three have to agree.
- Weigh the size of a program that merges and of the clack Worker. Docs: `merge-pathnames.md` (en and ja).
