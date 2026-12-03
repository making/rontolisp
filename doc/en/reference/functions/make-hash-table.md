# make-hash-table

`(make-hash-table &key test size rehash-size rehash-threshold)`

Creates and returns a new, empty hash table. The default test is `eql`, as in ANSI Common Lisp: numbers and characters match by type and value, a symbol matches itself, and an aggregate (a cons, a string, a vector, an instance) matches only the same object, so an entry survives its key's later mutation. `:test 'eq` keys aggregates by identity too. `:test 'equal` compares keys structurally, so list and string keys match by value, while a structure or CLOS instance key matches only itself and survives a later change of its slots. `:test 'equalp` widens that: the table folds each key to a case-insensitive representative before placing it, so `"CS"` and `"Cs"` are one key (see [data types](../data-types.md) for what folds and what does not). The test is a symbol or one of the four functions (`#'equalp`), written literally or computed at run time. `:size`, `:rehash-size` and `:rehash-threshold` are accepted and ignored; any other keyword (an implementation's own, such as SBCL's `:weakness` or `:synchronized`) signals a `program-error`, unless `:allow-other-keys` is true. Store entries with `(setf (gethash key table) value)` and read them with `gethash`.

A key built at run time -- a list, a string read from input -- finds an entry stored under another object with the same contents only in an `equal` or `equalp` table. (Two equal string literals of the program are one object, see [`eq`](eq.md), so a literal key finds a literal under every test.)

```lisp
(let ((by-identity (make-hash-table))
      (by-contents (make-hash-table :test 'equal)))
  (setf (gethash (list 1 2) by-identity) 'a)
  (setf (gethash (list 1 2) by-contents) 'a)
  (list (gethash (list 1 2) by-identity)
        (gethash (list 1 2) by-contents))) ; => (NIL A)
```

```lisp
(let ((h (make-hash-table :test 'equalp)))
  (setf (gethash "x" h) 1)
  (gethash "X" h)) ; => 1
```
