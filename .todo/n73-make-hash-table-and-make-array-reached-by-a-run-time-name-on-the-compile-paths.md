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

Same family (measured the same day, before and after): a program methoding `make-hash-table`
recurses forever on the JVM and wasm (StackOverflowError / trap), interpreted it answers EQL:

```lisp
(defgeneric make-hash-table (a &rest r))
(defmethod make-hash-table ((a string) &rest r) (list :mine a r))
(print (hash-table-test (make-hash-table :test 'eql)))
```

The forwarder's fallback reaches `%make-hash-table-by-test`, whose own `make-hash-table` calls the
call-site rewrite (`ShadowedBuiltins`) sends back to the dispatcher.

Done when: the three programs print the interpreter's answer on all four backends (a ci-spec case), and a
program without a run-time name producer stays byte-identical.
