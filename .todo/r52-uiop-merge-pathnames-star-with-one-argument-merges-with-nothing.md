# `uiop:merge-pathnames*` with one argument merges with nothing

Difficulty: Low

Measured 2027-01-01, `*default-pathname-defaults*` bound to `#P"/a/"`:

| form | interpreter | JVM, Preview 1, component | SBCL 2.2.9 (its uiop) |
| --- | --- | --- | --- |
| `(uiop:merge-pathnames* "m.txt")` | `type-error` (`NIL`) | `#P"m.txt"` | `#P"/a/m.txt"` |
| `(uiop:merge-pathnames* "m.txt" nil)` | `type-error` (`NIL`) | `#P"m.txt"` | `"m.txt"`, the argument itself |

No second argument means `*default-pathname-defaults*`; a nil one answers the first as it is.

## Gate
Both rows answer SBCL's on all four, in an existing ci-spec case; a program that always gives the defaults keeps its
bytes.
