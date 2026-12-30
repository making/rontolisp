# logical-pathname

`(logical-pathname pathspec)`

The pathname of a namestring whose host is defined through
[`logical-pathname-translations`](logical-pathname-translations.md). Any other
argument signals a `type-error`, as Common Lisp requires; no host, `SYS`
included, is predefined.

```lisp
(setf (logical-pathname-translations "APP") '(("**;*.*.*" "/opt/app/**/*.*")))
(namestring (logical-pathname "APP:SRC;FOO.LISP"))
; => "APP:SRC;FOO.LISP"
```

The answer is an ordinary pathname value carrying the namestring; `(typep p
'logical-pathname)` is `t` for a pathname whose namestring names a defined host and
`nil` for every other value. A file stream is a designator too, and a pathname given
is answered itself. Every file operator -- `open`, `probe-file`, `truename`,
`delete-file`, `rename-file`, `directory`, `ensure-directories-exist`,
`file-write-date`, `load` -- translates a logical namestring to its physical file
through [`translate-logical-pathname`](translate-logical-pathname.md); the truenames
and the defaulted name a renamed file's answer carries stay physical, the rename's
defaulted name stays logical.

## Backend support

All four backends -- one definition in rontolisp source over primitives every
backend has.
