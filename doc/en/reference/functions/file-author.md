# file-author

`(file-author pathspec)`

Returns the file's author as a string, or `nil` when it is unknown. Every backend
answers `nil`. A wild pathspec names no file and signals a `file-error`.

```lisp
(file-author "notes.txt") ; => NIL
```
