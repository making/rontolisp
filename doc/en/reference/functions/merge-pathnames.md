# merge-pathnames

`(merge-pathnames pathname &optional defaults)`

Fills the gaps in `pathname` from `defaults` and returns the merged pathname.
Both arguments take either spelling (a pathname or a namestring). The *directory*
of `pathname` (everything through the last `/`) wins when it is absolute, is
appended to `defaults`' directory when it is relative, and is taken from
`defaults` when `pathname` has none. The *name* and the *type* -- split as
[`pathname-name`](pathname-name.md) and [`pathname-type`](pathname-type.md) split
them -- are filled one at a time, each from `defaults` when `pathname` lacks it:

| Call | Result |
|------|--------|
| `(merge-pathnames "z.q" "d/y.txt")` | `#P"d/z.q"` |
| `(merge-pathnames "z" "d/y.txt")` | `#P"d/z.txt"` |
| `(merge-pathnames "e/" "d/y.txt")` | `#P"d/e/y.txt"` |
| `(merge-pathnames (make-pathname :type "x") "d/y.txt")` | `#P"d/y.x"` |

Omitting `defaults` merges against `*default-pathname-defaults*`, initially
`#P""`, which leaves `pathname` unchanged.

This is how a library names a file relative to a directory it computed earlier
-- a data file next to its own sources, say. `uiop:merge-pathnames*` is the
ASDF/UIOP spelling of the same merge.

```lisp
(merge-pathnames "zoneinfo/" "/opt/local-time/")   ; => #P"/opt/local-time/zoneinfo/"
```

## Backend support

Works on all four backends: one definition in rontolisp source, spliced into the
program when it is referenced.
