# r32: a place macro reads a variable its own index stores, and setf skips a method on two accessors

Difficulty: Medium

Four wrong answers, each the same on the backends named. SBCL's in the middle column,
measured 2027-01-01.

| | SBCL | here |
|---|---|---|
| `(let* ((s (vector 1 2 3)) (o s)) (incf (aref s (progn (setq s (vector 7 8 9)) 0)) 10) (list s o))`; `push`, `pop` and `pushnew` of an `aref`, `svref`, `char` likewise (an `nth`, `car` or `gethash` place is right) | `(#(7 8 9) #(11 2 3))` | all four: `(#(17 8 9) #(1 2 3))` |
| `(rotatef (char s (symbol-macrolet ((y s)) (setq y (copy-seq "xyz")) 0)) (my-car c))`, `my-car` a `defsetf` place, `s` `"abc"`, `c` `(#\z)`; the same with the store made by a user macro or in a subform of the other place (a plain `(setq s ...)` in the index is right) | `s` `"xyz"`, the old string `"zbc"`, `c` `(#\a)` | all four: `"zyz"`, `"abc"`, `(#\x)` |
| `(defclass k () (d))` with `(defmethod (setf documentation) (new (x k) type) ...)`, then `(setf (documentation (make-instance 'k) 'function) "m")`; `(setf (class-name i) 'n)` with a method on `(setf class-name)` likewise (`#'(setf documentation)` calls the method) | the method runs | all four: the built-in store |
| `(defmacro my-setq (a b) (list 'setq a b))` `(let ((x 5)) (defmacro m () x) (my-setq x 6))` `(print (m))` | 6 | compiled: 5; the interpreter 6 |

The first two have one cause: a store into a string literal writes the copy back to the
variable, so the first argument of `aref`, `char`, `schar`, `elt` and `row-major-aref`
stays a variable (`UserPlaces.STRING_PLACES`, and `LispMacroExpander`'s place macros)
unless the walk sees the form assign it.

## Plan
1. The variable in a temporary, evaluated first, and the copy written back only while the
   variable is still `eq` to the temporary. The same module for a place whose subforms
   assign nothing.
2. `setf` of `documentation` and `class-name` calls the generic function where the program
   has a method on it (`.kb/clos.md`, "A user method on a BUILT-IN name").
3. `UserMacroExpander.assignedNames` reads the body before its macros are expanded. Ask it
   of the expansion, or refuse the constant when an operator of the body is a user macro.
