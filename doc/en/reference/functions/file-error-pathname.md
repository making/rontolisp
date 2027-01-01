# file-error-pathname

`(file-error-pathname condition)`

The pathname a `file-error` condition carries: the designator the failed operation was given, as given unless the program has bound [`*default-pathname-defaults*`](merge-pathnames.md), in which case it is the merged path (from [`load`](load.md) and [`ensure-directories-exist`](ensure-directories-exist.md) the designator as given even then). [`open`](open.md), [`delete-file`](delete-file.md), [`rename-file`](rename-file.md) and [`truename`](truename.md) signal `file-error` on all four backends.

```lisp
(handler-case (delete-file "fep-missing/notes.txt")
  (file-error (e) (namestring (file-error-pathname e)))) ; => "fep-missing/notes.txt"
```
