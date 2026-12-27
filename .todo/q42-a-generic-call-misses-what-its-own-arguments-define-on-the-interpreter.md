# q42. A generic call misses what its own arguments define, on the interpreter

Difficulty: Medium

Measured 2026-12-28 (interpreter; SBCL 2.2.9 prints `3` and `6`):

```lisp
(defclass base () ((n :initarg :n :reader n-of)))
(defun make-late (n) (eval '(defclass late (base) ())) (make-instance 'late :n n))
(print (n-of (make-late 3)))      ; No applicable method: N-OF on LATE

(defgeneric area (x))
(defmethod area ((x string)) :string)
(defun add-method (n) (eval '(defmethod area ((x integer)) (* x 2))) n)
(print (area (add-method 3)))     ; No applicable method: AREA on INTEGER
```

The second call of each answers. `LispEvaluator.evalCons` resolves the head's function, then evaluates
the arguments; a `defclass`/`defmethod` an argument runs replaces the generic's dispatcher
(`regenerateDispatcher`), and the call goes to the one it resolved before. A `#'area` held across the
`defmethod` is late-bound and right (`.kb/clos.md`, "Where each path hooks in").

A program meets it without `eval`: `(asdf:component-name (asdf:find-system "x"))` where the `.asd` of
`x` loads a `:defsystem-depends-on` that defines the class of the system.

**Plan**: where the head names a generic, call the current dispatcher when the binding changed while
the arguments ran; the three resolving branches and the noted call (`CallNote`) alike. Compare the
binding only, so that a call whose arguments define nothing costs nothing it does not cost today
(`.kb/interpreter-expansion-memo.md`). Done when both programs above print SBCL's answers, pinned in the
interpreter's CLOS tests.
