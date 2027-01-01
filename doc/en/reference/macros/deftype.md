# deftype

`(deftype name lambda-list body...)`

Defines `name` as a type for later [`typep`](typep.md)/[`typecase`](typecase.md) tests and returns `name`. The body returns the type specifier the name stands for (a `(satisfies predicate)` body calls the named predicate; the name may expand to another type name). It sees the variables, functions and macros around the definition, and runs where the type is first used. For a parameterized `deftype`, a compound specifier `(name args...)` is what the body returns with the lambda list bound to `args`, an `&optional` or `&key` parameter without an init form defaulting to `*`; the bare name of one whose parameters are all optional means `(name)`.

The compile paths resolve a type when they compile. There a type exists from the start of the program, below the top level (a function body, a conditional) too, the last definition of a name serves the whole program, and a type whose body reads what only the running program knows (a function's parameter, a variable with a computed or assigned value) is not known.

```lisp
(deftype my-even () '(satisfies evenp))
(list (typep 4 'my-even) (typep 3 'my-even)) ; => (T NIL)
```

```lisp
(deftype vec-of (n) `(simple-vector ,n))
(list (typep (vector 1 2) '(vec-of 2)) (typep (vector 1 2 3) '(vec-of 2))) ; => (T NIL)
```

```lisp
(let ((limit 5))
  (deftype below-limit () `(integer 0 (,limit))))
(list (typep 4 'below-limit) (typep 5 'below-limit)) ; => (T NIL)
```
