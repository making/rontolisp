# n73. make-hash-table and make-array reached by a run-time name on the compile paths

Difficulty: Medium

Measured 2026-12-03 (same on the commit before and after the keyword-row change):

```lisp
(print (hash-table-test (funcall (read-from-string "make-hash-table") :test 'eql)))
;; interpreter EQL; JVM, wasm P1, component EQUAL
(print (funcall (read-from-string "make-array") 2 :initial-element 5))
;; interpreter and JVM #(5 5); wasm P1 and component "The function MAKE-ARRAY is undefined"
```

- `:test` through the wrapper reached by name: the wrapper passes `(getf kw :test)` as a computed
  test, which only `%make-hash-table-by-test` honours; the selection (`mayMakeHashTableWithComputedTest`,
  `.kb/hash-tables.md`) is a surface fact that a run-time name producer does not trip.
- wasm-GC: the `make-array` wrapper is gated with the fill-pointer array group, which a program using
  no array operator by name does not open, so the name registry has no entry.

Done when: both lines print the interpreter's answer on all four backends (a ci-spec case), and a
program without a run-time name producer stays byte-identical.
