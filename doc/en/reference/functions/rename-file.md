# rename-file

`(rename-file file new-name)`

Renames (moves) `file` to `new-name` and returns three values: the defaulted new
name as a pathname, and the [`truename`](truename.md) of the file before and after
the rename. `file` is merged with `*default-pathname-defaults*`, and `new-name` with
the result, the way [`merge-pathnames`](merge-pathnames.md) merges, so a bare file name
keeps the original directory, and one without a type the original type too. Anything that
leaves the file where it was signals -- "it was not there" included, exactly like
[`delete-file`](delete-file.md).

```console
CL-USER> (rename-file "notes.txt" "notes.bak")
#P"notes.bak"
CL-USER> (rename-file "db/2026.up.sql" "2026.down.sql")
#P"db/2026.down.sql"
CL-USER> (multiple-value-list (rename-file "notes.bak" "notes.txt"))
(#P"notes.txt" #P"/home/me/notes.bak" #P"/home/me/notes.txt")
```

## Backend support

All four backends rename for real. Both WASM backends move through the `path_rename` WASI import (Preview 1 directly, `--component` through `wasi:filesystem`'s `rename-at`); "it was not there" signals the same `file-error` as [`delete-file`](delete-file.md) everywhere.
