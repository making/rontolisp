# delete-package

`(delete-package package-designator)`

Removes a package -- the registration and its nicknames -- and returns `t`.
Deleting a built-in package signals a catchable `package-error`, because every
backend resolved against it; so does a designator that names no package. A
compiled program's own [`defpackage`](../special-forms/defpackage.md) product is
deleted from what its lookups answer, and a `defpackage` of the name run later
brings its definition back.

```lisp
(make-package :doc-dp)
(delete-package :doc-dp) ; => T
(find-package :doc-dp) ; => NIL
```
