# documentation

`(documentation name doc-type)` / `(setf (documentation name doc-type) docstring)`

Reads and writes the documentation string of `name` for `doc-type`. When a program
names `documentation` (a call, `#'documentation`, an `eval`'d or computed name
included), the docstrings of its own definitions are kept in a table: `defun`
(including `(setf name)` functions), `defmacro` and `defgeneric` under
`'function`; `defvar`/`defparameter`/`defconstant` under `'variable`;
`defclass`, `define-condition` and `deftype` under `'type`; `defstruct` under both
`'type` and `'structure`. A program that never names `documentation` keeps no
docstrings and compiles unchanged. `(setf (documentation ...) ...)` stores the
string at run time and returns it.

Lite: a function object (a `#'f` or a lambda) as `name`, and a doc-type other than
the symbol above, answer `nil`. Both are generic functions: a method the program
defines on `documentation` or `(setf documentation)` runs for its arguments.

```lisp
(defun greet () "hi" (list 'hello))
(documentation 'greet 'function) ; => "hi"
(setf (documentation 'greet 'function) "Says hi.") ; => "Says hi."
(documentation 'greet 'function) ; => "Says hi."
```
