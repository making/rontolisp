# mapcan

`(mapcan function list &rest more-lists)`

Applies `function` to successive elements of the given lists and concatenates the lists it returns into a single list. The last call may return an atom instead, which ends the answer: the answer itself when nothing stands before it, else its dotted tail. rontolisp joins the pieces with non-destructive `append` (it does not splice with `nconc` as standard Common Lisp does). It is a convenient way to map and filter at once: return `nil` for elements to drop. When several lists are supplied, the function is called with one element from each list in parallel, and iteration stops at the end of the shortest list.

Each argument must be a list (`nil`, the empty list, is accepted); passing a non-list such as a string, or a dotted list the walk reaches the end of, signals a `type-error` rather than silently returning `nil`. Use `map` to map over a string or vector.

```lisp
(mapcan (lambda (x) (list x x)) '(1 2)) ; => (1 1 2 2)
```

```lisp
(mapcan #'list '(1 2) '(3 4)) ; => (1 3 2 4)
```
