# `pop` and `pushnew` read an accessor twice, and a write into a string literal is lost without a signal

Difficulty: Medium

Measured 2027-01-01; "here" is the interpreter, the JVM and P1 alike unless it says otherwise.

| | SBCL 2.2.9 | here |
| --- | --- | --- |
| `(pop (acc 0))`, `(pushnew 6 (acc 0))`, `(setf (getf (acc 1) :c) 3)`, `acc` a function with a `(setf acc)` function or a slot's `:accessor` (`push`, `remf`, `incf` and a `defsetf` place are right) | calls `acc` once | twice |
| `(let ((l (list "abc"))) (rotatef (char (car l) 0) (char (car l) 1)) l)`; `shiftf`, `psetf`, `(setf (values (char (car l) 0)) #\z)` and a `define-modify-macro` macro likewise | `("bac")` | `("abc")`; `(setf (char (car l) 0) #\z)` signals |
| a macro of the program over the temporaries and the store of `(get-setf-expansion '(char s 0))`, `s` a literal's variable | `"zbc"` | `"abc"` |
| `(eval (list 'let* '((s "abc")) '(setf (char s 0) #\z) 's))` | `"zbc"` | the interpreter `"zbc"`, compiled `"abc"` |
| `(defmethod documentation ((x k) type) :mine)`, then `(documentation (make-instance 'k) t)` (`#'documentation` asks the method) | `:MINE` | `NIL` |

## Plan

1. `expandPop`, `expandPushnew` and the `GETF` arm of `expandSetf` (`LispMacroExpander`): the place read once, into a
   temporary, where its accessor is a call of the program's code. A standard accessor's second read shows nothing, so
   such a place keeps its bytes. Measure a CLOS program: one call less a site.
2. A temporary that holds the string a call answers (`PlaceTemps`, the setf expansion): the write signals as `setf`'s
   does (`.kb/string-write-runtime.md`, "A string LITERAL is never written"), without a byte more where the place is an
   array's. A variable's in a setf expansion: `LispMacroExpander.ownString`.
3. The compiled `eval` gives the copy to the variable (`%eval-store-char`, `%eval-store-elt`, `%eval-store-aref` in
   `src/main/resources/am/ik/rontolisp/macro/eval-macros.lisp`), or signals.
4. `documentation` among the built-in names a method is dispatched on (`compiler/ShadowedBuiltins`, `.kb/clos.md`, "A user
   method on a BUILT-IN name"). Its writer is done.
