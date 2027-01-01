# Scheme's `file-exists?` looks where a Common Lisp caller's `*default-pathname-defaults*` points

Difficulty: Low

In a Common Lisp program that sets `*default-pathname-defaults*` to `sub/` and loads a Scheme file, measured 2027-01-01
on all four: `(open-input-file "s.txt")` and `(delete-file "s.txt")` take `./s.txt`, `(file-exists? "s.txt")` answers for
`sub/s.txt`. It is a bare `probe-file` (`SchemeBuiltins`), which merges with the variable; the other file procedures
stand in the binding of it that keeps it out (`UnmergedPath`; `.kb/pathnames.md`, "The default is merged once").

## Plan
Put that `probe-file` into the same binding, as `load` of the same table. A program that gives the variable no value
loses the binding again (`PathnameDefaults.settle`), so its bytes stay. Take the exception out of `.kb/pathnames.md`
and of `doc/{en,ja}/reference/functions/merge-pathnames.md`.

## Gate
`RontoLispCliTest#aCommonLispProgramLoadsFilesOfTheOtherLanguages` asks it too; a Scheme program's bytes stay.
