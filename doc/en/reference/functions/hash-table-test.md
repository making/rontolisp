# hash-table-test

`(hash-table-test hash-table)`

Returns the test the table's lookups implement: `eql` for a table made with no `:test` or with `:test 'eql` and `eq` for one made with `:test 'eq`, whose aggregates key by identity, `equal` for a table made with `:test 'equal`, and `equalp` for one made with `:test 'equalp`, whose keys are folded to a case- and float-insensitive representative before they are placed.

```lisp
(list (hash-table-test (make-hash-table))
      (hash-table-test (make-hash-table :test 'equalp))) ; => (EQL EQUALP)
```
