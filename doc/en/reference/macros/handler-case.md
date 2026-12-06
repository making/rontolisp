# handler-case

`(handler-case expression (type ([var]) body...)... [(:no-error lambda-list body...)])`

Evaluates `expression`; when an error is signaled during it, control transfers to the first clause whose condition `type` matches the signaled condition, with `var` (optional) bound to the condition object, and the clause body's value becomes the value of the whole form. When no clause matches, the error propagates outward (an enclosing `handler-case` may still catch it). The clause type is any `typecase` specifier, including condition classes defined by [`define-condition`](define-condition.md) and the built-in hierarchy (`condition` > `serious-condition` > `error`, `warning`); an error signaled without a condition object is caught as the class its cause names, with the message in the condition's `format-control` slot (as the control that prints it verbatim, every `~` doubled): a plain `(error "...")` is a `simple-error`, while a failure inside a built-in carries its own type -- a bad `car`, a wrong argument type or an out-of-range index is a `type-error`, a zero divisor a `division-by-zero`, a call to an undefined function an `undefined-function`, a read of an unbound variable an `unbound-variable` (on the wasm-GC backends the reachable cases are the undefined-function one, caught as an `undefined-function` naming the function in a program that names that class and as a `simple-error` otherwise, a wrong-type argument, a `type-error` there too, a zero divisor, a `division-by-zero` there too, and an unbound name read by [`symbol-value`](../functions/symbol-value.md), a reference to a special variable declared without a value or one to a global before its first assignment, an `unbound-variable` naming the variable there too -- see below), and a call whose keyword tail is malformed -- a keyword the operator does not accept, an odd tail, a non-keyword in keyword position -- a `program-error` on every backend, also when the built-in is called as a function value through `funcall`, `apply` or `eval` (unless `:allow-other-keys t` admits the extra keys; the compiled backends also warn at compile time for a direct call, since it is known to fail), and a [`parse-integer`](../functions/parse-integer.md) over a string that is no integer a `parse-error` on every backend. The `:no-error` clause runs on normal completion with its variables bound to the values of `expression`, outside the handler; for a list of plain variables, as in `multiple-value-bind`, a missing value is `nil` and a surplus one is dropped, where Common Lisp signals a `program-error` for a count that does not match. A lambda list with `&optional`, `&rest`, `&key` or `&aux` is applied to the values as a function's lambda list is to its arguments, so a count or a keyword it does not admit signals. Non-local exits (`return`/`return-from`) pass through uncaught, and an `unwind-protect` inside the expression runs its cleanup before the handler.

`handler-case` is supported on **every backend** except `--no-gc` (a compile error there). On the wasm-GC backends (Preview 1 and `--component`, including `wasmtime serve`) it compiles through the WebAssembly exception-handling proposal. A program without catching forms is byte-identical to before and keeps its usual command line. Divergence: the WASM backends catch **signaled conditions only** — a runtime trap stays uncatchable there. A wrong-type argument reaching an arithmetic or comparison operator, `car`/`cdr`, an array or `nthcdr` index, `numerator`/`denominator`, `random` or `complex` (`(+ 1 nil)`, `(< 1 "x")`, `(car 5)`, `(aref v nil)`) **is** signaled and caught on every backend, with the same message naming the operator and the type it requires — `(+ 1 nil)` reports `+: The value NIL is not of type NUMBER`, `(car 5)` reports `CAR: The value 5 is not of type LIST` — as a `type-error` answering `type-error-datum` and `type-error-expected-type`. So is an array subscript outside its dimension: `(aref (vector 1 2 3) 5)` reports `AREF: The value 5 is not of type (INTEGER 0 (3))` everywhere, its expected type the list `(INTEGER 0 (3))`. So is a [`subseq`](../functions/subseq.md) range outside its sequence: `(subseq "abc" 2 1)` reports `SUBSEQ: invalid bounds 2, 1 for string of length 3` everywhere, its datum the first bound outside its range (`1`) and its expected type that range, `(INTEGER 2 3)`. So is a sequence operator, an array accessor or a hash-table accessor handed a value of the wrong kind: `(find 1 5)` reports `FIND: The value 5 is not of type SEQUENCE`, `(aref 5 0)` `AREF: The value 5 is not of type ARRAY`, `(gethash 1 5)` `GETHASH: The value 5 is not of type HASH-TABLE`. So is a division by an exact zero -- `/`, the two-argument `floor`/`ceiling`/`truncate`/`round` family, `mod`, `rem`, at any integer size or over a ratio: `(/ 1 0)` and `(mod 7 0)` report `Division by zero` everywhere, as a `division-by-zero` (an `arithmetic-error`). The rounding family and `mod`/`rem` signal it over a finite float too, by an exact or a float zero (`(floor 7.5 0.0)`, `(mod 7.5 0)`); `/` and `expt` with a float operand stay IEEE (`(/ 1.5 0)` is an infinity). So is a left [`ash`](../functions/ash.md) whose result cannot be built: `(ash 1 (expt 2 70))` reports `ASH: shift count too large: 1180591620717411303424` everywhere, as a `simple-error`. So is an operator that takes a string (`write-string`, `write-line`, `read-from-string`, `intern`, `find-symbol`, `make-symbol`) or a symbol (`symbol-name`, `symbol-value`, `set`, `boundp`, `makunbound`, `symbol-package`, `symbol-function`, `get`, `symbol-plist`, `remprop`) handed a value of another kind: `(write-string 5)` reports `WRITE-STRING: The value 5 is not of type STRING`, `(symbol-value "x")` `SYMBOL-VALUE: The value "x" is not of type SYMBOL`. So is `fboundp`, `fmakunbound` or `fdefinition` handed a value that is no function name (`FBOUNDP: The value 5 is not of type (OR SYMBOL (CONS (EQL SETF) (CONS SYMBOL NULL)))`), and `code-char` a code outside `(MOD 1114112)` (`CODE-CHAR: The value -1 is not of type (MOD 1114112)`). So is a string designator position handed a value of none of its types (`STRING-UPCASE: The value 5 is not of type (OR STRING SYMBOL CHARACTER)`), a [`progv`](../special-forms/progv.md) list that is no list or a symbol in it that is no symbol (`PROGV: The value 5 is not of type LIST`), [`class-name`](../functions/class-name.md) of what is no class, the generic function's `no-applicable-method-error`, and a [`throw`](../special-forms/throw.md) no `catch` takes, a `control-error` (`THROW: no enclosing catch for tag NOPE`). Handlers are per thread of control, so concurrent `rontolisp:http-handler` requests do not interfere. To run a handler at the signal point *without* unwinding — e.g. to invoke a [`restart-case`](restart-case.md) restart — use [`handler-bind`](handler-bind.md).

```lisp
(handler-case (error "boom")
  (error (e) (list :caught (simple-condition-format-control e)))) ; => (:CAUGHT "boom")
```

Typed conditions dispatch through the class hierarchy, first matching clause wins:

```lisp
(define-condition low-fuel (warning) ((level :initarg :level :reader low-fuel-level)))
(handler-case (error 'low-fuel :level 5)
  (error (e) :error)
  (warning (w) (list :warned (low-fuel-level w)))) ; => (:WARNED 5)
```

```lisp
(handler-case (+ 1 2)
  (error (e) :err)
  (:no-error (v) (list :ok v))) ; => (:OK 3)
```

An error a built-in raises dispatches on its class -- what a test framework's `(signals form 'type-error)` asserts. On the wasm-GC backends this particular failure traps instead (see the divergence above), so it is caught on the interpreter and the JVM:

```lisp
(handler-case (car 1)
  (type-error (e) :type-error)
  (error (e) :plain)) ; => :TYPE-ERROR
```

A malformed call is a `program-error` everywhere, with the same message -- the test suite shape `(signals-error (remove 'a nil :bogus t) program-error)`:

```lisp
(handler-case (remove 1 '(1 2 3) :bogus 4)
  (program-error (e) (princ-to-string e))
  (error (e) :plain)) ; => "REMOVE expects keyword arguments :TEST/:TEST-NOT/:KEY/:START/:END/:COUNT/:FROM-END, got: :BOGUS"
```
