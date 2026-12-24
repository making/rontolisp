# package-error-package

`(package-error-package condition)`

The offending package designator out of a `package-error` condition -- the value
[`make-package`](make-package.md) and friends signal it with, a keyword. A walk of a
package that does not exist ([`do-symbols`](../macros/do-symbols.md),
[`with-package-iterator`](../macros/with-package-iterator.md),
[`apropos-list`](apropos-list.md)), [`package-name`](package-name.md),
[`package-use-list`](package-use-list.md),
[`package-used-by-list`](package-used-by-list.md) and
[`package-shadowing-symbols`](package-shadowing-symbols.md) signal it with the
designator as given. `nil` when the failure names no package (an empty name).

```lisp
(handler-case (make-package :cl)
  (package-error (c) (package-error-package c))) ; => :CL
(handler-case (package-use-list "NO-SUCH")
  (package-error (c) (package-error-package c))) ; => "NO-SUCH"
```
