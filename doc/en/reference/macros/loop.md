# loop

`(loop clause...)` (extended) or `(loop form...)` (simple)

A bounded subset of the ANSI `loop` macro. It expands to the existing iteration core (`do*`-style stepping wrapped in the internal block boundary), so it works identically on the interpreter and both compilers.

If every top-level subform is a compound form, `loop` is a **simple loop**: it repeats those forms forever until a `return` exits it.

```lisp
(let ((i 0))
  (loop
    (setq i (+ i 1))
    (when (= i 5) (return i)))) ; => 5
```

Otherwise it is an **extended loop** built from clauses. The supported clauses are:

- Numeric stepping: `for VAR from LO [to|upto|below|downto|above HI] [by STEP]` (also `upfrom`/`downfrom`; a limit keyword with no `from` starts at 0).
- List stepping: `for VAR in LIST [by FN]` and `for VAR on LIST [by FN]` (`VAR` may be a destructuring pattern). `in` tests the list's end with `endp`, so a list that does not end in nil signals a `type-error`.
- Sequence stepping: `for VAR across SEQ` binds `VAR` to each character of a string or each element of a vector in turn (`VAR` may be a destructuring pattern).
- General stepping: `for VAR = INIT [then STEP]` (`VAR` may be a destructuring pattern).
- Local variables: `with VAR [= INIT]` (`VAR` may be a destructuring pattern; `and`-joined `with` bindings are parallel).
- Type declaration: `for`/`as`/`with` accept an optional type spec right after `VAR`, in either ANSI spelling — `of-type TYPE` or the simple bare `fixnum`/`float`/`t`/`nil` — before the rest of the clause. The type is not checked, but it selects the zero value of a `with` variable with no init and of a `sum`/`count` accumulator (see the type spec section below).
- Accumulation: `collect`, `append`, `nconc`, `sum`, `count`, `maximize`, `minimize`, each with an optional `into VAR`. `append`/`nconc` keep the dotted tail of their last value (as SBCL does) and a dotted value before another loses its tail to the next `nconc`.
- Termination tests: `thereis EXPR`, `always EXPR`, `never EXPR`.
- Control: `while`/`until` (honoring their textual position), `repeat N`, `do FORM...`, `return EXPR`, `(loop-finish)` in a clause expression, `initially FORM...`, `finally FORM...`, and the conditionals `when`/`if`/`unless` with optional `else` and `end` (the tested value is available as `it` as the form of the first selected `return` or accumulation clause).

Multiple `for` clauses step together, and the loop ends as soon as the shortest driver is exhausted — the idiomatic indexed map. Sequential clauses step in order (a later clause's init and step forms see the values the earlier clauses just produced, and stepping stops at the first exhausted driver, so `for x in xs for a = (f x) then (g a x)` works as in CL):

```lisp
(loop for x in '(a b c) for i from 0 collect (list i x)) ; => ((0 A) (1 B) (2 C))
```

`and` joins `for` clauses into one group whose inits and steps are computed against the previous iteration's values (like `do`'s parallel stepping versus `do*`):

```lisp
(loop for a = 0 then b and b = 1 then (+ a b) repeat 8 collect b) ; => (1 1 2 3 5 8 13 21)
```

A `for` variable is **one binding stepped in place**, not a fresh binding per iteration, so once the loop has ended it still holds the value from the final iteration — which is what `finally` sees, and what a closure built in the body answers when it is called afterwards. (`dolist` binds freshly, so its closures each keep their own element; the two are supposed to differ.)

```lisp
(mapcar #'funcall (loop for x in '(1 2 3) collect (lambda () x))) ; => (3 3 3)
```

The variable is assigned only once its own termination test has passed, so the clause whose driver ran out keeps its last value while an earlier clause that still had an element does advance:

```lisp
(loop for x in '(1 2 3) for y in '(10 20) finally (return (list x y))) ; => (3 20)
```

`for VAR on` is the apparent exception and is not one: there the variable *is* the cursor, so it legitimately ends at `nil`, as does a `being the hash-key`/`hash-value` variable (the variables of a pattern there keep the last entry's parts). A numeric variable ends one step past its limit:

```lisp
(loop for i from 1 to 3 finally (return i)) ; => 4
```

Accumulation and numeric ranges cover the common cases directly:

```lisp
(loop for i from 1 to 10 when (evenp i) sum i) ; => 30
```

A `while`/`until` tests at its textual position: after a `for` it sees that clause's current element, and before a `for` it tests before that clause assigns (as SBCL does; CLHS calls a `while` before a `for` nonconforming):

```lisp
(loop for x in '(1 2 3 9 4) while (< x 4) collect x) ; => (1 2 3)
(let ((s (list 1 2 3))) (loop while s for x = (pop s) collect x)) ; => (1 2 3)
```

Inside a `when`/`if`/`unless`, the anaphoric `it` names the value the test produced when it is the whole form of the first `return` or accumulation clause after the test; anywhere else — a `do` form, a subform, an `and`-joined later clause, or the `else` branch — `it` is an ordinary variable:

```lisp
(loop for x in '(1 nil 3 nil 5) when x collect it) ; => (1 3 5)
```

```lisp
(let ((it 5)) (loop for x in '(1 2) when x collect (list it))) ; => ((5) (5))
```

```lisp
(let ((it 'z)) (list (loop for x in '(a b) when x collect it and collect it)
                     (loop for x in '(a nil) when x collect it else collect it)))
; => ((A Z B Z) (A Z))
```

`thereis` returns the first non-nil value of its expression; `always`/`never` short-circuit to `nil` on the first failure and return `t` on normal completion, also beside a `thereis`. Like `return`, an early exit from these skips `finally`:

```lisp
(loop for x in '(nil nil 7 9) thereis x) ; => 7
```

`(loop-finish)` in a clause expression terminates the iteration normally: `finally` still runs and the loop result is produced (unlike `return`, which skips both):

```lisp
(loop for i from 1
      collect i into xs
      do (when (>= i 3) (loop-finish))
      finally (return (length xs))) ; => 3
```

It leaves the loop from inside a `dolist`, a `(block nil ...)` or a `lambda` as well; inside a nested `loop` it leaves that inner loop.

`loop named NAME ...` wraps the loop in `(block NAME ...)`, so `(return-from NAME value)` leaves it from an inner loop:

```lisp
(loop named outer for i from 1 to 3
      do (loop for j from 1 to 3
               when (= (* i j) 4) do (return-from outer (list i j)))) ; => (2 2)
```

A `for`/`with` variable may be a destructuring pattern — a list of variables (nested patterns allowed, `nil` ignores a position):

```lisp
(loop for (a b) in '((1 2) (3 4) (5 6)) collect (+ a b)) ; => (3 7 11)
```

A dotted pattern binds the rest of the list, so it walks an alist directly:

```lisp
(loop for (k . v) in '((a . 1) (b . 2)) collect (list k v)) ; => ((A 1) (B 2))
```

`for ... across` walks a string character by character, or a vector element by element:

```lisp
(loop for c across "hello" count (eql c #\l)) ; => 2
```

```lisp
(loop for x across #(1 2 3 4 5) collect (* x x)) ; => (1 4 9 16 25)
```

`for VAR being {the|each} {hash-keys|hash-key|hash-values|hash-value} {of|in} TABLE` drives the loop over a hash table, with an optional `using (hash-value V)` (or `using (hash-key K)`) to bind the other half. Either variable may be a destructuring pattern:

```lisp
(let ((h (make-hash-table)))
  (setf (gethash 'a h) 1)
  (loop for k being the hash-keys of h using (hash-value v) collect (list k v))) ; => ((A 1))
```

```lisp
(let ((h (make-hash-table)))
  (setf (gethash 'a h) '(1 . 2))
  (loop for k being the hash-keys of h using (hash-value (x . y)) collect (list k x y))) ; => ((A 1 2))
```

The clause snapshots the table and walks the snapshot, so the iteration order is the table's, and mutating the table inside the body does not affect the walk in progress.

The package form of `being` — `for VAR being {the|each} {symbols|present-symbols|external-symbols} [{of|in} PACKAGE]`, the current package by default — walks the symbols [`do-symbols`](do-symbols.md) (the accessible ones), `with-package-iterator`'s `:internal :external` (the present ones) and [`do-external-symbols`](do-external-symbols.md) enumerate, snapshotted once:

```lisp
(defpackage :loop-demo (:use :cl) (:export #:alpha #:beta))
(sort (loop for s being the external-symbols of :loop-demo collect (symbol-name s)) #'string<) ; => ("ALPHA" "BETA")
```

A type spec after the variable — either spelling — is accepted; it is not checked, but it selects the zero value for a `with` variable with no init (or a literal `= nil`) and for a `sum`/`count` accumulator: integer kinds pick `0`, float kinds `0.0`, strings `""`, vectors `#()`, bit vectors `#*`, characters `#\x`; other types pick `nil`. A destructuring type spec mirrors the pattern (`with (a b c) of-type (fixnum float t)` picks `(0 0.0 nil)`); a non-list type spec broadcasts to every pattern variable.

```lisp
(loop for v fixnum = 0 then (1+ v) for i from 1 to 3 collect v) ; => (0 1 2)
```

```lisp
(loop for v of-type fixnum = 0 then (1+ v) for i from 1 to 3 collect v) ; => (0 1 2)
```

```lisp
(list (loop with a of-type fixnum return a)
      (loop for x in nil sum x of-type float)
      (loop for x in '(a b c d) count x into foo float finally (return foo)))
; => (0 0.0 4.0)
```

```lisp
(loop with (a b c) of-type (fixnum float t) return (list a b c)) ; => (0 0.0 NIL)
```

Limitations: destructuring patterns do not recognize lambda-list keywords (`&optional` and friends bind as ordinary variables rather than signalling). A variable bound twice in one loop — by `for`, `with` or `into`, or twice within one destructuring pattern — is a `program-error` at expansion. `thereis`/`always`/`never` cannot be combined with accumulation into the default result (also a `program-error` at expansion; use `into`). Accumulation clauses without `into` must all be of the same kind; collecting clauses build the result list in source order. A dotted tail is preserved when the loop writes a dotted literal or builds its `append`/`nconc` value with `cons`/`list*`; a dotted list arriving from outside the loop through a variable may still lose its tail.
