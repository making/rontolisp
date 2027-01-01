# make-package

`(make-package name &key :use :nicknames)`

Creates a package at run time and returns it -- the upcased canonical name as a
keyword, in [`find-package`](find-package.md)'s package-value shape. The name and nicknames are
upcased the way the reader upcases source, so `:my-pkg` and `"MY-PKG"` name the
same package. Each `:use` entry must name a package the program already knows (a
built-in or a [`defpackage`](../special-forms/defpackage.md) product); the new
package starts empty. What [`intern`](intern.md), [`export`](export.md), [`import`](import.md),
[`shadowing-import`](shadowing-import.md) and [`shadow`](shadow.md) put into it is
recorded in its member table -- on every backend -- so [`find-symbol`](find-symbol.md),
[`do-symbols`](../macros/do-symbols.md) and
[`with-package-iterator`](../macros/with-package-iterator.md) see it and
[`unintern`](unintern.md) can take it out again.

A name or nickname that collides with a registered package or nickname signals a
correctable `package-error`: its `continue` restart returns the package of that name, or
leaves the nickname out. An unknown `:use` entry signals a `package-error`; an unknown
keyword is a `program-error`. Read/compile-time
packages are never affected: creating over one signals instead of replacing it.
A package a `make-package` made while the program compiled (in a compile-time
`eval-when` or a system the program loads) is one of those in a compiled program,
and the program's `make-package` of it answers it the first time it runs
([packages](../packages.md)).

```lisp
(make-package :doc-mp :use '(:cl) :nicknames '(:dmp)) ; => :DOC-MP
(find-package :dmp) ; => :DOC-MP
(delete-package :doc-mp) ; => T
```
