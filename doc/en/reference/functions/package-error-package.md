# package-error-package

`(package-error-package condition)`

The offending package of a `package-error` condition. A designator that names no
package comes back as the operator was given it -- a string, a keyword, a symbol
-- and as a string from [`defpackage`](../special-forms/defpackage.md), `in-package`
and [`uiop:add-package-local-nickname`](uiop-add-package-local-nickname.md). A
failure about a package that exists (a taken name, a name conflict) holds the
package, the keyword [`find-package`](find-package.md) answers. `nil` when the
failure names no package (an empty name).

```lisp
(handler-case (make-package :cl)
  (package-error (c) (package-error-package c))) ; => :CL
(handler-case (use-package (list :cl "NO-SUCH"))
  (package-error (c) (package-error-package c))) ; => "NO-SUCH"
```
