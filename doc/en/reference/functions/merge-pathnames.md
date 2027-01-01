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

Every operator that takes the path of a file merges it that way before it acts:
[`open`](open.md), [`with-open-file`](../macros/with-open-file.md), [`load`](load.md),
[`probe-file`](probe-file.md), [`truename`](truename.md), [`directory`](directory.md),
[`file-write-date`](file-write-date.md), [`delete-file`](delete-file.md),
[`rename-file`](rename-file.md), [`ensure-directories-exist`](ensure-directories-exist.md)
and the `uiop` functions built on them. Binding the variable to a directory therefore
makes relative names name the files there:

```console
(let ((*default-pathname-defaults* #P"/var/app/"))
  (with-open-file (s "app.log")
    (read-line s)))   ; reads /var/app/app.log
```

A file stream passed as a path is not merged: its path was when the file was opened.
The file functions of the other languages a program loads take a relative path from the
working directory, whatever the variable holds, except Scheme's `file-exists?`, which
merges. In compiled output the operators merge when the program itself binds or sets the
variable or quotes its name; a binding that only a file loaded at run time, or text the
program reads and evaluates, contains does not reach them.

This is how a library names a file relative to a directory it computed earlier
-- a data file next to its own sources, say. `uiop:merge-pathnames*` is the
ASDF/UIOP spelling of the same merge.

```lisp
(merge-pathnames "zoneinfo/" "/opt/local-time/")   ; => #P"/opt/local-time/zoneinfo/"
```

## Backend support

Works on all four backends: one definition in rontolisp source, spliced into the
program when it is referenced.
