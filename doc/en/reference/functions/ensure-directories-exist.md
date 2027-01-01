# ensure-directories-exist

`(ensure-directories-exist pathspec &key verbose)`

Creates the directory component of `pathspec`, including every missing parent, and returns two values: `pathspec`, and whether anything was created. The directory component is everything up to and including the last `/`, so `"logs/app.log"` creates `logs/` and leaves the file alone; a namestring that already ends in `/` *is* the directory; a namestring with no `/` names a file in the working directory and creates nothing. Where a program has bound [`*default-pathname-defaults*`](merge-pathnames.md), the path merged with it is the one created, and the first value is still `pathspec` as given. An existing directory is not an error.

With a true `:verbose`, a directory that had to be created is reported on standard output (`creating directory: logs/2026/`).

Works on all four backends. Both WASM backends create every missing level through the `path_create_directory` WASI import (Preview 1 directly, `--component` through `wasi:filesystem`'s `create-directory-at`), and signal when the directory could not be created — unlike [`file-write-date`](file-write-date.md) this operation has no "cannot be determined" answer in its contract: either the directory exists afterwards or it does not.

```console
(ensure-directories-exist "logs/2026/app.log")   ; => "logs/2026/app.log", T
(ensure-directories-exist "logs/2026/app.log")   ; => "logs/2026/app.log", NIL
(with-open-file (out "logs/2026/app.log" :direction :output)
  (write-line "started" out))
```
