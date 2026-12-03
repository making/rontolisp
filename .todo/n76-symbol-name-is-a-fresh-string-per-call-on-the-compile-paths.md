# symbol-name is a fresh string per call on the compile paths

Difficulty: Medium

`(symbol-name s)` answers the same object on every call on the interpreter and on SBCL, and a
fresh string per call on the JVM, P1 and the component. A table made with no `:test` is an `eql`
one, so a table keyed by symbol names finds its entries on the interpreter and misses on the three
compile paths:

```lisp
(defvar *h* (make-hash-table))
(defvar *s* 'car)
(setf (gethash (symbol-name 'car) *h*) 1)
(print (list (gethash (symbol-name 'car) *h*) (eq (symbol-name 'car) (symbol-name 'car))
             (eq (symbol-name *s*) (symbol-name *s*)) (gethash (symbol-name *s*) *h*)
             (let ((n (symbol-name *s*))) (setf (gethash n *h*) 2) (gethash n *h*))))
```

Measured 2026-12-04: SBCL and the interpreter print `(1 T T 1 2)`; the JVM, P1 and the component
print `(NIL T NIL NIL 2)`. The second element is `T` there only because that call folds: the same
`(symbol-name 'car)` in a key position is evaluated at run time and allocates.

## What to decide

- One object per symbol name on the compile paths, or the divergence stays documented.
  `.kb/hash-tables.md`, "Strings under eq/eql", declined it for its cost: `_intern` in every wasm
  module with a computed `symbol-name`. Measure that cost first.
- JVM: the name string is built per call. Interning the framed string would also make it `eq` to an
  equal literal, as it is on the interpreter.
- WASM: the name string has to be kept with the symbol. A literal symbol has a static id; a symbol
  interned at run time sits in `_intern`'s table.

## Definition of done

The program above prints `(1 T T 1 2)` on all four backends, pinned by a ci-spec case, and a module
that calls no `symbol-name` keeps its bytes.
