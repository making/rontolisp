# assoc

`(assoc key alist &key test key)`

Searches an association list (a list of `(key . value)` pairs) and returns the first pair whose car matches `key`, or `nil` if none matches. The comparison is `eql` by default; the optional `:test` keyword takes a function designator to use a different comparison (e.g. `#'equal` for string keys), and the optional `:key` keyword takes a selector function applied to each pair's car before the comparison. The returned pair shares structure with the alist. An `alist` that is not a list, or a dotted one the search reaches the end of, signals a `type-error`; so does an element the search reaches that is not a pair, except `nil`, which is skipped. Use `rassoc` to search by value instead of by key.

```lisp
(assoc 'b '((a . 1) (b . 2))) ; => (B . 2)
```

```lisp
(assoc "b" '(("a" . 1) ("b" . 2)) :test #'equal) ; => ("b" . 2)
```

```lisp
(assoc 2 '((1 . a) (2 . b)) :key (lambda (k) (+ k 1))) ; => (1 . A)
```

```lisp
(handler-case (assoc 1 5) (type-error (e) (princ-to-string e))) ; => "ASSOC: The value 5 is not of type LIST"
```
